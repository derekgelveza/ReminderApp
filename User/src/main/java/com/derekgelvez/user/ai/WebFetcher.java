package com.derekgelvez.user.ai;

import com.derekgelvez.user.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * Reads a web page for the model, as plain text.
 *
 * Guards, in order: the caller only passes URLs that came back from web_search in the same
 * request (see LocalGuideGenerator); UrlGuard (https, public IPs only); GET only, no
 * cookies, no auth headers; redirects followed manually (max 2) and each target re-checked;
 * HTML/plain text only; body capped (default 1 MB) and converted to at most 4,000 chars of
 * text. Nothing fetched is stored or shown to the user.
 */
@Component
public class WebFetcher {
    private static final Logger log = LoggerFactory.getLogger(WebFetcher.class);
    private static final int MAX_REDIRECTS = 2;
    public static final int MAX_TEXT_CHARS = 4000;

    private final AppProperties.Search config;
    private final UrlGuard guard = UrlGuard.system();
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public WebFetcher(AppProperties properties) {
        this.config = properties.search();
    }

    public boolean available() {
        return config.fetchEnabled();
    }

    public Optional<String> fetchText(String url) {
        if (!available()) {
            return Optional.empty();
        }
        try {
            URI current = URI.create(url);
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (!guard.allowed(current)) {
                    return Optional.empty();
                }
                HttpRequest request = HttpRequest.newBuilder(current)
                        .GET()
                        .timeout(Duration.ofSeconds(8))
                        .header("User-Agent", "HeadsUpGuideBot/1.0 (+maintenance tutorials)")
                        .header("Accept", "text/html,text/plain;q=0.9")
                        .build();
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    try (InputStream ignored = response.body()) {
                        Optional<String> location = response.headers().firstValue("location");
                        if (location.isEmpty()) {
                            return Optional.empty();
                        }
                        current = current.resolve(location.get());
                    }
                    continue;
                }
                try (InputStream body = response.body()) {
                    String type = response.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
                    if (status != 200 || !(type.startsWith("text/html") || type.startsWith("text/plain")
                            || type.startsWith("application/xhtml"))) {
                        return Optional.empty();
                    }
                    byte[] bytes = body.readNBytes(Math.max(1, config.maxFetchBytes()));
                    String raw = new String(bytes, StandardCharsets.UTF_8);
                    String text = type.startsWith("text/plain") ? InputSanitizer.clean(raw, MAX_TEXT_CHARS)
                            : HtmlText.toText(raw, MAX_TEXT_CHARS);
                    return text.isBlank() ? Optional.empty() : Optional.of(text);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            log.info("fetch failed: {}", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }
}
