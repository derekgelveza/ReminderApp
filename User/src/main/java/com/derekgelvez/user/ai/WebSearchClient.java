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
import java.util.Optional;

/**
 * Web search through the self-hosted SearXNG instance (in-cluster, no API key, not
 * public). SafeSearch is forced to strict. Results are untrusted data: titles and
 * snippets are cleaned and length-capped before the model sees them.
 */
@Component
public class WebSearchClient {
    private static final Logger log = LoggerFactory.getLogger(WebSearchClient.class);

    public record Result(String title, String url, String snippet) {
    }

    private final AppProperties.Search config;
    private final RestClient http;

    public WebSearchClient(AppProperties properties) {
        this.config = properties.search();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public boolean available() {
        return config.configured();
    }

    public List<Result> search(String query, int max) {
        return query(query, "general", max);
    }

    /** Video search, keeping only YouTube results with a valid video ID. */
    public List<VideoLink> youtubeVideos(String query, int max) {
        List<VideoLink> out = new ArrayList<>();
        for (Result r : query(query + " youtube", "videos", 20)) {
            Optional<String> id = YouTubeUrls.videoId(r.url());
            if (id.isPresent() && out.stream().noneMatch(v -> v.videoId().equals(id.get()))) {
                out.add(new VideoLink(id.get(), InputSanitizer.clean(r.title(), 150), ""));
                if (out.size() >= max) {
                    break;
                }
            }
        }
        return out;
    }

    private List<Result> query(String query, String category, int max) {
        List<Result> out = new ArrayList<>();
        String q = InputSanitizer.clean(query, 120);
        if (!available() || q.isEmpty()) {
            return out;
        }
        URI uri = UriComponentsBuilder.fromUriString(config.baseUrl())
                .path("/search")
                .queryParam("q", q)
                .queryParam("format", "json")
                .queryParam("categories", category)
                .queryParam("safesearch", 2)
                .queryParam("language", "en")
                .encode()
                .build()
                .toUri();
        try {
            SearchResponse response = http.get().uri(uri).retrieve().body(SearchResponse.class);
            if (response == null || response.results() == null) {
                return out;
            }
            for (RawResult r : response.results()) {
                if (r.url() == null || r.url().length() > 500 || !r.url().startsWith("http")) {
                    continue;
                }
                out.add(new Result(InputSanitizer.clean(r.title(), 150), r.url().trim(), InputSanitizer.clean(r.content(), 300)));
                if (out.size() >= max) {
                    break;
                }
            }
        } catch (RestClientException e) {
            log.warn("search failed: {}", e.getClass().getSimpleName());
        }
        return out;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResponse(List<RawResult> results) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawResult(String url, String title, String content) {
    }
}
