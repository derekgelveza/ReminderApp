package com.derekgelvez.user.config;

import com.derekgelvez.user.security.RateLimitService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * First line of defense, before authentication:
 *  - per-IP global rate limit (300 requests/minute)
 *  - bodies over 32 KB rejected (512 KB for /api/sync, which batches up to 300 reminders)
 *  - bodies must declare Content-Length (no chunked streaming) and be JSON
 * Keeps oversized or streaming bodies from tying up threads or memory.
 */
public class RequestGuardFilter extends OncePerRequestFilter {
    static final long MAX_BODY_BYTES = 32 * 1024;
    /** /api/sync carries up to 300 reminders per call. */
    static final long MAX_SYNC_BODY_BYTES = 512 * 1024;

    private final RateLimitService rateLimits;

    public RequestGuardFilter(RateLimitService rateLimits) {
        this.rateLimits = rateLimits;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!rateLimits.allowGlobal(request)) {
            write(response, 429, "RATE_LIMITED", "Too many requests. Try again later.");
            return;
        }
        String method = request.getMethod();
        boolean hasBody = "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method);
        long length = request.getContentLengthLong();
        boolean chunked = request.getHeader("Transfer-Encoding") != null;
        long max = "/api/sync".equals(request.getRequestURI()) ? MAX_SYNC_BODY_BYTES : MAX_BODY_BYTES;
        if (length > max || (length < 0 && chunked)) {
            write(response, 413, "PAYLOAD_TOO_LARGE", "Request body is too large.");
            return;
        }
        if (hasBody && length > 0) {
            String type = request.getContentType();
            if (type == null || !type.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) {
                write(response, 415, "UNSUPPORTED_MEDIA_TYPE", "Send JSON.");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    static void write(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
