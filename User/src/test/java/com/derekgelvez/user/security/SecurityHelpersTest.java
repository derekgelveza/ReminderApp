package com.derekgelvez.user.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityHelpersTest {
    static final class FakeClock extends Clock {
        long t;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(t); }
        public long millis() { return t; }
    }

    @Test
    void rateLimiterBlocksThenResets() {
        FakeClock clock = new FakeClock();
        RateLimiter limiter = new RateLimiter(clock);
        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.tryAcquire("k", 3, Duration.ofMinutes(1)));
        }
        assertFalse(limiter.tryAcquire("k", 3, Duration.ofMinutes(1)));
        clock.t = 61_000;
        assertTrue(limiter.tryAcquire("k", 3, Duration.ofMinutes(1)));
    }

    @Test
    void forwardedIpTrustedOnlyFromPrivatePeer() {
        ClientIpResolver r = new ClientIpResolver("CF-Connecting-IP");
        assertEquals("203.0.113.9", r.resolve("10.42.0.5", "203.0.113.9"));
        assertEquals("198.51.100.1", r.resolve("198.51.100.1", "203.0.113.9"));
        assertEquals("10.42.0.5", r.resolve("10.42.0.5", "not-an-ip"));
        assertEquals("10.0.0.1", new ClientIpResolver("").resolve("10.0.0.1", "1.2.3.4"));
    }

    @Test
    void secretsHelpers() {
        assertTrue(Secrets.randomSixDigitCode().matches("\\d{6}"));
        assertTrue(Secrets.constantTimeEquals("abc", "abc"));
        assertFalse(Secrets.constantTimeEquals("abc", "abd"));
        assertThrows(IllegalStateException.class, () -> Secrets.decodeKey("c2hvcnQ=", "K", 32));
        assertEquals(43, Secrets.randomToken().length());
    }
}
