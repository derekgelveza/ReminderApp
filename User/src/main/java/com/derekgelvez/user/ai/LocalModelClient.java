package com.derekgelvez.user.ai;

import com.derekgelvez.user.config.AppProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Talks to the self-hosted model through Ollama's /api/chat. Ollama runs in-cluster on the
 * GPU node; it has no authentication of its own, so it is reachable only from the API pod
 * (ClusterIP service + NetworkPolicy) and never exposed publicly.
 */
@Component
public class LocalModelClient {
    private static final Logger log = LoggerFactory.getLogger(LocalModelClient.class);

    public record ToolCall(String name, Map<String, Object> arguments) {
    }

    /** One assistant turn: text content and/or tool calls. */
    public record Reply(String content, List<ToolCall> toolCalls, Map<String, Object> rawMessage) {
    }

    private final AppProperties.Ai config;
    private final RestClient http;

    public LocalModelClient(AppProperties properties) {
        this.config = properties.ai();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(config.timeout());
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public boolean available() {
        return config.configured();
    }

    private volatile Boolean lastReachable;
    private volatile long lastCheckMillis;

    /** Whether Ollama answers and has the model, cached for 30 s. Never throws. */
    public boolean reachable() {
        if (!available()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (lastReachable != null && now - lastCheckMillis < 30_000) {
            return lastReachable;
        }
        boolean ok;
        try {
            TagsResponse tags = http.get().uri(base() + "/api/tags").retrieve().body(TagsResponse.class);
            ok = tags != null && tags.models() != null
                    && tags.models().stream().anyMatch(m -> m.name() != null && (m.name().equals(config.model())
                    || m.name().equals(config.model() + ":latest")));
        } catch (RestClientException e) {
            ok = false;
        }
        lastReachable = ok;
        lastCheckMillis = now;
        return ok;
    }

    /**
     * Loads the model into GPU memory (an empty /api/generate call) so the first real request
     * doesn't pay the load time. Called at startup and every 20 minutes; keep_alive holds it 30.
     */
    public void warmUp() {
        if (!available()) {
            return;
        }
        try {
            http.post().uri(base() + "/api/generate").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("model", config.model(), "keep_alive", "30m"))
                    .retrieve().toBodilessEntity();
            log.info("model warm model={}", config.model());
        } catch (RestClientException e) {
            log.warn("model warm-up failed: {}", e.getClass().getSimpleName());
        }
    }

    private String base() {
        return config.baseUrl().replaceAll("/+$", "");
    }

    /**
     * @param tools  Ollama tool definitions, or null for none
     * @param format JSON schema the answer must match, or null for free text
     * @return the assistant reply, or empty on any error. Never throws.
     */
    public Optional<Reply> chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools, Map<String, Object> format) {
        if (!available()) {
            return Optional.empty();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", messages);
        body.put("stream", false);
        body.put("keep_alive", "30m");
        body.put("options", Map.of(
                "temperature", 0.2,
                "num_predict", config.maxTokens(),
                "num_ctx", config.contextLength()));
        if (config.disableThinking()) {
            body.put("think", false);
        }
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
        }
        if (format != null) {
            body.put("format", format);
        }
        try {
            ChatResponse response = http.post()
                    .uri(base() + "/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(ChatResponse.class);
            if (response == null || response.message() == null) {
                return Optional.empty();
            }
            log.info("model call model={} prompt_tokens={} output_tokens={}",
                    config.model(), response.promptEvalCount(), response.evalCount());
            Message m = response.message();
            List<ToolCall> calls = m.toolCalls() == null ? List.of() : m.toolCalls().stream()
                    .filter(c -> c.function() != null && c.function().name() != null)
                    .map(c -> new ToolCall(c.function().name(),
                            c.function().arguments() == null ? Map.of() : c.function().arguments()))
                    .toList();
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("role", "assistant");
            raw.put("content", m.content() == null ? "" : m.content());
            if (!calls.isEmpty()) {
                raw.put("tool_calls", calls.stream()
                        .map(c -> Map.of("function", Map.of("name", c.name(), "arguments", c.arguments())))
                        .toList());
            }
            return Optional.of(new Reply(m.content() == null ? "" : m.content(), calls, raw));
        } catch (RestClientException e) {
            log.warn("model call failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TagsResponse(List<ModelTag> models) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ModelTag(String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(Message message,
                        @JsonProperty("prompt_eval_count") Integer promptEvalCount,
                        @JsonProperty("eval_count") Integer evalCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Message(String role, String content, @JsonProperty("tool_calls") List<RawToolCall> toolCalls) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawToolCall(Function function) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Function(String name, Map<String, Object> arguments) {
    }
}
