package com.derekgelvez.user.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns fetched HTML into plain text for the model. No scripts, styles or markup survive. */
public final class HtmlText {
    private static final Pattern DROP_BLOCKS = Pattern.compile(
            "(?is)<(script|style|noscript|svg|iframe|template|head|nav|footer|form)\\b.*?</\\1\\s*>");
    private static final Pattern COMMENTS = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern BREAKS = Pattern.compile("(?i)<(br|/p|/li|/h[1-6]|/tr|/div)\\b[^>]*>");
    private static final Pattern TAGS = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?[0-9a-fA-F]{1,6});");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\r]+");
    private static final Pattern NEWLINES = Pattern.compile("\\n\\s*\\n+");

    private HtmlText() {
    }

    public static String toText(String html, int maxChars) {
        if (html == null) {
            return "";
        }
        String s = COMMENTS.matcher(html).replaceAll(" ");
        s = DROP_BLOCKS.matcher(s).replaceAll(" ");
        s = BREAKS.matcher(s).replaceAll("\n");
        s = TAGS.matcher(s).replaceAll(" ");
        s = decodeEntities(s);
        s = s.replace('<', ' ').replace('>', ' ');
        s = s.replaceAll("[\\p{Cc}&&[^\\n]]", " ");
        s = SPACES.matcher(s).replaceAll(" ");
        s = s.replaceAll(" ?\n ?", "\n");
        s = NEWLINES.matcher(s).replaceAll("\n").trim();
        return s.length() > maxChars ? s.substring(0, maxChars) : s;
    }

    static String decodeEntities(String s) {
        s = s.replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">");
        Matcher m = NUMERIC_ENTITY.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String g = m.group(1);
            int cp;
            try {
                cp = g.startsWith("x") || g.startsWith("X") ? Integer.parseInt(g.substring(1), 16) : Integer.parseInt(g);
            } catch (NumberFormatException e) {
                cp = ' ';
            }
            String rep = Character.isValidCodePoint(cp) && cp >= 0x20 ? new String(Character.toChars(cp)) : " ";
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString().replace("&amp;", "&");
    }
}
