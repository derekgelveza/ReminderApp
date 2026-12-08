package com.derekgelvez.user.service;

import com.derekgelvez.user.repository.AiGuideCacheRepository;
import com.derekgelvez.user.repository.RefreshTokenRepository;
import com.derekgelvez.user.repository.SyncedTaskRepository;
import com.derekgelvez.user.repository.TutorialRepository;
import com.derekgelvez.user.repository.UserCategoryRepository;
import com.derekgelvez.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * Hourly cleanup: expired refresh tokens, stale video lists in the tutorial library (YouTube
 * 30-day rule; guide text is kept), abandoned signups, sync tombstones older than 90 days,
 * and tutorial jobs lost to a restart.
 */
@Component
public class MaintenanceJobs {
    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final RefreshTokenRepository refreshTokens;
    private final AiGuideCacheRepository cache;
    private final UserRepository users;
    private final SyncedTaskRepository tasks;
    private final UserCategoryRepository categories;
    private final TutorialRepository tutorials;

    public MaintenanceJobs(RefreshTokenRepository refreshTokens, AiGuideCacheRepository cache, UserRepository users,
                           SyncedTaskRepository tasks, UserCategoryRepository categories, TutorialRepository tutorials) {
        this.refreshTokens = refreshTokens;
        this.cache = cache;
        this.users = users;
        this.tasks = tasks;
        this.categories = categories;
        this.tutorials = tutorials;
    }

    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 30_000L)
    @Transactional
    public void cleanup() {
        Instant now = Instant.now();
        int tokens = refreshTokens.purge(now);
        int videos = cache.clearExpiredVideos(now);
        int signups = users.deleteUnverifiedBefore(now.minus(Duration.ofDays(7)));
        int tombstones = tasks.purgeTombstones(now.minus(Duration.ofDays(90)))
                + categories.purgeTombstones(now.minus(Duration.ofDays(90)));
        int stale = tutorials.failStalePending(now.minus(Duration.ofMinutes(10)));
        log.info("cleanup refresh_tokens={} stale_video_lists={} unverified_users={} tombstones={} stale_jobs={}",
                tokens, videos, signups, tombstones, stale);
    }
}
