package com.derekgelvez.user.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Two-phase generation with the local model.
 *
 * Time budget: research rounds stop starting after 35 s and each model call times out at
 * AI_TIMEOUT (default 50 s), keeping the request under Cloudflare's 100 s origin timeout.
 *
 * Phase 1 (research): the model may call web_search (max 3) and read_page (max 2, only for
 * URLs that web_search returned in this same request). Tools are executed here, by server
 * code; the model never makes a network call itself. Budgets cap rounds, calls and the
 * amount of web text fed back.
 *
 * Phase 2 (answer): a fresh conversation with no tools, the task, and the research notes
 * marked as untrusted data. Ollama's "format" constrains the reply to the guide JSON schema.
 * The result then goes through GuideOutputValidator like before.
 */
@Component
public class LocalGuideGenerator {
    private static final Logger log = LoggerFactory.getLogger(LocalGuideGenerator.class);
    static final int MAX_ROUNDS = 4;
    static final int MAX_SEARCHES = 3;
    static final int MAX_FETCHES = 2;
    static final int MAX_RESEARCH_CHARS = 9000;
    /** Research stops starting new rounds after this, so the whole request stays under Cloudflare's 100 s limit. */
    static final long RESEARCH_BUDGET_NANOS = 35_000_000_000L;

    private final LocalModelClient model;
    private final WebSearchClient search;
    private final WebFetcher fetcher;

    public LocalGuideGenerator(LocalModelClient model, WebSearchClient search, WebFetcher fetcher) {
        this.model = model;
        this.search = search;
        this.fetcher = fetcher;
    }

    public boolean available() {
        return model.available();
    }

    public Optional<GuideOutputValidator.RawGuide> generate(String taskMessage) {
        String research = search.available() ? research(taskMessage) : "";

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(msg("system", GuidePrompt.GUIDE_SYSTEM));
        String user = research.isBlank() ? taskMessage
                : taskMessage + "\n" + GuidePrompt.researchBlock(research, MAX_RESEARCH_CHARS);
        messages.add(msg("user", user));

        return model.chat(messages, null, GuidePrompt.guideSchema()).flatMap(reply -> {
            try {
                String json = MiniJson.extractObject(reply.content());
                if (!(MiniJson.parse(json) instanceof Map<?, ?> parsed)) {
                    return Optional.empty();
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) parsed;
                return Optional.of(new GuideOutputValidator.RawGuide(
                        MiniJson.str(m, "scope"), MiniJson.str(m, "summary"), MiniJson.strList(m, "steps"),
                        MiniJson.strList(m, "tools_and_supplies"), MiniJson.strList(m, "safety_notes"),
                        MiniJson.str(m, "video_search_query")));
            } catch (MiniJson.JsonException e) {
                log.warn("model returned invalid JSON");
                return Optional.empty();
            }
        });
    }

    /** Runs the tool loop and returns the collected notes (search results, page excerpts, model notes). */
    String research(String taskMessage) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(msg("system", GuidePrompt.RESEARCH_SYSTEM));
        messages.add(msg("user", taskMessage));
        List<Map<String, Object>> tools = GuidePrompt.researchTools(fetcher.available());

        Set<String> allowedUrls = new HashSet<>();
        StringBuilder notes = new StringBuilder();
        int searches = 0;
        int fetches = 0;

        long started = System.nanoTime();
        for (int round = 0; round < MAX_ROUNDS; round++) {
            if (System.nanoTime() - started > RESEARCH_BUDGET_NANOS) {
                break;
            }
            Optional<LocalModelClient.Reply> reply = model.chat(messages, tools, null);
            if (reply.isEmpty()) {
                break;
            }
            LocalModelClient.Reply r = reply.get();
            if (r.toolCalls().isEmpty()) {
                if (!r.content().contains("NO_RESEARCH")) {
                    notes.append("Notes: ").append(InputSanitizer.clean(r.content(), 1500)).append('\n');
                }
                break;
            }
            messages.add(r.rawMessage());
            for (LocalModelClient.ToolCall call : r.toolCalls().subList(0, Math.min(3, r.toolCalls().size()))) {
                String result;
                if (GuidePrompt.SEARCH_TOOL.equals(call.name()) && searches < MAX_SEARCHES) {
                    searches++;
                    result = runSearch(call.arguments(), allowedUrls);
                } else if (GuidePrompt.FETCH_TOOL.equals(call.name()) && fetches < MAX_FETCHES && fetcher.available()) {
                    fetches++;
                    result = runFetch(call.arguments(), allowedUrls);
                } else {
                    result = "Tool not available or budget used up. Write your notes now.";
                }
                notes.append(result).append('\n');
                messages.add(toolMsg(call.name(), result));
                if (notes.length() > MAX_RESEARCH_CHARS) {
                    break;
                }
            }
            if (notes.length() > MAX_RESEARCH_CHARS) {
                break;
            }
        }
        log.info("research searches={} fetches={} chars={}", searches, fetches, notes.length());
        return notes.toString();
    }

    private String runSearch(Map<String, Object> args, Set<String> allowedUrls) {
        Object q = args.get("query");
        String query = q instanceof String s ? InputSanitizer.clean(s, 100) : "";
        if (query.isEmpty()) {
            return "web_search needs a query.";
        }
        List<WebSearchClient.Result> results = search.search(query, 5);
        if (results.isEmpty()) {
            return "No results for: " + query;
        }
        StringBuilder sb = new StringBuilder("Search results for: ").append(query).append('\n');
        int n = 1;
        for (WebSearchClient.Result res : results) {
            allowedUrls.add(res.url());
            sb.append('[').append(n++).append("] ").append(res.title()).append(" | ").append(res.snippet())
                    .append(" | ").append(res.url()).append('\n');
        }
        return sb.toString();
    }

    private String runFetch(Map<String, Object> args, Set<String> allowedUrls) {
        Object u = args.get("url");
        String url = u instanceof String s ? s.trim() : "";
        if (!allowedUrls.contains(url)) {
            return "Not allowed: only URLs returned by web_search can be read.";
        }
        return fetcher.fetchText(url)
                .map(text -> "Page text (" + url + "):\n" + text)
                .orElse("Could not read that page.");
    }

    private static Map<String, Object> msg(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    private static Map<String, Object> toolMsg(String toolName, String content) {
        Map<String, Object> m = msg("tool", content);
        m.put("tool_name", toolName);
        return m;
    }
}
