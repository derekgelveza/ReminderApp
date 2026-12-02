package com.derekgelvez.user.security;

import com.derekgelvez.user.config.AppProperties;
import com.derekgelvez.user.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

/** Named limits used by controllers and filters. Throws 429 when a limit is hit. */
@Service
public class RateLimitService {
    private final RateLimiter limiter = new RateLimiter(Clock.systemUTC());
    private final ClientIpResolver ipResolver;

    public RateLimitService(AppProperties properties) {
        this.ipResolver = new ClientIpResolver(properties.security().clientIpHeader());
    }

    public String clientIp(HttpServletRequest request) {
        String header = ipResolver.headerName() == null ? null : request.getHeader(ipResolver.headerName());
        return ipResolver.resolve(request.getRemoteAddr(), header);
    }

    public boolean allowGlobal(HttpServletRequest request) {
        return limiter.tryAcquire("global:" + clientIp(request), 300, Duration.ofMinutes(1));
    }

    /** Per IP, plus per email address where one is involved, so neither can be hammered. */
    public void auth(HttpServletRequest request, String action, String email, int perIp, int perEmail, Duration window) {
        require(limiter.tryAcquire(action + ":ip:" + clientIp(request), perIp, window));
        if (email != null && !email.isBlank()) {
            require(limiter.tryAcquire(action + ":email:" + email.trim().toLowerCase(Locale.ROOT), perEmail, window));
        }
    }

    public void user(String action, Object userId, int limit, Duration window) {
        require(limiter.tryAcquire(action + ":user:" + userId, limit, window));
    }

    private static void require(boolean allowed) {
        if (!allowed) {
            throw ApiException.tooManyRequests();
        }
    }
}
