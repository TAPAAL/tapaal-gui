package net.tapaal.mcp.edit;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Agent edits compared on everything TAPAAL saves (the net, its drawing, notes, uids and queries): a failed edit leaves
 * nothing behind, and undo and redo of a kept edit go exactly back and forth. Headless.
 */
class EditRoundTripTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        return ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call((Map<String, Object>) Json.parse(argumentsJson));
    }

    /**
     * Everything TAPAAL saves of the tab, but the uid counter (which never goes back, so a failed edit may have used up
     * uids), and the element counts.
     */
    private static String saved(PetriNetTab tab) throws Exception {
        StringBuilder notes = new StringBuilder();
        for (net.tapaal.gui.petrinet.Template t : tab.allTemplates()) {
            for (AnnotationNote n : t.guiModel().getLabels()) {
                // the background is not in the saved file
                notes.append("note ").append(Ids.of(tab.network(), n)).append(n.isFilled() ? " filled" : " transparent").append('\n');
            }
        }
        String xml = NetDocument.fromTab(tab).toXml().replaceFirst("nextUid=\"\\d+\"", "");
        return TestTabs.snapshot(tab) + "\n" + notes + withoutArcEnds(xml);
    }

    private static final java.util.regex.Pattern ARC = java.util.regex.Pattern.compile("(?s)<arc .*?</arc>");

    /**
     * The XML without the first and last point of each arc: where an arc meets its place or transition is worked out
     * from the elements' positions (and the other arcs at a transition), so it may come out a pixel apart after undo;
     * TAPAAL works it out again when it loads the file.
     */
    private static String withoutArcEnds(String xml) {
        java.util.regex.Matcher m = ARC.matcher(xml);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            List<String> lines = new java.util.ArrayList<>(m.group().lines().toList());
            List<Integer> points = new java.util.ArrayList<>();
            for (int i = 0; i < lines.size(); i++) if (lines.get(i).contains("<arcpath ")) points.add(i);
            if (points.size() >= 2) {
                lines.set(points.get(points.size() - 1), "      (end)");
                lines.set(points.get(0), "      (start)");
            }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(String.join("\n", lines)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Fails with only the lines that differ, so a long snapshot stays readable. */
    private static void assertSameLines(String expected, String actual, String what) {
        if (expected.equals(actual)) return;
        java.util.List<String> gone = new java.util.ArrayList<>(expected.lines().toList());
        java.util.List<String> come = new java.util.ArrayList<>(actual.lines().toList());
        java.util.List<String> common = new java.util.ArrayList<>(gone);
        common.retainAll(come);
        gone.removeAll(common);
        come.removeAll(common);
        org.junit.jupiter.api.Assertions.fail(what + ": lines no longer there " + gone + ", new lines " + come);
    }

    /** Runs the edit (one undo step), then checks that undo gives back {@link #saved} as it was and redo as it became. */
    private static void roundTrip(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        TestTabs.runOnEdt(() -> {
            String before = saved(tab);
            int steps = tab.getUndoManager().undoableCount();
            ToolResult result = call(tab, tool, argumentsJson);
            assertFalse(result.isError(), result.text());
            String after = saved(tab);
            assertNotEquals(before, after, "the edit changed something: " + result.text());
            assertEquals(steps + 1, tab.getUndoManager().undoableCount(), "one undo step");
            tab.getUndoManager().undo();
            assertSameLines(before, saved(tab), "undo goes back exactly");
            tab.getUndoManager().redo();
            assertSameLines(after, saved(tab), "redo goes forward exactly");
        });
    }

    @Test
    void aFailedEditAfterMovesNotesAndAComponentLeavesNothingBehind() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String before = saved(tab);
            int steps = tab.getUndoManager().undoableCount();
            ToolResult result = call(tab, "editNet", "{\"operations\": ["
                + "{\"op\": \"update\", \"target\": \"P1\", \"x\": 900, \"y\": 900, \"nameOffsetX\": 30},"
                + "{\"op\": \"addNote\", \"text\": \"a new note\", \"x\": 300, \"y\": 300},"
                + "{\"op\": \"addComponent\", \"name\": \"Extra\"},"
                + "{\"op\": \"addPlace\", \"component\": \"Extra\", \"name\": \"Q\", \"x\": 60, \"y\": 60},"
                + "{\"op\": \"update\", \"target\": \"Nowhere\", \"tokens\": 1}]}");
            assertTrue(result.isError(), result.text());
            assertTrue(result.text().contains("Nothing was changed"), result.text());
            assertSameLines(before, saved(tab), "positions, notes, components and uids as they were");
            assertEquals(steps, tab.getUndoManager().undoableCount(), "no undo step");
        });
    }

    @Test
    void noteTextAndBackground() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String note = TestTabs.onEdt(() -> {
            AnnotationNote n = tab.allTemplates().iterator().next().guiModel().getLabels()[0];
            return Ids.of(tab.network(), n);
        });
        roundTrip(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + note + "\", \"text\": \"Changed text\"}]}");
        roundTrip(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + note + "\", \"background\": \"transparent\"}]}");
    }

    @Test
    void arcBendPoints() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String arc = TestTabs.onEdt(() -> {
            TimedArcPetriNet net = tab.network().allTemplates().get(0);
            TimedInputArc first = net.inputArcs().iterator().next();
            return Ids.of(tab.network(), first);
        });
        roundTrip(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arc + "\", "
            + "\"bends\": [{\"x\": 450, \"y\": 45}, {\"x\": 480, \"y\": 75, \"curved\": true}], \"curvedEnd\": true}]}");
    }

    @Test
    void aGuard() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        roundTrip(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Forward\", \"guard\": \"pck = ssh or pck = vpn\"}]}");
    }

    @Test
    void anSmcRate() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        roundTrip(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", "
            + "\"distribution\": {\"type\": \"uniform\", \"parameters\": {\"a\": 1, \"b\": 2}}, \"weight\": 2.5}]}");
    }

    @Test
    void queryOptions() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        roundTrip(tab, "setQueryOptions", "{\"query\": \"Target Reachable\", \"options\": {\"search\": \"dfs\", \"capacity\": 7}}");
    }
}
