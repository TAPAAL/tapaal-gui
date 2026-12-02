package net.tapaal.mcp.edit;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The layout warnings at the end of editing answers, on real tabs, headless. The grid is pinned off. */
class LayoutWarningsTest {

    @SuppressWarnings("unchecked")
    private static String edit(PetriNetTab tab, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        ToolResult result = tool.handler().call((Map<String, Object>) Json.parse(argumentsJson));
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    /** Runs {@code test} on the EDT with the grid off (label positions follow the global grid), then restores it. */
    private static void withoutGrid(TestTabs.ThrowingRunnable test) throws Exception {
        boolean grid = Grid.isEnabled();
        Grid.disableGrid();
        try {
            TestTabs.runOnEdt(test);
        } finally {
            if (grid) Grid.enableGrid();
        }
    }

    @Test
    void aLabelAboveTheCanvasIsReportedUntilItsElementMovesDown() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            String added = edit(tab, "{\"operations\": [{\"op\": \"addTransition\", \"name\": \"Flush\", \"x\": 2000, \"y\": 0},"
                + "{\"op\": \"update\", \"target\": \"Flush\", \"nameOffsetX\": 20, \"nameOffsetY\": -10}]}");
            String flush = Ids.of(tab.network(), tab.network().allTemplates().get(0).getTransitionByName("Flush"));
            assertTrue(added.contains("Layout warnings (1; the edit is done, but the drawing is hard to read, so fix them):\n"
                + "  Label of Flush (" + flush + ") is above the canvas edge and not visible: move Flush down or put its label "
                + "below it (nameOffsetY).\n"), added);

            String moved = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Flush\", \"y\": 200}]}");
            assertFalse(moved.contains("Layout warnings"), moved);
        });
    }

    @Test
    void aLabelOnAnArcIsReportedWithTheArc() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // An arc along y = 315 from x = 2015 to 2215; Process's label is put on it (its right end at x 2140, its top at 307).
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Source\", \"x\": 2000, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"Sink\", \"x\": 2200, \"y\": 300},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Source\", \"to\": \"Sink\"},"
                + "{\"op\": \"addPlace\", \"name\": \"Process\", \"x\": 2100, \"y\": 500},"
                + "{\"op\": \"update\", \"target\": \"Process\", \"nameOffsetX\": 40, \"nameOffsetY\": -181}]}");
            String process = Ids.of(tab.network(), tab.network().allTemplates().get(0).getPlaceByName("Process"));
            assertTrue(text.contains("  Label of Process (" + process + ") overlaps the arc Source -> Sink: move the label "
                + "(nameOffsetX/nameOffsetY) or the element.\n"), text);
            assertEquals(1, text.lines().filter(l -> l.startsWith("  Label of")).count(), "only Process's label: " + text);

            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Process\", \"nameOffsetX\": -5, \"nameOffsetY\": 35}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
        });
    }

    @Test
    void anEditElsewhereDoesNotReportTheRestOfTheNet() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Alone\", \"x\": 2000, \"y\": 600}]}");
            assertFalse(text.contains("Layout warnings"), text);
        });
    }

    @Test
    void theShippedIntroExample() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // The shipped drawing has labels on arcs: P4's label lies on the arc P4 -> T2 (it runs from P4's lower left
            // corner through the label), and with most fonts T0's and T1's labels touch the arcs to P1 and P3 too.
            List<String> warnings = LayoutWarnings.collect(tab, null);
            String p4 = Ids.of(tab.network(), tab.network().allTemplates().get(0).getPlaceByName("P4"));
            assertTrue(warnings.contains("Label of P4 (" + p4 + ") overlaps the arc P4 -> T2: move the label (nameOffsetX/nameOffsetY) "
                + "or the element."), warnings.toString());
            for (String w : warnings) assertTrue(w.contains(" overlaps the arc "), "no label off the canvas or on an element: " + w);
        });
    }

    @Test
    void theListIsCapped() {
        List<String> many = new java.util.ArrayList<>();
        for (int i = 1; i <= 13; i++) many.add("warning " + i);
        String text = LayoutWarnings.render(many);
        assertTrue(text.startsWith("Layout warnings (13;"), text);
        assertTrue(text.contains("  warning 10\n  and 3 more.\n"), text);
        assertFalse(text.contains("warning 11"), text);
        assertEquals("", LayoutWarnings.render(List.of()));
    }
}
