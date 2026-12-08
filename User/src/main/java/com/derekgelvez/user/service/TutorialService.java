package com.derekgelvez.user.service;

import com.derekgelvez.user.ai.GuideDraft;
import com.derekgelvez.user.ai.InputSanitizer;
import com.derekgelvez.user.ai.YouTubeClient;
import com.derekgelvez.user.dto.TutorialDtos.GenerateRequest;
import com.derekgelvez.user.dto.TutorialDtos.SaveRequest;
import com.derekgelvez.user.dto.TutorialDtos.TutorialResponse;
import com.derekgelvez.user.dto.TutorialDtos.VideoResponse;
import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.model.GuideScope;
import com.derekgelvez.user.model.SyncedTask;
import com.derekgelvez.user.model.Tutorial;
import com.derekgelvez.user.model.TutorialReport;
import com.derekgelvez.user.model.User;
import com.derekgelvez.user.model.VideoLink;
import com.derekgelvez.user.repository.TutorialReportRepository;
import com.derekgelvez.user.repository.TutorialRepository;
import com.derekgelvez.user.repository.UserRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Each user's tutorials, one per task. Ownership is enforced in every query (userId comes
 * from the verified token, never from the request), so guessing another user's task ID
 * returns 404.
 *
 * Requesting a tutorial never blocks on the GPU: a library hit is saved READY at once;
 * otherwise a PENDING row is saved, the job goes on the generation queue, and the phone
 * polls GET (or picks it up on its next sync) until the row turns READY or FAILED.
 */
@Service
public class TutorialService {
    private static final Logger log = LoggerFactory.getLogger(TutorialService.class);
    static final int MAX_TUTORIALS_PER_USER = 2000;
    static final int MAX_REPORTS_PER_DAY = 20;
    static final int QUEUE_CAPACITY = 100;
    static final Duration PENDING_DEDUPE = Duration.ofMinutes(3);
    public static final String DISCLAIMER = "AI-generated. Check your owner's manual and stop if anything seems unsafe.";

    /** Explicit: the user asked (errors go back to them). Automatic: a new task arrived by sync (fail quietly). */
    public enum Trigger { EXPLICIT, AUTOMATIC }

    private final TutorialRepository tutorials;
    private final TutorialReportRepository reports;
    private final UserRepository users;
    private final GuideService guides;
    private final TransactionTemplate tx;
    private final ThreadPoolExecutor worker;

    public TutorialService(TutorialRepository tutorials, TutorialReportRepository reports, UserRepository users,
                           GuideService guides, TransactionTemplate tx) {
        this.tutorials = tutorials;
        this.reports = reports;
        this.users = users;
        this.guides = guides;
        this.tx = tx;
        // Two threads: one can wait on the GPU slot while the other finishes saving.
        this.worker = new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE_CAPACITY), r -> {
            Thread t = new Thread(r, "guide-worker");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }

    public int queueDepth() {
        return worker.getQueue().size() + worker.getActiveCount();
    }

    @Transactional(readOnly = true)
    public List<TutorialResponse> list(UUID userId) {
        return tutorials.findByUserIdOrderByUpdatedAtDesc(userId, PageRequest.of(0, MAX_TUTORIALS_PER_USER))
                .stream().map(TutorialService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public TutorialResponse get(UUID userId, UUID taskId) {
        return toResponse(owned(userId, taskId));
    }

    /** Create or replace the user's own tutorial for a task. */
    @Transactional
    public TutorialResponse save(UUID userId, UUID taskId, SaveRequest request) {
        Tutorial t = tutorials.findByUserIdAndTaskId(userId, taskId).orElseGet(() -> newTutorial(userId, taskId));
        String summary = InputSanitizer.clean(request.summary(), 300);
        List<String> steps = InputSanitizer.clean(request.steps(), 20, 300);
        if (summary.isEmpty() || steps.isEmpty()) {
            throw ApiException.badRequest("INVALID_TUTORIAL", "A tutorial needs a summary and at least one step.");
        }
        t.setTaskTitle(requireTitle(request.taskTitle()));
        t.setCategoryId(request.categoryId());
        t.setScope(GuideScope.IN_SCOPE);
        t.setSource(Tutorial.Source.USER);
        t.setStatus(Tutorial.Status.READY);
        t.setFailureCode(null);
        t.setSummary(summary);
        t.setSteps(steps);
        t.setToolsAndSupplies(InputSanitizer.clean(request.toolsAndSupplies(), 20, 60));
        t.setSafetyNotes(InputSanitizer.clean(request.safetyNotes(), 10, 200));
        t.setVideos(keepVideos(t.getVideos(), request.videoIds()));
        return toResponse(tutorials.save(t));
    }

    @Transactional
    public void delete(UUID userId, UUID taskId) {
        if (tutorials.deleteByUserIdAndTaskId(userId, taskId) == 0) {
            throw ApiException.notFound();
        }
    }

    /** POST /api/tutorials/{taskId}/generate. Returns READY (library hit) or PENDING (queued). */
    public TutorialResponse request(UUID userId, UUID taskId, GenerateRequest body) {
        GuideService.GuideInput input;
        try {
            input = new GuideService.GuideInput(
                    InputSanitizer.forModel(body.title(), 100, "title"),
                    body.categoryId(),
                    body.completionMode() == null ? "diy" : body.completionMode(),
                    InputSanitizer.forModel(body.prepItems(), 20, 60, "prepItems"));
        } catch (InputSanitizer.RejectedInputException e) {
            throw ApiException.badRequest("INVALID_INPUT",
                    "Task text can't contain links, email addresses or special characters.");
        }
        return requestInternal(userId, taskId, input, Trigger.EXPLICIT, Boolean.TRUE.equals(body.fresh())).orElseThrow();
    }

    /**
     * Called by sync for a task that is new (or renamed) on the server. Starts a tutorial so
     * it is usually ready by the time the user opens the task. Quietly does nothing if the user
     * hasn't turned on AI guides, or the task text isn't something we send to the model.
     */
    public void requestForSyncedTask(UUID userId, SyncedTask task) {
        try {
            GuideService.GuideInput input = new GuideService.GuideInput(
                    InputSanitizer.forModel(task.getTitle(), 100, "title"),
                    task.getCategoryId(),
                    task.getCompletionMode(),
                    InputSanitizer.forModel(task.getPrepItems(), 20, 60, "prepItems"));
            requestInternal(userId, task.getTaskId(), input, Trigger.AUTOMATIC, false);
        } catch (InputSanitizer.RejectedInputException | ApiException e) {
            log.debug("auto tutorial skipped: {}", e.getClass().getSimpleName());
        }
    }

    private Optional<TutorialResponse> requestInternal(UUID userId, UUID taskId, GuideService.GuideInput input, Trigger trigger,
                                                       boolean fresh) {
        boolean explicit = trigger == Trigger.EXPLICIT;
        Boolean consented = tx.execute(s -> users.findById(userId).map(User::getAiConsentAt).isPresent());
        if (!Boolean.TRUE.equals(consented)) {
            if (explicit) {
                throw ApiException.forbidden("AI_CONSENT_REQUIRED", "Turn on AI guides in settings to use this feature.");
            }
            return Optional.empty();
        }

        Optional<Tutorial> existing = tx.execute(s -> tutorials.findByUserIdAndTaskId(userId, taskId));
        if (existing != null && existing.isPresent()) {
            Tutorial t = existing.get();
            boolean sameTitle = t.getTaskTitle().equals(input.title());
            if (!explicit && sameTitle && t.getStatus() != Tutorial.Status.FAILED) {
                return Optional.of(toResponse(t)); // nothing new to do
            }
            if (!explicit && t.getSource() == Tutorial.Source.USER) {
                return Optional.of(toResponse(t)); // never overwrite the user's own tutorial automatically
            }
            if (sameTitle && t.getStatus() == Tutorial.Status.PENDING
                    && t.getUpdatedAt() != null && t.getUpdatedAt().isAfter(Instant.now().minus(PENDING_DEDUPE))) {
                return Optional.of(toResponse(t)); // already being generated
            }
        }

        Optional<GuideDraft> quick = fresh ? guides.prefilter(input) : guides.quick(input);
        if (quick.isPresent()) {
            return Optional.of(store(userId, taskId, input, Tutorial.Status.READY, null, quick.get()));
        }
        if (!guides.modelConfigured()) {
            return fail(userId, taskId, input, "AI_UNAVAILABLE", explicit,
                    new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "AI guides are unavailable right now."));
        }
        if (!guides.underDailyLimit(userId)) {
            return fail(userId, taskId, input, "AI_DAILY_LIMIT", explicit,
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_DAILY_LIMIT",
                            "You've reached today's limit for AI guides. Try again tomorrow."));
        }

        TutorialResponse pending = store(userId, taskId, input, Tutorial.Status.PENDING, null, null);
        try {
            worker.execute(() -> runJob(userId, taskId, input, fresh));
        } catch (RejectedExecutionException e) {
            return fail(userId, taskId, input, "AI_BUSY", explicit,
                    new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY", "The guide generator is busy. Try again in a minute."));
        }
        return Optional.of(pending);
    }

    private Optional<TutorialResponse> fail(UUID userId, UUID taskId, GuideService.GuideInput input, String code,
                                            boolean explicit, ApiException toThrow) {
        TutorialResponse failed = store(userId, taskId, input, Tutorial.Status.FAILED, code, null);
        if (explicit) {
            throw toThrow;
        }
        return Optional.of(failed);
    }

    private void runJob(UUID userId, UUID taskId, GuideService.GuideInput input, boolean fresh) {
        try {
            GuideDraft draft = guides.generateBlocking(userId, input, fresh);
            storeIfStillWanted(userId, taskId, input, Tutorial.Status.READY, null, draft);
        } catch (ApiException e) {
            storeIfStillWanted(userId, taskId, input, Tutorial.Status.FAILED, e.getCode(), null);
        } catch (RuntimeException e) {
            log.error("guide job failed: {}", e.getClass().getName(), e);
            storeIfStillWanted(userId, taskId, input, Tutorial.Status.FAILED, "ERROR", null);
        }
    }

    /** A job's result is dropped if the task was deleted or renamed while it ran. */
    private void storeIfStillWanted(UUID userId, UUID taskId, GuideService.GuideInput input, Tutorial.Status status,
                                    String failureCode, GuideDraft draft) {
        tx.executeWithoutResult(s -> tutorials.findByUserIdAndTaskId(userId, taskId)
                .filter(t -> t.getStatus() == Tutorial.Status.PENDING && t.getTaskTitle().equals(input.title()))
                .ifPresent(t -> {
                    apply(t, input, status, failureCode, draft);
                    tutorials.save(t);
                }));
    }

    private TutorialResponse store(UUID userId, UUID taskId, GuideService.GuideInput input, Tutorial.Status status,
                                   String failureCode, GuideDraft draft) {
        return tx.execute(s -> {
            Tutorial t = tutorials.findByUserIdAndTaskId(userId, taskId).orElseGet(() -> newTutorial(userId, taskId));
            apply(t, input, status, failureCode, draft);
            return toResponse(tutorials.save(t));
        });
    }

    private static void apply(Tutorial t, GuideService.GuideInput input, Tutorial.Status status, String failureCode, GuideDraft draft) {
        t.setTaskTitle(input.title());
        t.setCategoryId(input.categoryId());
        t.setSource(Tutorial.Source.AI);
        t.setStatus(status);
        t.setFailureCode(failureCode);
        if (draft != null) {
            t.setScope(draft.scope());
            t.setSummary(draft.summary());
            t.setSteps(draft.steps());
            t.setToolsAndSupplies(draft.toolsAndSupplies());
            t.setSafetyNotes(draft.safetyNotes());
            t.setVideos(draft.videos());
            t.setVideoSearchQuery(draft.scope() == GuideScope.IN_SCOPE ? draft.videoSearchQuery() : null);
        } else {
            t.setScope(t.getScope() == null ? GuideScope.IN_SCOPE : t.getScope());
            if (status != Tutorial.Status.READY) {
                t.setSummary("");
                t.setSteps(List.of());
                t.setToolsAndSupplies(List.of());
                t.setSafetyNotes(List.of());
                t.setVideos(List.of());
                t.setVideoSearchQuery(null);
            }
        }
    }

    @Transactional
    public void report(UUID userId, UUID taskId, String reason) {
        Tutorial t = owned(userId, taskId);
        if (reports.countByUserIdAndCreatedAtAfter(userId, Instant.now().minus(Duration.ofDays(1))) >= MAX_REPORTS_PER_DAY) {
            throw ApiException.tooManyRequests();
        }
        String clean = InputSanitizer.clean(reason, 500);
        if (clean.isEmpty()) {
            throw ApiException.badRequest("INVALID_REASON", "Tell us what's wrong with this guide.");
        }
        reports.save(new TutorialReport(userId, t.getId(), clean));
    }

    private Tutorial owned(UUID userId, UUID taskId) {
        return tutorials.findByUserIdAndTaskId(userId, taskId).orElseThrow(ApiException::notFound);
    }

    private Tutorial newTutorial(UUID userId, UUID taskId) {
        if (tutorials.countByUserId(userId) >= MAX_TUTORIALS_PER_USER) {
            throw ApiException.badRequest("TUTORIAL_LIMIT", "You've reached the maximum number of saved tutorials.");
        }
        return new Tutorial(userId, taskId);
    }

    private static String requireTitle(String raw) {
        String title = InputSanitizer.clean(raw, 100);
        if (title.isEmpty()) {
            throw ApiException.badRequest("INVALID_TUTORIAL", "Enter a task title.");
        }
        return title;
    }

    /** Users may keep or reorder videos already on the tutorial, or add bare video IDs (no title). */
    private static List<VideoLink> keepVideos(List<VideoLink> existing, List<String> ids) {
        if (ids == null) {
            return existing;
        }
        Map<String, VideoLink> known = existing.stream()
                .collect(Collectors.toMap(VideoLink::videoId, Function.identity(), (a, b) -> a));
        List<VideoLink> out = new ArrayList<>();
        for (String id : ids) {
            VideoLink v = known.getOrDefault(id, new VideoLink(id, "YouTube video", ""));
            if (v.valid() && out.stream().noneMatch(o -> o.videoId().equals(id)) && out.size() < 10) {
                out.add(v);
            }
        }
        return out;
    }

    static TutorialResponse toResponse(Tutorial t) {
        boolean ready = t.getStatus() == Tutorial.Status.READY;
        List<VideoResponse> videos = new ArrayList<>();
        if (ready) {
            for (VideoLink v : t.getVideos()) {
                videos.add(new VideoResponse("YouTube", v.title(), v.channel(), v.url(), v.videoId()));
            }
            if (videos.isEmpty() && t.getScope() == GuideScope.IN_SCOPE) {
                String query = t.getVideoSearchQuery() != null ? t.getVideoSearchQuery() : t.getTaskTitle();
                videos.add(new VideoResponse("YouTube", "Search YouTube for \"" + query + "\"", "",
                        YouTubeClient.searchUrl(query), null));
            }
        }
        return new TutorialResponse(
                t.getTaskId().toString(),
                t.getStatus().name().toLowerCase(Locale.ROOT),
                t.getFailureCode(),
                t.getTaskTitle(),
                t.getCategoryId(),
                t.getScope().name().toLowerCase(Locale.ROOT),
                t.getSource().name().toLowerCase(Locale.ROOT),
                t.getSummary(),
                t.getSteps(),
                t.getToolsAndSupplies(),
                t.getSafetyNotes(),
                videos,
                ready && t.getSource() == Tutorial.Source.AI ? DISCLAIMER : null,
                UserService.iso(t.getCreatedAt()),
                UserService.iso(t.getUpdatedAt()));
    }
}
