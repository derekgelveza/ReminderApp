package com.derekgelvez.user.ai;

import com.derekgelvez.user.config.AppProperties;
import com.derekgelvez.user.model.VideoLink;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds real tutorial videos with the YouTube Data API v3 (search.list).
 *
 * The model only ever supplies a short search phrase. Video links are built here from
 * IDs returned by YouTube and checked against ^[A-Za-z0-9_-]{11}$, so neither the model
 * nor a user can put an arbitrary URL in front of another user. The API key stays on the
 * server. Without a key, GuideService falls back to SearXNG video search, and if that finds
 * nothing the app shows a YouTube search link.
 */
@Component
public class YouTubeClient {
    private static final Logger log = LoggerFactory.getLogger(YouTubeClient.class);
    private static final int MAX_RESULTS = 5;

    private final AppProperties.Youtube config;
    private final RestClient http;

    public YouTubeClient(AppProperties properties) {
        this.config = properties.youtube();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public boolean configured() {
        return config.configured();
    }

    public List<VideoLink> search(String query) {
        List<VideoLink> out = new ArrayList<>();
        if (!config.configured() || query == null || query.isBlank()) {
            return out;
        }
        URI uri = UriComponentsBuilder.fromUriString("https://www.googleapis.com/youtube/v3/search")
                .queryParam("part", "snippet")
                .queryParam("type", "video")
                .queryParam("maxResults", MAX_RESULTS)
                .queryParam("safeSearch", "strict")
                .queryParam("videoEmbeddable", "true")
                .queryParam("relevanceLanguage", "en")
                .queryParam("q", query)
                .queryParam("key", config.apiKey())
                .encode()
                .build()
                .toUri();
        try {
            SearchResponse response = http.get().uri(uri).retrieve().body(SearchResponse.class);
            if (response == null || response.items() == null) {
                return out;
            }
            for (Item item : response.items()) {
                if (item.id() == null || item.snippet() == null) {
                    continue;
                }
                VideoLink link = new VideoLink(
                        item.id().videoId(),
                        InputSanitizer.clean(unescape(item.snippet().title()), 150),
                        InputSanitizer.clean(unescape(item.snippet().channelTitle()), 80));
                if (link.valid()) {
                    out.add(link);
                }
            }
        } catch (RestClientException e) {
            // Never log the URI: it contains the API key.
            log.warn("youtube search failed: {}", e.getClass().getSimpleName());
        }
        return out;
    }

    public static String searchUrl(String query) {
        return UriComponentsBuilder.fromUriString("https://www.youtube.com/results")
                .queryParam("search_query", query == null ? "" : query)
                .encode()
                .build()
                .toUriString();
    }

    /** YouTube returns HTML-escaped titles; decode the common entities (the app shows plain text). */
    static String unescape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&amp;", "&");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResponse(List<Item> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Item(Id id, Snippet snippet) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Id(String videoId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Snippet(String title, String channelTitle) {
    }
}
