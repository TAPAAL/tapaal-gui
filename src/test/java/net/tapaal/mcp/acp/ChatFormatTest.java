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
        assertEquals("<pre>&lt;html&gt;&lt;img src=x&gt;</pre>", ChatFormat.toHtml("```\n<html><img src=x>\n```", NONE));
        assertEquals("<p><code>&lt;a href=&quot;x&quot;&gt;</code></p>", ChatFormat.toHtml("`<a href=\"x\">`", NONE));
    }

    @Test
    void paragraphsListsCodeAndBold() {
        assertEquals("<p>one<br>two</p><p>three</p>", ChatFormat.toHtml("one\ntwo\n\nthree", NONE));
        assertEquals("<p>Places:</p><ul><li>a</li><li><b>b</b></li></ul><ol><li>first</li><li>second</li></ol><p>end</p>",
            ChatFormat.toHtml("Places:\n- a\n* **b**\n1. first\n2) second\nend", NONE));
        assertEquals("<p>Run <code>verify</code> now</p><pre>line 1\n  line 2</pre>",
            ChatFormat.toHtml("Run `verify` now\n```java\nline 1\n  line 2\n```", NONE));
        assertEquals("<pre>never closed</pre>", ChatFormat.toHtml("```\nnever closed", NONE));
        assertEquals("<p>a `b</p>", ChatFormat.toHtml("a `b", NONE));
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
}
