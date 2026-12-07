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
import com.derekgelvez.user.model.Tutorial;
import com.derekgelvez.user.model.TutorialReport;
import com.derekgelvez.user.model.User;
import com.derekgelvez.user.model.VideoLink;
import com.derekgelvez.user.repository.TutorialReportRepository;
import com.derekgelvez.user.repository.TutorialRepository;
import com.derekgelvez.user.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Saved tutorials. Ownership is enforced in every query (userId comes from the verified
 * token, never from the request), so guessing another user's task ID returns 404.
 */
@Service
public class TutorialService {
    static final int MAX_TUTORIALS_PER_USER = 500;
    static final int MAX_REPORTS_PER_DAY = 20;
    public static final String DISCLAIMER = "AI-generated. Check your owner's manual and stop if anything seems unsafe.";

    private final TutorialRepository tutorials;
    private final TutorialReportRepository reports;
    private final UserRepository users;
    private final GuideService guides;
    private final TransactionTemplate tx;

    public TutorialService(TutorialRepository tutorials, TutorialReportRepository reports, UserRepository users,
                           GuideService guides, TransactionTemplate tx) {
        this.tutorials = tutorials;
        this.reports = reports;
        this.users = users;
        this.guides = guides;
        this.tx = tx;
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

    /**
     * Generates a guide with the AI and saves it as this task's tutorial. Deliberately not
     * one big transaction: the model and YouTube calls can take seconds and must not hold a
     * database connection.
     */
    public TutorialResponse generate(UUID userId, UUID taskId, GenerateRequest request) {
        GuideService.GuideInput input;
        try {
            input = new GuideService.GuideInput(
                    InputSanitizer.forModel(request.title(), 100, "title"),
                    request.categoryId(),
                    request.completionMode() == null ? "diy" : request.completionMode(),
                    InputSanitizer.forModel(request.prepItems(), 20, 60, "prepItems"));
        } catch (InputSanitizer.RejectedInputException e) {
            throw ApiException.badRequest("INVALID_INPUT",
                    "Task text can't contain links, email addresses or special characters.");
        }

        Boolean consented = tx.execute(s -> users.findById(userId).map(User::getAiConsentAt).isPresent());
        if (!Boolean.TRUE.equals(consented)) {
            throw ApiException.forbidden("AI_CONSENT_REQUIRED", "Turn on AI guides in settings to use this feature.");
        }
        Long count = tx.execute(s -> tutorials.countByUserId(userId));
        boolean exists = Boolean.TRUE.equals(tx.execute(s -> tutorials.findByUserIdAndTaskId(userId, taskId).isPresent()));
        if (!exists && count != null && count >= MAX_TUTORIALS_PER_USER) {
            throw ApiException.badRequest("TUTORIAL_LIMIT", "You've reached the maximum number of saved tutorials.");
        }

        GuideDraft draft = guides.generate(userId, input);

        return tx.execute(s -> {
            Tutorial t = tutorials.findByUserIdAndTaskId(userId, taskId).orElseGet(() -> newTutorial(userId, taskId));
            t.setTaskTitle(input.title());
            t.setCategoryId(input.categoryId());
            t.setScope(draft.scope());
            t.setSource(Tutorial.Source.AI);
            t.setSummary(draft.summary());
            t.setSteps(draft.steps());
            t.setToolsAndSupplies(draft.toolsAndSupplies());
            t.setSafetyNotes(draft.safetyNotes());
            t.setVideos(draft.videos());
            t.setVideoSearchQuery(draft.scope() == GuideScope.IN_SCOPE ? draft.videoSearchQuery() : null);
            return toResponse(tutorials.save(t));
        });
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
        List<VideoResponse> videos = new ArrayList<>();
        for (VideoLink v : t.getVideos()) {
            videos.add(new VideoResponse("YouTube", v.title(), v.channel(), v.url(), v.videoId()));
        }
        if (videos.isEmpty() && t.getScope() == GuideScope.IN_SCOPE) {
            String query = t.getVideoSearchQuery() != null ? t.getVideoSearchQuery() : t.getTaskTitle();
            videos.add(new VideoResponse("YouTube", "Search YouTube for \"" + query + "\"", "",
                    YouTubeClient.searchUrl(query), null));
        }
        return new TutorialResponse(
                t.getTaskId().toString(),
                t.getTaskTitle(),
                t.getCategoryId(),
                t.getScope().name().toLowerCase(java.util.Locale.ROOT),
                t.getSource().name().toLowerCase(java.util.Locale.ROOT),
                t.getSummary(),
                t.getSteps(),
                t.getToolsAndSupplies(),
                t.getSafetyNotes(),
                videos,
                t.getSource() == Tutorial.Source.AI ? DISCLAIMER : null,
                UserService.iso(t.getCreatedAt()),
                UserService.iso(t.getUpdatedAt()));
    }
}
