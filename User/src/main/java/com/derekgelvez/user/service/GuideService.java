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

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * The AI guide pipeline. Each step only runs if the previous one passed:
 *
 *  1. (caller) authenticated user who has given AI consent; per-user burst rate limit
 *  2. (caller) sanitized input (InputSanitizer) - links, emails, markup rejected with 400
 *  3. keyword pre-filter (ScopePrefilter) - high-risk / off-topic answered with a fixed card
 *  4. exact-match cache (free; doesn't count toward quota)
 *  5. GPU slot (semaphore) - busy -> 503, nothing charged
 *  6. per-user daily quota, then global daily cap (atomic DB counters)
 *  7. local model: web research with server-run tools, then JSON-schema-constrained answer
 *  8. validate output (GuideOutputValidator); on failure use a fixed fallback guide
 *  9. videos: YouTube Data API if a key is set, else SearXNG video search; links built in
 *     code from validated video IDs
 * 10. cache the validated result
 *
 * No raw task text, prompts or model output are logged.
 */
@Service
public class GuideService {
    private static final Logger log = LoggerFactory.getLogger(GuideService.class);

    public record GuideInput(String title, String categoryId, String completionMode, List<String> prepItems) {
    }

    private final LocalGuideGenerator generator;
    private final YouTubeClient youtube;
    private final WebSearchClient search;
    private final AiGuideCacheRepository cache;
    private final AiUsageRepository usage;
    private final TransactionTemplate tx;
    private final AppProperties.Ai config;
    private final Semaphore gpuSlots;

    public GuideService(LocalGuideGenerator generator, YouTubeClient youtube, WebSearchClient search,
                        AiGuideCacheRepository cache, AiUsageRepository usage, TransactionTemplate tx,
                        AppProperties properties) {
        this.generator = generator;
        this.youtube = youtube;
        this.search = search;
        this.cache = cache;
        this.usage = usage;
        this.tx = tx;
        this.config = properties.ai();
        this.gpuSlots = new Semaphore(Math.max(1, config.maxConcurrent()), true);
    }

    /** Input must already be sanitized. Runs outside a DB transaction so slow calls don't hold connections. */
    public GuideDraft generate(UUID userId, GuideInput input) {
        Optional<GuideScope> pre = ScopePrefilter.check(input.title(), input.prepItems());
        if (pre.isPresent()) {
            log.info("guide user={} prefilter={}", userId, pre.get());
            return pre.get() == GuideScope.HIGH_RISK ? GuideDraft.highRisk() : GuideDraft.outOfScope();
        }

        String key = Secrets.sha256(
                InputSanitizer.normalizeKey(input.title()) + "|" + input.categoryId() + "|" + input.completionMode());
        Optional<AiGuideCache> cached = cache.findById(key).filter(c -> c.getExpiresAt().isAfter(Instant.now()));
        if (cached.isPresent()) {
            AiGuideCache c = cached.get();
            log.info("guide user={} cache=hit scope={}", userId, c.getScope());
            return withUserPrep(new GuideDraft(c.getScope(), c.getSummary(), c.getSteps(), c.getToolsAndSupplies(),
                    c.getSafetyNotes(), c.getVideoSearchQuery(), c.getVideos(), true), input);
        }

        if (!generator.available()) {
            return GuideDraft.fallback(input.title(), input.prepItems());
        }

        boolean acquired;
        try {
            acquired = gpuSlots.tryAcquire(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY",
                    "The guide generator is busy. Try again in a minute.");
        }
        try {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            Integer allowed = tx.execute(s -> usage.incrementUserIfBelow(userId, today, config.perUserDailyLimit()));
            if (allowed == null || allowed == 0) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_DAILY_LIMIT",
                        "You've reached today's limit for AI guides. Try again tomorrow.");
            }
            Integer globalOk = tx.execute(s -> usage.incrementGlobalIfBelow(today, config.globalDailyLimit()));
            if (globalOk == null || globalOk == 0) {
                log.warn("guide global daily AI limit reached");
                return GuideDraft.fallback(input.title(), input.prepItems());
            }

            long start = System.nanoTime();
            String message = GuidePrompt.userMessage(input.title(), input.categoryId(), input.completionMode(), input.prepItems());
            Optional<GuideDraft> validated = generator.generate(message)
                    .flatMap(raw -> GuideOutputValidator.validate(raw, input.title()));
            if (validated.isEmpty()) {
                log.warn("guide user={} model output rejected or unavailable", userId);
                return GuideDraft.fallback(input.title(), input.prepItems());
            }
            GuideDraft draft = validated.get();
            if (draft.scope() == GuideScope.IN_SCOPE) {
                draft = draft.withVideos(findVideos(draft.videoSearchQuery()));
            }
            log.info("guide user={} cache=miss scope={} ms={}", userId, draft.scope(), (System.nanoTime() - start) / 1_000_000);

            GuideDraft toCache = draft;
            tx.executeWithoutResult(s -> cache.save(new AiGuideCache(key, toCache.scope(), toCache.summary(), toCache.steps(),
                    toCache.toolsAndSupplies(), toCache.safetyNotes(), toCache.videos(), toCache.videoSearchQuery(),
                    Instant.now().plus(config.cacheTtl()))));
            return withUserPrep(draft, input);
        } finally {
            gpuSlots.release();
        }
    }

    private List<VideoLink> findVideos(String query) {
        List<VideoLink> videos = youtube.configured() ? youtube.search(query) : List.of();
        if (videos.isEmpty() && search.available()) {
            videos = search.youtubeVideos(query, 5);
        }
        return videos;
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
