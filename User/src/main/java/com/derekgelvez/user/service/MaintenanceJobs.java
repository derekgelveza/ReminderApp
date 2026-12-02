package com.derekgelvez.user.service;

import com.derekgelvez.user.repository.AiGuideCacheRepository;
import com.derekgelvez.user.repository.RefreshTokenRepository;
import com.derekgelvez.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/** Hourly cleanup: expired tokens, expired AI cache (YouTube 30-day rule), abandoned signups. */
@Component
public class MaintenanceJobs {
    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final RefreshTokenRepository refreshTokens;
    private final AiGuideCacheRepository cache;
    private final UserRepository users;

    public MaintenanceJobs(RefreshTokenRepository refreshTokens, AiGuideCacheRepository cache, UserRepository users) {
        this.refreshTokens = refreshTokens;
        this.cache = cache;
        this.users = users;
    }

    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 60_000L)
    @Transactional
    public void cleanup() {
        Instant now = Instant.now();
        int tokens = refreshTokens.purge(now);
        int cached = cache.purgeExpired(now);
        int signups = users.deleteUnverifiedBefore(now.minus(Duration.ofDays(7)));
        log.info("cleanup refresh_tokens={} cache={} unverified_users={}", tokens, cached, signups);
    }
}
