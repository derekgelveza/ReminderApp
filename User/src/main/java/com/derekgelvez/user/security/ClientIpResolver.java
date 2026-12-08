package com.derekgelvez.user.security;

import java.util.regex.Pattern;

/**
 * Works out the caller's IP for rate limiting.
 *
 * A forwarding header is trusted only when (a) one is configured and (b) the direct
 * peer is a private/loopback address, i.e. the request came through our own proxy
 * (Cloudflare Tunnel -> Traefik -> pod). A client on the internet can't set the
 * direct peer, so it can't spoof its way around the limits.
 */
public final class ClientIpResolver {
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:]{2,45}$");

    private final String trustedHeader;

    public ClientIpResolver(String trustedHeader) {
        this.trustedHeader = trustedHeader == null || trustedHeader.isBlank() ? null : trustedHeader.trim();
    }

    public String headerName() {
        return trustedHeader;
    }

    public String resolve(String remoteAddr, String headerValue) {
        if (trustedHeader != null && headerValue != null && isPrivate(remoteAddr)) {
            String candidate = headerValue.split(",")[0].trim();
            if (isIpLiteral(candidate)) {
                return candidate;
            }
        }
        return remoteAddr == null ? "unknown" : remoteAddr;
    }

    static boolean isIpLiteral(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        var m = IPV4.matcher(s);
        if (m.matches()) {
            for (int i = 1; i <= 4; i++) {
                if (Integer.parseInt(m.group(i)) > 255) {
                    return false;
                }
            }
            return true;
        }
        return s.contains(":") && IPV6.matcher(s).matches();
    }

    static boolean isPrivate(String ip) {
        if (ip == null) {
            return false;
        }
        if (ip.equals("::1") || ip.startsWith("fc") || ip.startsWith("fd") || ip.startsWith("fe80")) {
            return true;
        }
        var m = IPV4.matcher(ip.startsWith("::ffff:") ? ip.substring(7) : ip);
        if (!m.matches()) {
            return false;
        }
        int a = Integer.parseInt(m.group(1));
        int b = Integer.parseInt(m.group(2));
        return a == 10 || a == 127
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168)
                || (a == 100 && b >= 64 && b <= 127);
    }
}
