package com.derekgelvez.user.service;

import com.derekgelvez.user.ai.GuideDraft;
import com.derekgelvez.user.ai.GuideOutputValidator;
import com.derekgelvez.user.ai.GuidePrompt;
import com.derekgelvez.user.ai.InputSanitizer;
import com.derekgelvez.user.ai.LocalGuideGenerator;
import com.derekgelvez.user.ai.ScopePrefilter;
import com.derekgelvez.user.ai.WebSearchClient;
import com.derekgelvez.user.ai.YouTubeClient;
import com.derekgelvez.user.config.AppProperties;
import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.model.AiGuideCache;
import com.derekgelvez.user.model.GuideScope;
import com.derekgelvez.user.model.VideoLink;
import com.derekgelvez.user.repository.AiGuideCacheRepository;
import com.derekgelvez.user.repository.AiUsageRepository;
import com.derekgelvez.user.security.Secrets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * The AI guide pipeline, split in two so a request returns in milliseconds:
 *
 * quick() - runs inline with the request:
 *   1. keyword pre-filter (ScopePrefilter): high-risk / off-topic -> fixed card
 *   2. tutorial library (AiGuideCache) exact match -> stored guide, videos refreshed if stale
 *
 * generateBlocking() - runs on the background generation worker:
 *   3. GPU slot (waits its turn; one generation at a time by default)
 *   4. per-user daily quota, then global daily cap (atomic DB counters)
 *   5. local model: web research with server-run tools, then a JSON-schema-constrained answer
 *   6. output validation (GuideOutputValidator)
 *   7. videos: YouTube Data API if a key is set, else SearXNG video search; links built in
 *      code from validated video IDs
 *   8. the result is added to the library, so the next user with the same task gets it instantly
 *
 * Input must already be sanitized (InputSanitizer.forModel). No raw task text, prompts or
 * model output are logged.
 */
@Service
public class GuideService {
    private static final Logger log = LoggerFactory.getLogger(GuideService.class);
    static final Duration VIDEO_TTL = Duration.ofDays(30);
    static final Duration MAX_SLOT_WAIT = Duration.ofMinutes(5);

    public record GuideInput(String title, String categoryId, String completionMode, List<String> prepItems) {
    }

    private final LocalGuideGenerator generator;
    private final YouTubeClient youtube;
    private final WebSearchClient search;
    private final AiGuideCacheRepository library;
    private final AiUsageRepository usage;
    private final TransactionTemplate tx;
    private final AppProperties.Ai config;
    private final Semaphore gpuSlots;

    public GuideService(LocalGuideGenerator generator, YouTubeClient youtube, WebSearchClient search,
                        AiGuideCacheRepository library, AiUsageRepository usage, TransactionTemplate tx,
                        AppProperties properties) {
        this.generator = generator;
        this.youtube = youtube;
        this.search = search;
        this.library = library;
        this.usage = usage;
        this.tx = tx;
        this.config = properties.ai();
        this.gpuSlots = new Semaphore(Math.max(1, config.maxConcurrent()), true);
    }

    public boolean modelConfigured() {
        return generator.available();
    }

    /** Fixed cards for high-risk or off-topic tasks; never sent to the model. */
    public Optional<GuideDraft> prefilter(GuideInput input) {
        return ScopePrefilter.check(input.title(), input.prepItems())
                .map(scope -> scope == GuideScope.HIGH_RISK ? GuideDraft.highRisk() : GuideDraft.outOfScope());
    }

    /** Guides that need no GPU: fixed cards and library hits. Empty means "generate it". */
    public Optional<GuideDraft> quick(GuideInput input) {
        Optional<GuideDraft> card = prefilter(input);
        if (card.isPresent()) {
            return card;
        }
        String key = libraryKey(input);
        Optional<AiGuideCache> hit = library.findById(key);
        if (hit.isEmpty()) {
            return Optional.empty();
        }
        AiGuideCache entry = hit.get();
        List<VideoLink> videos = entry.getVideos();
        boolean stale = entry.getExpiresAt().isBefore(Instant.now());
        if (entry.getScope() == GuideScope.IN_SCOPE && (stale || videos.isEmpty())) {
            videos = findVideos(entry.getVideoSearchQuery() != null ? entry.getVideoSearchQuery() : input.title());
        }
        List<VideoLink> finalVideos = videos;
        tx.executeWithoutResult(s -> library.findById(key).ifPresent(e -> {
            e.recordHit();
            if (stale || e.getVideos().isEmpty()) {
                e.refreshVideos(finalVideos, Instant.now().plus(VIDEO_TTL));
            }
            library.save(e);
        }));
        return Optional.of(withUserPrep(new GuideDraft(entry.getScope(), entry.getSummary(), entry.getSteps(),
                entry.getToolsAndSupplies(), entry.getSafetyNotes(), entry.getVideoSearchQuery(), finalVideos, true), input));
    }

    /** True if the user still has guides left today. A cheap pre-check; the real count is atomic in generateBlocking. */
    public boolean underDailyLimit(UUID userId) {
        return usage.usedToday(userId, LocalDate.now(ZoneOffset.UTC)) < config.perUserDailyLimit();
    }

    /**
     * Generates with the local model. Runs on the background worker; may wait for the GPU.
     * @throws ApiException with code AI_DAILY_LIMIT, AI_BUSY or AI_UNAVAILABLE
     */
    public GuideDraft generateBlocking(UUID userId, GuideInput input) {
        return generateBlocking(userId, input, false);
    }

    /** @param fresh true for "Regenerate": ignore the library and replace its entry with the new guide. */
    public GuideDraft generateBlocking(UUID userId, GuideInput input, boolean fresh) {
        if (!generator.available()) {
            throw unavailable();
        }
        boolean acquired;
        try {
            acquired = gpuSlots.tryAcquire(MAX_SLOT_WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY", "The guide generator is busy.");
        }
        try {
            // Another worker may have produced the same guide while this one waited.
            Optional<GuideDraft> again = fresh ? Optional.empty() : quick(input);
            if (again.isPresent()) {
                return again.get();
            }
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            Integer allowed = tx.execute(s -> usage.incrementUserIfBelow(userId, today, config.perUserDailyLimit()));
            if (allowed == null || allowed == 0) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_DAILY_LIMIT",
                        "You've reached today's limit for AI guides. Try again tomorrow.");
            }
            Integer globalOk = tx.execute(s -> usage.incrementGlobalIfBelow(today, config.globalDailyLimit()));
            if (globalOk == null || globalOk == 0) {
                log.warn("guide global daily AI limit reached");
                throw unavailable();
            }

            long start = System.nanoTime();
            String message = GuidePrompt.userMessage(input.title(), modelCategory(input.categoryId()),
                    input.completionMode(), input.prepItems());
            GuideDraft draft = generator.generate(message)
                    .flatMap(raw -> GuideOutputValidator.validate(raw, input.title()))
                    .orElseThrow(() -> {
                        log.warn("guide user={} model output rejected or unavailable", userId);
                        return unavailable();
                    });
            if (draft.scope() == GuideScope.IN_SCOPE) {
                draft = draft.withVideos(findVideos(draft.videoSearchQuery()));
            }
            log.info("guide user={} generated scope={} ms={}", userId, draft.scope(), (System.nanoTime() - start) / 1_000_000);

            GuideDraft toStore = draft;
            String key = libraryKey(input);
            tx.executeWithoutResult(s -> library.save(new AiGuideCache(key, toStore.scope(), toStore.summary(),
                    toStore.steps(), toStore.toolsAndSupplies(), toStore.safetyNotes(), toStore.videos(),
                    toStore.videoSearchQuery(), Instant.now().plus(VIDEO_TTL))));
            return withUserPrep(draft, input);
        } finally {
            gpuSlots.release();
        }
    }

    static String libraryKey(GuideInput input) {
        return Secrets.sha256(InputSanitizer.normalizeKey(input.title()) + "|" + modelCategory(input.categoryId())
                + "|" + input.completionMode());
    }

    /** User-made categories are private names; the model (and library key) only sees "other". */
    static String modelCategory(String categoryId) {
        return categoryId != null && categoryId.startsWith("custom-") ? "other" : categoryId;
    }

    private List<VideoLink> findVideos(String query) {
        List<VideoLink> videos = youtube.configured() ? youtube.search(query) : List.of();
        if (videos.isEmpty() && search.available()) {
            videos = search.youtubeVideos(query, 5);
        }
        return videos;
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "AI guides are unavailable right now.");
    }

    /** The user's own prep list wins over the generated one (same as the app's mock behavior). */
    private static GuideDraft withUserPrep(GuideDraft d, GuideInput input) {
        if (input.prepItems().isEmpty() || d.scope() != GuideScope.IN_SCOPE) {
            return d;
        }
        return new GuideDraft(d.scope(), d.summary(), d.steps(), input.prepItems(), d.safetyNotes(),
                d.videoSearchQuery(), d.videos(), d.fromModel());
    }
}
