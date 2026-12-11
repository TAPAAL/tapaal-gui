package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.function.Supplier;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static org.junit.jupiter.api.Assertions.*;

/** replaceText on real tabs of the example nets, headless. */
class ReplaceTextTest {

    private static String json(String target, String old, String replacement) {
        return "{\"target\": \"" + target + "\", \"old\": \"" + old + "\", \"new\": \"" + replacement + "\"}";
    }

    private static ToolResult ok(PetriNetTab tab, String target, String old, String replacement) throws Exception {
        ToolResult result = call(tab, "replaceText", json(target, old, replacement));
        assertFalse(result.isError(), result.text());
        return result;
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) count++;
        return count;
    }

    /** Asserts that {@code edit} changes {@code value} as one undo step that undo and redo take back and repeat. */
    private static void assertOneStep(PetriNetTab tab, Supplier<String> value, TestTabs.ThrowingRunnable edit) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = value.get();
        int steps = undo.undoableCount();
        edit.run();
        String after = value.get();
        assertNotEquals(before, after);
        assertEquals(steps + 1, undo.undoableCount());
        undo.undo();
        assertEquals(before, value.get());
        undo.redo();
        assertEquals(after, value.get());
    }

    @Test
    void replacesInAQueryAsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = tab.queries().iterator().next();
            String uid = Ids.of(tab.network(), q);
            String text = q.getQuery();
            assertEquals(1, occurrences(text, "Target"), text);
            StringBuilder answer = new StringBuilder();
            assertOneUndoableStep(tab, () -> answer.append(ok(tab, uid, "Target", "P6").text()));
            String expected = text.replace("Target", "P6");
            assertEquals(expected, EditQueriesTest.query(tab, "Target Reachable").getQuery());
            assertTrue(answer.toString().contains("Changed query " + uid + " \"Target Reachable\": " + text + " → " + expected + "."), answer.toString());
            // by name too
            ok(tab, "Target Reachable", "P6", "P5");
            assertEquals(text.replace("Target", "P5"), EditQueriesTest.query(tab, "Target Reachable").getQuery());
        });
    }

    @Test
    void oldMustOccurExactlyOnce() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = tab.queries().iterator().next();
            String uid = Ids.of(tab.network(), q);
            String text = q.getQuery();
            String error = assertRefused(tab, "replaceText", json(uid, "Nowhere", "P1"));
            assertEquals("Nothing was changed: `Nowhere` does not occur in query " + uid + "'s text: " + text, error);
            int count = occurrences(text, "e");
            assertTrue(count >= 2, text);
            error = assertRefused(tab, "replaceText", json(uid, "e", "x"));
            assertEquals("Nothing was changed: `e` occurs " + count + " times in query " + uid + "'s text (" + text
                + "); include more context so it matches once.", error);
        });
    }

    @Test
    void invalidResultChangesNothing() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String uid = Ids.of(tab.network(), tab.queries().iterator().next());
            String error = assertRefused(tab, "replaceText", json(uid, "Target", "Target >= (("));
            assertTrue(error.startsWith("Nothing was changed: the new text of query " + uid + ", `"), error);
            assertTrue(error.contains("does not parse"), error);
            error = assertRefused(tab, "replaceText", json(uid, "Target", "Nowhere"));
            assertTrue(error.contains("is refused: uses places"), error);
            error = assertRefused(tab, "replaceText", json("p1", "a", "b"));
            assertTrue(error.contains("replaceText works on queries, transition guards, arc expressions and constants"), error);
        });
    }

    @Test
    void replacesInAGuard() throws Exception {
        PetriNetTab tab = TestTabs.load("token-ring.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.allTemplates().iterator().next().model();
            TimedTransition t = net.getTransitionByName("otherprocess");
            String guard = t.getGuard().toString();
            assertEquals(1, occurrences(guard, " and "), guard);
            String uid = Ids.of(tab.network(), t);
            StringBuilder answer = new StringBuilder();
            assertOneStep(tab, () -> t.getGuard().toString(), () -> answer.append(ok(tab, "otherprocess", " and ", " or ").text()));
            String changed = t.getGuard().toString();
            assertTrue(changed.contains("i != process0 or x != y"), changed);
            assertTrue(answer.toString().contains("Changed the guard of transition " + uid + " otherprocess: " + guard + " → "), answer.toString());

            String error = assertRefused(tab, "replaceText", json(uid, " or ", " or nosuchvariable "));
            assertTrue(error.contains("the new guard of transition " + uid + " otherprocess"), error);
            assertEquals(changed, t.getGuard().toString());
        });
    }

    @Test
    void replacesInAnArcExpression() throws Exception {
        PetriNetTab tab = TestTabs.load("token-ring.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.allTemplates().iterator().next().model();
            TimedInputArc arc = null;
            for (TimedInputArc a : net.inputArcs()) {
                if (a.destination().name().equals("otherprocess")) arc = a;
            }
            assertNotNull(arc);
            TimedInputArc theArc = arc;
            String expression = arc.getArcExpression().toString();
            assertEquals(1, occurrences(expression, "1'(i, x)"), expression);
            String uid = Ids.of(tab.network(), arc);
            StringBuilder answer = new StringBuilder();
            assertOneStep(tab, () -> theArc.getArcExpression().toString(), () -> answer.append(ok(tab, uid, "1'(i, x)", "2'(i, x)").text()));
            assertEquals(expression.replace("1'(i, x)", "2'(i, x)"), arc.getArcExpression().toString());
            assertTrue(answer.toString().contains("Changed the expression of arc " + uid + " (state -> otherprocess): " + expression + " → "), answer.toString());

            String error = assertRefused(tab, "replaceText", json(uid, "2'(i, x)", "2'(i, nosuchcolor)"));
            assertTrue(error.contains("is invalid for color type"), error);
        });
    }

    @Test
    void replacesAConstantsValue() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-transport.tapn");
        TestTabs.runOnEdt(() -> {
            assertEquals(5, tab.network().getConstant("delay").value());
            StringBuilder answer = new StringBuilder();
            assertOneUndoableStep(tab, () -> answer.append(ok(tab, "delay", "5", "4").text()));
            assertEquals(4, tab.network().getConstant("delay").value());
            assertTrue(answer.toString().contains("Changed constant delay: 5 → 4."), answer.toString());

            String error = assertRefused(tab, "replaceText", json("delay", "4", "-4"));
            assertTrue(error.contains("values must be non-negative integers"), error);
            error = assertRefused(tab, "replaceText", json("delay", "4", "x"));
            assertTrue(error.contains("values must be non-negative integers"), error);
        });
    }
}
