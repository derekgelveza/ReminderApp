package com.derekgelvez.user.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory fixed-window rate limiter. Plain Java so it can be unit tested without Spring.
 *
 * Limits are per process. The deployment runs a single replica; if you scale out,
 * move these counters to Redis (or rely on Cloudflare rate-limiting rules) so the
 * limits stay global. Account-level protections that must be exact (login lockout,
 * code attempts, AI quotas) live in the database instead.
 */
public final class RateLimiter {
    private static final int MAX_KEYS = 200_000;

    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong calls = new AtomicLong();

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** @return true if the call is allowed, false if {@code key} has used up {@code limit} in the current window. */
    public boolean tryAcquire(String key, int limit, Duration window) {
        long now = clock.millis();
        long windowMs = window.toMillis();
        if (calls.incrementAndGet() % 1024 == 0 || windows.size() > MAX_KEYS) {
            evictExpired(now);
        }
        Window w = windows.compute(key, (k, existing) -> {
            if (existing == null || now - existing.start >= windowMs) {
                return new Window(now, windowMs);
            }
            return existing;
        });
        synchronized (w) {
            if (w.count >= limit) {
                return false;
            }
            w.count++;
            return true;
        }
    }

    int trackedKeys() {
        return windows.size();
    }

    private void evictExpired(long now) {
        Iterator<Map.Entry<String, Window>> it = windows.entrySet().iterator();
        while (it.hasNext()) {
            Window w = it.next().getValue();
            if (now - w.start >= w.length) {
                it.remove();
            }
        }
    }

    private static final class Window {
        final long start;
        final long length;
        int count;

        Window(long start, long length) {
            this.start = start;
            this.length = length;
        }
    }
}
