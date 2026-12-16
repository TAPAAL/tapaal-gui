package net.tapaal.gui.petrinet.widgets;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QueryPaneMarkTest {

    @Test
    void passagesAreMarkedInTheRawTextAndEscapedOnce() {
        String query = "EF (P0 <= 2 & P1 > 0)";
        // "u" and "b" would match the tags a first passage inserts; "lt", "amp" would split entities.
        assertEquals("EF (<b><u>P0 &lt;= 2</u></b> &amp; P1 &gt; 0)",
            QueryPane.markedQueryHtml(query, List.of("P0 <= 2", "u", "b", "lt", "amp", "gt")));
    }

    @Test
    void overlappingAndAdjacentPassagesAreMerged() {
        assertEquals("AG <b><u>(Pu &amp; Pv)</u></b>",
            QueryPane.markedQueryHtml("AG (Pu & Pv)", List.of("(Pu &", "& Pv)", "u")));
        assertEquals("<b><u>(u</u></b> b)",
            QueryPane.markedQueryHtml("(u b)", List.of("(u")));
    }

    @Test
    void passagesMatchOnlyWholeNames() {
        assertEquals("ub", QueryPane.markedQueryHtml("ub", List.of("u")), "part of a name");
        assertEquals(-1, QueryPane.passageAt("EF Sender.Sender_A >= 1", "Sender_A >= 1", 0), "after a component prefix");
        assertEquals(-1, QueryPane.passageAt("EF P10 > 0", "P1", 0));
        assertEquals(3, QueryPane.passageAt("EF Sender_A >= 1", "Sender_A >= 1", 0));
        assertEquals(3, QueryPane.passageAt("EF Sender.Sender_A >= 1", "Sender.Sender_A", 0));
        assertEquals(13, QueryPane.passageAt("EF P10 > 0 & P1 > 0", "P1", 0), "the whole-name occurrence after a partial one");
        assertEquals(0, QueryPane.passageAt("EF (P1 > 0)", "EF (", 0), "a passage of symbols at its ends");
    }

    @Test
    void longQueriesAreWrappedLikeTheTooltip() {
        String query = "A".repeat(100) + " & B";
        assertEquals("A".repeat(100) + "<br> &amp; <b><u>B</u></b>", QueryPane.markedQueryHtml(query, List.of("B")));
    }
}
