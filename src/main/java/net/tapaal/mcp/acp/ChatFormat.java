package net.tapaal.mcp.acp;

import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The agent's text as the HTML the chat panel shows: paragraphs, bullet and numbered lists, fenced code blocks and
 * `code` in monospace, **bold**, and element ids (p6, t12, a33, c5, q73, n4, s2) as links "id:p6" when they are
 * elements of the selected net. Everything else is escaped, so the agent's text can never add HTML of its own.
 */
public final class ChatFormat {
    /** An element id standing alone: not part of a longer word, number or name like "Sender.p6". */
    private static final Pattern ID = Pattern.compile("(?<![\\w.])([ptsacqn][0-9]+)(?![\\w])");
    private static final Pattern BULLET = Pattern.compile("^\\s*[-*•]\\s+(.*)$");
    private static final Pattern NUMBERED = Pattern.compile("^\\s*[0-9]+[.)]\\s+(.*)$");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    /** The link target of an element id. */
    public static final String LINK_PREFIX = "id:";

    private ChatFormat() {}

    /** {@code text} with &amp;, &lt;, &gt; and &quot; escaped. */
    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * The HTML body of {@code text} (no html or body tags).
     *
     * @param isId whether an id-like word is an element of the selected net (only those become links)
     */
    public static String toHtml(String text, Predicate<String> isId) {
        StringBuilder out = new StringBuilder();
        String[] lines = text.replace("\r\n", "\n").split("\n", -1);
        StringBuilder paragraph = new StringBuilder();
        String list = null; // "ul" or "ol" while in a list
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.strip().startsWith("```")) {
                flush(out, paragraph);
                list = endList(out, list);
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].strip().startsWith("```")) {
                    if (code.length() > 0) code.append('\n');
                    code.append(lines[i]);
                    i++;
                }
                out.append("<pre>").append(escape(code.toString())).append("</pre>");
                continue;
            }
            Matcher bullet = BULLET.matcher(line);
            Matcher numbered = NUMBERED.matcher(line);
            String kind = bullet.matches() ? "ul" : numbered.matches() ? "ol" : null;
            if (kind != null) {
                flush(out, paragraph);
                if (!kind.equals(list)) {
                    endList(out, list);
                    out.append('<').append(kind).append('>');
                    list = kind;
                }
                out.append("<li>").append(inline(kind.equals("ul") ? bullet.group(1) : numbered.group(1), isId)).append("</li>");
                continue;
            }
            if (line.isBlank()) {
                flush(out, paragraph);
                list = endList(out, list);
                continue;
            }
            list = endList(out, list);
            if (paragraph.length() > 0) paragraph.append("<br>");
            paragraph.append(inline(line, isId));
        }
        flush(out, paragraph);
        endList(out, list);
        return out.toString();
    }

    private static void flush(StringBuilder out, StringBuilder paragraph) {
        if (paragraph.length() == 0) return;
        out.append("<p>").append(paragraph).append("</p>");
        paragraph.setLength(0);
    }

    private static String endList(StringBuilder out, String list) {
        if (list != null) out.append("</").append(list).append('>');
        return null;
    }

    /** One line: `code` spans in monospace, **bold**, ids linked; the rest escaped. */
    static String inline(String line, Predicate<String> isId) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (at < line.length()) {
            int open = line.indexOf('`', at);
            int close = open < 0 ? -1 : line.indexOf('`', open + 1);
            if (open < 0 || close < 0) {
                out.append(plain(line.substring(at), isId));
                break;
            }
            out.append(plain(line.substring(at, open), isId));
            out.append("<code>").append(links(escape(line.substring(open + 1, close)), isId)).append("</code>");
            at = close + 1;
        }
        return out.toString();
    }

    private static String plain(String text, Predicate<String> isId) {
        String html = BOLD.matcher(escape(text)).replaceAll("<b>$1</b>");
        return links(html, isId);
    }

    /** Links the ids in already escaped text (escaping adds no letters followed by digits). */
    private static String links(String html, Predicate<String> isId) {
        Matcher m = ID.matcher(html);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String id = m.group(1);
            String replacement = isId.test(id) ? "<a href=\"" + LINK_PREFIX + id + "\">" + id + "</a>" : id;
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }
}
