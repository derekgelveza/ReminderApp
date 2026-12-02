package com.derekgelvez.user.ai;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

/**
 * SSRF guard for the model's page reader. A URL is allowed only if it is https on port
 * 443, has no credentials, isn't an internal-looking hostname, and every address its host
 * resolves to is a public unicast address. Blocks loopback, RFC 1918, link-local (incl.
 * the 169.254.169.254 metadata address), CGNAT/Tailscale (100.64/10), ULA, multicast and
 * the other reserved ranges, so the model can never be steered at the homelab.
 *
 * The k8s NetworkPolicy blocks private ranges at the network layer as well, which also
 * covers DNS-rebinding between this check and the connection.
 */
public final class UrlGuard {
    private static final List<String> INTERNAL_SUFFIXES = List.of(
            ".local", ".localhost", ".internal", ".lan", ".home", ".home.arpa", ".corp", ".intranet",
            ".svc", ".cluster.local", ".ts.net", ".localdomain");

    private static final java.util.Set<String> INTERNAL_LABELS = java.util.Set.of(
            "lan", "local", "localhost", "internal", "intranet", "corp", "home", "svc", "cluster", "ts");

    /** DNS lookup, swappable in tests. */
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final Resolver resolver;

    public UrlGuard(Resolver resolver) {
        this.resolver = resolver;
    }

    public static UrlGuard system() {
        return new UrlGuard(InetAddress::getAllByName);
    }

    public boolean allowed(URI uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) {
            return false;
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return false;
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.equals("localhost") || !host.contains(".")) {
            return false;
        }
        for (String suffix : INTERNAL_SUFFIXES) {
            if (host.endsWith(suffix)) {
                return false;
            }
        }
        // Split-horizon names like nas.lan.example.com: any internal-looking label is refused.
        for (String label : host.split("\\.")) {
            if (INTERNAL_LABELS.contains(label)) {
                return false;
            }
        }
        try {
            InetAddress[] addresses = resolver.resolve(host);
            if (addresses == null || addresses.length == 0) {
                return false;
            }
            for (InetAddress a : addresses) {
                if (!isPublic(a)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int o0 = b[0] & 0xff, o1 = b[1] & 0xff, o2 = b[2] & 0xff;
            return !(o0 == 0                                   // 0.0.0.0/8
                    || o0 == 10                                // 10/8
                    || (o0 == 100 && o1 >= 64 && o1 <= 127)    // CGNAT / Tailscale
                    || o0 == 127
                    || (o0 == 169 && o1 == 254)
                    || (o0 == 172 && o1 >= 16 && o1 <= 31)
                    || (o0 == 192 && o1 == 0 && o2 == 0)       // IETF protocol assignments
                    || (o0 == 192 && o1 == 0 && o2 == 2)       // TEST-NET-1
                    || (o0 == 192 && o1 == 168)
                    || (o0 == 198 && (o1 == 18 || o1 == 19))   // benchmarking
                    || (o0 == 198 && o1 == 51 && o2 == 100)    // TEST-NET-2
                    || (o0 == 203 && o1 == 0 && o2 == 113)     // TEST-NET-3
                    || o0 >= 224);                             // multicast + reserved
        }
        if (a instanceof Inet6Address) {
            int first = b[0] & 0xff;
            if ((first & 0xfe) == 0xfc) {                      // fc00::/7 unique local
                return false;
            }
            boolean v4Mapped = true;                           // ::ffff:a.b.c.d
            for (int i = 0; i < 10; i++) {
                if (b[i] != 0) {
                    v4Mapped = false;
                    break;
                }
            }
            if (v4Mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try {
                    return isPublic(InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
            if (first == 0x20 && (b[1] & 0xff) == 0x01 && (b[2] & 0xff) == 0x0d && (b[3] & 0xff) == 0xb8) {
                return false;                                  // 2001:db8::/32 documentation
            }
            return (first & 0xe0) == 0x20;                     // only global unicast 2000::/3
        }
        return false;
    }
}
