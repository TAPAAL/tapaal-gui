package net.tapaal.mcp.acp;

import java.util.Set;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The agent's text as the chat panel's HTML. */
class ChatFormatTest {
    private static final Predicate<String> NONE = id -> false;

    @Test
    void everythingIsEscaped() {
        String html = ChatFormat.toHtml("<script>alert(\"x\")</script> & <b>bold</b>", NONE);
        assertEquals("<p>&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; &lt;b&gt;bold&lt;/b&gt;</p>", html);
        assertEquals("<div style=\"font-family: monospace; margin-top: 4px; margin-bottom: 4px\">&lt;html&gt;&lt;img src=x&gt;</div>", ChatFormat.toHtml("```\n<html><img src=x>\n```", NONE));
        assertEquals("<p><code>&lt;a href=&quot;x&quot;&gt;</code></p>", ChatFormat.toHtml("`<a href=\"x\">`", NONE));
    }

    @Test
    void paragraphsListsCodeAndBold() {
        assertEquals("<p>one<br>two</p><p>three</p>", ChatFormat.toHtml("one\ntwo\n\nthree", NONE));
        assertEquals("<p>Places:</p><ul><li>a</li><li><b>b</b></li></ul><ol><li>first</li><li>second</li></ol><p>end</p>",
            ChatFormat.toHtml("Places:\n- a\n* **b**\n1. first\n2) second\nend", NONE));
        assertEquals("<p>Run <code>verify</code> now</p><div style=\"font-family: monospace; margin-top: 4px; margin-bottom: 4px\">line 1<br>&nbsp;&nbsp;line 2</div>",
            ChatFormat.toHtml("Run `verify` now\n```java\nline 1\n  line 2\n```", NONE));
        assertEquals("<div style=\"font-family: monospace; margin-top: 4px; margin-bottom: 4px\">never closed</div>", ChatFormat.toHtml("```\nnever closed", NONE));
        assertEquals("<p>a `b</p>", ChatFormat.toHtml("a `b", NONE));
        assertEquals("<div style=\"font-family: monospace; margin-top: 4px; margin-bottom: 4px\">a&nbsp; b<br>&nbsp;<br>&nbsp;c d</div>", ChatFormat.toHtml("```\na  b\n\n c d\n```", NONE),
            "spaces kept, single spaces between words left to wrap at");
    }

    @Test
    void tablesWithAlignedColumns() {
        String text = "Run:\n| Step | Time | What happens |\n|---|:---:|--:|\n| 1 | 0 → 2 | Wait **2** |\n| 2 | 2 | `a|b` \\| c |\nend";
        assertEquals("<p>Run:</p><table border=\"1\" cellspacing=\"0\" cellpadding=\"3\">"
                + "<tr><th align=\"left\">Step</th><th align=\"center\">Time</th><th align=\"right\">What happens</th></tr>"
                + "<tr><td align=\"left\">1</td><td align=\"center\">0 → 2</td><td align=\"right\">Wait <b>2</b></td></tr>"
                + "<tr><td align=\"left\">2</td><td align=\"center\">2</td><td align=\"right\"><code>a|b</code> | c</td></tr>"
                + "</table><p>end</p>", ChatFormat.toHtml(text, NONE));
        String ragged = ChatFormat.toHtml("a | b\n--- | ---\nonly one\n| x | y | z |", NONE);
        assertEquals("<table border=\"1\" cellspacing=\"0\" cellpadding=\"3\"><tr><th align=\"left\">a</th><th align=\"left\">b</th></tr>"
            + "</table><p>only one<br>| x | y | z |</p>", ragged, "the table ends at a line without a pipe");
        assertEquals("<p>a | b<br>c</p>", ChatFormat.toHtml("a | b\nc", NONE), "no rule line, no table");
        assertTrue(ChatFormat.toHtml("| <td> |\n|---|", NONE).contains("<th align=\"left\">&lt;td&gt;</th>"));
        assertFalse(ChatFormat.toHtml("a | b\n---", NONE).contains("<table"), "a rule must have the header's columns");
        assertFalse(ChatFormat.toHtml("The guard is `p1 | p2`\n---", NONE).contains("<table"), "a pipe in code is no column");
        assertFalse(ChatFormat.toHtml("either a \\| b\n---", NONE).contains("<table"), "an escaped pipe is no column");
        assertTrue(ChatFormat.toHtml("| Only |\n|---|\n| one |", NONE).contains("<td align=\"left\">one</td>"), "one column with pipes");
        Predicate<String> net = Set.of("t3")::contains;
        assertTrue(ChatFormat.toHtml("| T |\n|---|\n| t3 |", net).contains("<a href=\"id:t3\">t3</a>"));
    }

    @Test
    void namesInBoldOrCodeBecomeLinks() {
        Predicate<String> net = Set.of("Start", "Sender.Buf", "p6")::contains;
        assertEquals("<p><b><a href=\"id:Start\">Start</a></b> holds a token; so does <code><a href=\"id:Sender.Buf\">Sender.Buf</a></code>.</p>",
            ChatFormat.toHtml("**Start** holds a token; so does `Sender.Buf`.", net));
        assertEquals("<p>Start, <b>End</b>, <b>Start here</b>, <b>a &lt; b</b></p>",
            ChatFormat.toHtml("Start, **End**, **Start here**, **a < b**", net), "only a whole bold name of the net, no plain words");
        assertEquals("<p><b><a href=\"id:p6\">p6</a></b></p>", ChatFormat.toHtml("**p6**", net), "an id in bold is linked once");
    }

    @Test
    void idsOfTheNetBecomeLinks() {
        Predicate<String> net = Set.of("p6", "t12", "q73", "c5")::contains;
        assertEquals("<p>See <a href=\"id:p6\">p6</a> and <a href=\"id:t12\">t12</a>, not p7.</p>",
            ChatFormat.toHtml("See p6 and t12, not p7.", net));
        assertEquals("<p><code><a href=\"id:q73\">q73</a></code></p>", ChatFormat.toHtml("`q73`", net));
        assertEquals("<ul><li><b><a href=\"id:c5\">c5</a></b></li></ul>", ChatFormat.toHtml("- **c5**", net));
        String words = ChatFormat.toHtml("Sender.p6 p6x a1p6 2p6 mp3 p6", net);
        assertEquals("<p>Sender.p6 p6x a1p6 2p6 mp3 <a href=\"id:p6\">p6</a></p>", words, "only ids standing alone");
        assertFalse(ChatFormat.toHtml("```\np6\n```", net).contains("<a"), "no links in code blocks");
        assertTrue(ChatFormat.toHtml("p6 &lt; q73", net).contains("&amp;lt;"));
    }

    @Test
    void headingsAreBoldTitlesWithoutTheirHashes() {
        String html = ChatFormat.toHtml("Intro\n## How to read the queries\nText\n### Details ###\n- item", NONE);
        assertFalse(html.contains("#"), html);
        assertTrue(html.contains("<b><font size=\"+1\">How to read the queries</font></b>"), html);
        assertTrue(html.contains("<b>Details</b>"), html);
        assertTrue(html.contains("<p>Intro</p>") && html.contains("<p>Text</p>") && html.contains("<li>item</li>"), html);
        assertTrue(ChatFormat.toHtml("#1 is not a heading", NONE).contains("#1"), "no space after # is text");
        assertTrue(ChatFormat.toHtml("```\n## in code\n```", NONE).contains("## in code"), "code keeps its #s");
    }
}
