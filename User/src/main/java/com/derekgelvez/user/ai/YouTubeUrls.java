package com.derekgelvez.user.ai;

import com.derekgelvez.user.model.VideoLink;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts a validated YouTube video ID from a search-result URL. Anything else is rejected. */
public final class YouTubeUrls {
    private static final Pattern WATCH_V = Pattern.compile("(?:^|&)v=([A-Za-z0-9_-]{11})(?:&|$)");
    private static final Pattern PATH_ID = Pattern.compile("^/(?:shorts|embed|live)/([A-Za-z0-9_-]{11})/?$");
    private static final Pattern SHORT_ID = Pattern.compile("^/([A-Za-z0-9_-]{11})/?$");

    private YouTubeUrls() {
    }

    public static Optional<String> videoId(String url) {
        if (url == null || url.length() > 300) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (uri.getScheme() == null || !uri.getScheme().toLowerCase(Locale.ROOT).startsWith("http") || uri.getHost() == null) {
            return Optional.empty();
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        Matcher m;
        if (host.equals("youtu.be")) {
            m = SHORT_ID.matcher(path);
        } else if (host.equals("youtube.com") || host.equals("www.youtube.com") || host.equals("m.youtube.com")) {
            if (path.equals("/watch") && uri.getRawQuery() != null) {
                m = WATCH_V.matcher(uri.getRawQuery());
            } else {
                m = PATH_ID.matcher(path);
            }
        } else {
            return Optional.empty();
        }
        return m.find() && VideoLink.VIDEO_ID.matcher(m.group(1)).matches() ? Optional.of(m.group(1)) : Optional.empty();
    }
}
