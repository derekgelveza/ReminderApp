package com.derekgelvez.user.ai;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Cleans and checks user text before it can reach the model or the database.
 *
 * - NFKC-normalizes (folds look-alike/full-width characters so filters can't be dodged).
 * - Removes control and format characters: newlines, zero-width spaces, bidi overrides.
 *   This also guarantees the list separators used in storage can't appear in content.
 * - Rejects URLs, email addresses, markup and template/injection punctuation. Task titles
 *   never need them, and most prompt-injection payloads do.
 */
public final class InputSanitizer {
    private static final Pattern CONTROL_OR_FORMAT = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Co}\\p{Cn}\\u2028\\u2029]");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern URL_LIKE = Pattern.compile(
            "(?i)(https?:|ftp:|file:|javascript:|data:|www\\.|://|\\b[a-z0-9-]+\\.(com|net|org|io|ai|co|app|dev|xyz|ru|cn|info|biz|me|ly|gg|tk)\\b)");
    private static final Pattern EMAIL_LIKE = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
    private static final Pattern FORBIDDEN_CHARS = Pattern.compile("[<>{}\\[\\]`|\\\\]");

    public static final class RejectedInputException extends RuntimeException {
        public RejectedInputException(String field) {
            super(field);
        }
    }

    private InputSanitizer() {
    }

    /** Normalizes text without rejecting anything. Use for display names and free-text fields. */
    public static String clean(String raw, int maxLength) {
        if (raw == null) {
            return "";
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        s = CONTROL_OR_FORMAT.matcher(s).replaceAll(" ");
        s = SPACES.matcher(s).replaceAll(" ").trim();
        if (s.length() > maxLength) {
            s = s.substring(0, maxLength).trim();
        }
        return s;
    }

    /** Cleans text that will be shown to the model. Throws if it contains links, emails or markup. */
    public static String forModel(String raw, int maxLength, String field) {
        String s = clean(raw, maxLength);
        if (s.isEmpty() || URL_LIKE.matcher(s).find() || EMAIL_LIKE.matcher(s).find() || FORBIDDEN_CHARS.matcher(s).find()) {
            throw new RejectedInputException(field);
        }
        return s;
    }

    public static List<String> forModel(List<String> raw, int maxItems, int maxLength, String field) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String item : raw) {
            if (out.size() >= maxItems) {
                break;
            }
            out.add(forModel(item, maxLength, field));
        }
        return out;
    }

    public static List<String> clean(List<String> raw, int maxItems, int maxLength) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String item : raw) {
            String c = clean(item, maxLength);
            if (!c.isEmpty() && out.size() < maxItems) {
                out.add(c);
            }
        }
        return out;
    }

    /** Lowercase, punctuation-free form used for cache keys and keyword checks. */
    public static String normalizeKey(String s) {
        return clean(s, 200).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }
}
