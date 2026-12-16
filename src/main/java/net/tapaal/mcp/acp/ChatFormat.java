package net.tapaal.mcp.acp;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The agent's text as the HTML the chat panel shows: paragraphs, bullet and numbered lists, tables ("| a | b |" rows
 * under a "|---|---|" line, with the columns' alignment), fenced code blocks (wrapping) and `code` in monospace, **bold**, and element ids (p6, t12, a33, c5, q73, n4, s2) as links "id:p6" when they are
 * elements of the selected net, and so are element names written in bold or as `code` (link "id:Start"). Everything else is escaped, so the agent's text can never add HTML of its own.
 */
public final class ChatFormat {
    /** An element id standing alone: not part of a longer word, number or name like "Sender.p6". */
    private static final Pattern ID = Pattern.compile("(?<![\\w.])([ptsacqn][0-9]+)(?![\\w])");
    private static final Pattern BULLET = Pattern.compile("^\\s*[-*•]\\s+(.*)$");
    private static final Pattern NUMBERED = Pattern.compile("^\\s*[0-9]+[.)]\\s+(.*)$");
    /** A markdown heading, "# Title" to "###### Title" (closing #s dropped): shown as a bold title line. */
    private static final Pattern HEADING = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*?)(\\s+#+)?\\s*$");
    /** The line under a table's header: cells of dashes, each with an optional colon at either end. */
    private static final Pattern TABLE_RULE = Pattern.compile("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    /** An element's name as TAPAAL allows it, alone or as Component.Name. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?");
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
                out.append(codeBlock(code.toString()));
                continue;
            }
            List<String> header = line.contains("|") && i + 1 < lines.length && TABLE_RULE.matcher(lines[i + 1]).matches()
                ? cells(line) : null;
            List<String> rules = header == null ? null : cells(lines[i + 1]);
            // One column only when the rule line has a pipe: "`a|b`" over "---" is text under a rule, not a table.
            if (header != null && header.size() == rules.size() && (header.size() > 1 || lines[i + 1].contains("|"))) {
                flush(out, paragraph);
                list = endList(out, list);
                List<String> align = new ArrayList<>();
                for (String rule : rules) {
                    align.add(rule.endsWith(":") ? rule.startsWith(":") ? "center" : "right" : "left");
                }
                out.append("<table border=\"1\" cellspacing=\"0\" cellpadding=\"3\">");
                row(out, header, "th", align, isId);
                i += 2;
                while (i < lines.length && lines[i].contains("|") && !lines[i].isBlank()) {
                    row(out, cells(lines[i]), "td", align, isId);
                    i++;
                }
                i--;
                out.append("</table>");
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                flush(out, paragraph);
                list = endList(out, list);
                // a title of its own, bold; one or two #s a little larger, as section titles
                boolean large = heading.group(1).length() <= 2;
                out.append("<p style=\"margin-top: 8px\"><b>").append(large ? "<font size=\"+1\">" : "")
                    .append(inline(heading.group(2), isId)).append(large ? "</font>" : "").append("</b></p>");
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

    /**
     * A fenced code block, in monospace with its spaces kept, that wraps at the window's edge: a {@code <pre>} would be
     * as wide as its longest line and make the whole message wider than the window.
     */
    static String codeBlock(String code) {
        StringBuilder out = new StringBuilder("<div style=\"font-family: monospace; margin-top: 4px; margin-bottom: 4px\">");
        String[] lines = code.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) out.append("<br>");
            String line = escape(lines[i]);
            // The indentation, and a space before another space, would collapse in HTML: keep them as non-breaking.
            int indent = 0;
            while (indent < line.length() && line.charAt(indent) == ' ') indent++;
            line = "&nbsp;".repeat(indent) + line.substring(indent).replaceAll(" (?= )", "&nbsp;");
            out.append(line.isEmpty() ? "&nbsp;" : line);
        }
        return out.append("</div>").toString();
    }

    /** One table row; a row with fewer cells than the header is filled up, extra cells are dropped. */
    private static void row(StringBuilder out, List<String> cells, String tag, List<String> align, Predicate<String> isId) {
        out.append("<tr>");
        for (int c = 0; c < align.size(); c++) {
            out.append('<').append(tag).append(" align=\"").append(align.get(c)).append("\">")
                .append(c < cells.size() ? inline(cells.get(c), isId) : "").append("</").append(tag).append('>');
        }
        out.append("</tr>");
    }

    /** The cells of a table line, trimmed: split at "|" outside `code`, except "\\|"; outer pipes are optional. */
    static List<String> cells(String line) {
        String s = line.strip();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length() - 1);
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean code = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length() && s.charAt(i + 1) == '|') {
                cell.append('|');
                i++;
            } else if (ch == '|' && !code) {
                cells.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                if (ch == '`') code = !code;
                cell.append(ch);
            }
        }
        cells.add(cell.toString().strip());
        return cells;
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
            out.append("<code>").append(nameLink(escape(line.substring(open + 1, close)), isId)).append("</code>");
            at = close + 1;
        }
        return out.toString();
    }

    private static String plain(String text, Predicate<String> isId) {
        String escaped = escape(text);
        Matcher bold = BOLD.matcher(escaped);
        StringBuilder html = new StringBuilder();
        int at = 0;
        while (bold.find()) {
            html.append(links(escaped.substring(at, bold.start()), isId))
                .append("<b>").append(nameLink(bold.group(1), isId)).append("</b>");
            at = bold.end();
        }
        return html.append(links(escaped.substring(at), isId)).toString();
    }

    /**
     * Escaped {@code html} (bold or `code`) as a link when it is exactly an element's name (or Component.Name) in the
     * selected net; else with its ids linked. Names are letters, digits, _ and one dot, which escaping leaves alone.
     */
    private static String nameLink(String html, Predicate<String> isId) {
        String t = html.strip();
        if (NAME.matcher(t).matches() && !ID.matcher(t).matches() && isId.test(t)) {
            return "<a href=\"" + LINK_PREFIX + t + "\">" + t + "</a>";
        }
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
