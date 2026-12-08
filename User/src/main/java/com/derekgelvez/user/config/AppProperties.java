package com.derekgelvez.user.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Typed configuration bound from application.properties / environment variables.
 * Secrets arrive only through environment variables (see .env.example).
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(Mail mail, Security security, Ai ai, Search search, Youtube youtube) {

    public record Mail(String host, int port, String username, String password, String from) {
    }

    public record Security(
            String jwtSecret,
            String jwtIssuer,
            String jwtAudience,
            Duration accessTokenTtl,
            Duration refreshTokenTtl,
            String codePepper,
            String clientIpHeader
    ) {
    }

    /** Self-hosted model served by Ollama on the GPU node. */
    public record Ai(
            boolean enabled,
            String baseUrl,
            String model,
            boolean disableThinking,
            int maxTokens,
            int contextLength,
            int maxConcurrent,
            Duration timeout,
            int perUserDailyLimit,
            int globalDailyLimit,
            Duration cacheTtl
    ) {
        public boolean configured() {
            return enabled && baseUrl != null && !baseUrl.isBlank() && model != null && !model.isBlank();
        }
    }

    /** Self-hosted SearXNG gives the model web search; fetchEnabled lets it read result pages. */
    public record Search(boolean enabled, String baseUrl, boolean fetchEnabled, int maxFetchBytes) {
        public boolean configured() {
            return enabled && baseUrl != null && !baseUrl.isBlank();
        }
    }

    public record Youtube(String apiKey) {
        public boolean configured() {
            return apiKey != null && !apiKey.isBlank();
        }
    }
}
