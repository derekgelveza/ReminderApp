package com.derekgelvez.user.ai;

import com.derekgelvez.user.model.GuideScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Validates what the model returned. Model output is untrusted data: it is length-capped,
 * stripped of control characters, and any item containing a link, email, phone number or
 * markup is dropped. If what's left isn't a usable guide, the caller falls back to a
 * fixed guide. The app renders these strings as plain text only.
 */
public final class GuideOutputValidator {
    public static final int MAX_STEPS = 12;
    public static final int MAX_STEP_LEN = 240;
    public static final int MAX_TOOLS = 15;
    public static final int MAX_TOOL_LEN = 60;
    public static final int MAX_SAFETY = 5;
    public static final int MAX_SAFETY_LEN = 200;
    public static final int MAX_SUMMARY_LEN = 200;
    public static final int MAX_QUERY_LEN = 80;

    private static final Pattern URL_LIKE = Pattern.compile(
            "(?i)(https?:|www\\.|://|\\b[a-z0-9-]+\\.(com|net|org|io|ai|co|app|dev|xyz|ru|cn|info|biz|me|ly|gg|tk)\\b)");
    private static final Pattern EMAIL_LIKE = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
    private static final Pattern PHONE_LIKE = Pattern.compile("(\\+?\\d[\\d\\s().-]{8,}\\d)");
    private static final Pattern MARKUP = Pattern.compile("[<>`]|\\]\\(|\\{\\{");

    /** Raw fields as the model produced them (before validation). */
    public record RawGuide(String scope, String summary, List<String> steps, List<String> toolsAndSupplies,
                           List<String> safetyNotes, String videoSearchQuery) {
    }

    private GuideOutputValidator() {
    }

    public static Optional<GuideDraft> validate(RawGuide raw, String fallbackQuery) {
        if (raw == null || raw.scope() == null) {
            return Optional.empty();
        }
        GuideScope scope;
        try {
            scope = GuideScope.valueOf(raw.scope().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (scope == GuideScope.HIGH_RISK) {
            return Optional.of(GuideDraft.highRisk());
        }
        if (scope == GuideScope.OUT_OF_SCOPE) {
            return Optional.of(GuideDraft.outOfScope());
        }

        String summary = safeText(raw.summary(), MAX_SUMMARY_LEN);
        List<String> steps = safeList(raw.steps(), MAX_STEPS, MAX_STEP_LEN);
        List<String> tools = safeList(raw.toolsAndSupplies(), MAX_TOOLS, MAX_TOOL_LEN);
        List<String> safety = safeList(raw.safetyNotes(), MAX_SAFETY, MAX_SAFETY_LEN);

        if (summary == null || steps.size() < 2) {
            return Optional.empty();
        }
        if (safety.isEmpty()) {
            safety = List.of("Follow the manufacturer's instructions and stop if anything seems unsafe.");
        }
        String query = safeText(raw.videoSearchQuery(), MAX_QUERY_LEN);
        if (query == null) {
            query = InputSanitizer.clean(fallbackQuery, MAX_QUERY_LEN);
        }
        return Optional.of(new GuideDraft(GuideScope.IN_SCOPE, summary, steps, tools, safety, query, List.of(), true));
    }

    static String safeText(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        String c = InputSanitizer.clean(s, maxLen);
        if (c.isEmpty() || URL_LIKE.matcher(c).find() || EMAIL_LIKE.matcher(c).find()
                || PHONE_LIKE.matcher(c).find() || MARKUP.matcher(c).find()) {
            return null;
        }
        return c;
    }

    static List<String> safeList(List<String> in, int maxItems, int maxLen) {
        List<String> out = new ArrayList<>();
        if (in == null) {
            return out;
        }
        for (String s : in) {
            if (out.size() >= maxItems) {
                break;
            }
            String c = safeText(s, maxLen);
            if (c != null) {
                out.add(c);
            }
        }
        return out;
    }
}
