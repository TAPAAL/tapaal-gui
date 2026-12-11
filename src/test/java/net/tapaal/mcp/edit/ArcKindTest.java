package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPath;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** editNet update with kind on an arc: input <-> inhibitor, input -> transport, transport -> input + output. Headless. */
class ArcKindTest {
    private boolean gridWas;

    /** The tests compare bend points; the grid is global state, so it is pinned off and restored. */
    @BeforeEach
    void pinGrid() {
        gridWas = Grid.isEnabled();
        Grid.disableGrid();
    }

    @AfterEach
    void restoreGrid() {
        if (gridWas) Grid.enableGrid();
        else Grid.disableGrid();
    }

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String operationsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        Map<String, Object> args = (Map<String, Object>) Json.parse("{\"operations\": " + operationsJson + "}");
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(tool.inputSchemaJson()), args));
        return tool.handler().call(args);
    }

    /** Runs the edit, checks it is one undo step that undo and redo take back and repeat (model and drawing), returns the answer. */
    private static String ok(PetriNetTab tab, String operationsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String model = TestTabs.snapshot(tab);
        String drawing = drawing(tab);
        int steps = undo.undoableCount();
        ToolResult result = call(tab, operationsJson);
        assertFalse(result.isError(), result.text());
        String modelAfter = TestTabs.snapshot(tab);
        String drawingAfter = drawing(tab);
        assertNotEquals(model + drawing, modelAfter + drawingAfter);
        assertEquals(steps + 1, undo.undoableCount());
        undo.undo();
        assertEquals(model, TestTabs.snapshot(tab));
        assertEquals(drawing, drawing(tab));
        undo.redo();
        assertEquals(modelAfter, TestTabs.snapshot(tab));
        assertEquals(drawingAfter, drawing(tab));
        return result.text();
    }

    private static String refused(PetriNetTab tab, String operationsJson) throws Exception {
        String model = TestTabs.snapshot(tab);
        int steps = tab.getUndoManager().undoableCount();
        ToolResult result = call(tab, operationsJson);
        assertTrue(result.isError(), result.text());
        assertEquals(model, TestTabs.snapshot(tab));
        assertEquals(steps, tab.getUndoManager().undoableCount());
        return result.text();
    }

    /** Each drawn arc's ends, bend points and label offset, sorted. */
    private static String drawing(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        for (var t : tab.allTemplates()) {
            for (Arc a : t.guiModel().getArcs()) {
                StringBuilder line = new StringBuilder(a.getSource().getName() + "->" + a.getTarget().getName() + " " + a.getClass().getSimpleName()
                    + " label " + a.getNameOffsetX() + "," + a.getNameOffsetY());
                ArcPath path = a.getArcPath();
                for (int i = 1; i < path.getEndIndex(); i++) {
                    line.append(' ').append(path.getArcPathPoint(i).getOriginalX()).append(',').append(path.getArcPathPoint(i).getOriginalY());
                }
                lines.add(line.toString());
            }
        }
        Collections.sort(lines);
        return String.join("\n", lines);
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    private static TimedInputArc input(TimedArcPetriNet net, String from, String to) {
        for (TimedInputArc a : net.inputArcs()) {
            if (a.source().name().equals(from) && a.destination().name().equals(to)) return a;
        }
        for (TimedInhibitorArc a : net.inhibitorArcs()) {
            if (a.source().name().equals(from) && a.destination().name().equals(to)) return a;
        }
        return null;
    }

    private static TimedOutputArc output(TimedArcPetriNet net, String from, String to) {
        for (TimedOutputArc a : net.outputArcs()) {
            if (a.source().name().equals(from) && a.destination().name().equals(to)) return a;
        }
        return null;
    }

    @Test
    void inputAndInhibitorTurnIntoEachOtherKeepingIdWeightBendsAndLabel() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            TimedInputArc arc = input(net, "P5", "T4");
            String a = uid(tab, arc);
            ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 400, \"y\": 400, \"curved\": true}], \"nameOffsetX\": 12}]");
            String drawn = drawing(tab).replaceAll("Timed(Input|Inhibitor)ArcComponent", "KIND");

            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"inhibitor\"}]");
            TimedInputArc inhibitor = input(net, "P5", "T4");
            assertInstanceOf(TimedInhibitorArc.class, inhibitor);
            assertEquals(a, uid(tab, inhibitor), "the arc keeps its id");
            assertEquals(2, inhibitor.getWeight().value());
            assertEquals(drawn, drawing(tab).replaceAll("Timed(Input|Inhibitor)ArcComponent", "KIND"), "bends and label are kept");
            assertTrue(answer.contains("Updated input arc " + a + " (P5 -> T4): kind input -> inhibitor."), answer);

            answer = ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"input\", \"interval\": \"[1,3]\"}]");
            TimedInputArc back = input(net, "P5", "T4");
            assertFalse(back instanceof TimedInhibitorArc);
            assertEquals(a, uid(tab, back));
            assertEquals("[1,3]", back.interval().toString());
            assertTrue(answer.contains("Updated inhibitor arc " + a + " (P5 -> T4): kind inhibitor -> input, interval [0,inf) -> [1,3]."), answer);

            // an interval the inhibitor arc cannot have is gone, and the answer says so
            String timed = uid(tab, input(net, "P2", "T1"));
            answer = ok(tab, "[{\"op\": \"update\", \"target\": \"" + timed + "\", \"kind\": \"inhibitor\"}]");
            assertTrue(answer.contains("kind input -> inhibitor (an inhibitor arc has no interval, so [2,6] is gone)"), answer);
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"inhibitor\", \"interval\": \"[1,2]\"}]")
                .contains("an inhibitor arc has no field `interval`"));
        });
    }

    @Test
    void aTransportArcSplitsIntoInputAndOutputAndAnInputArcWithAnOutputArcBecomesOne() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            TransportArc transport = net.transportArcs().iterator().next();
            String a = uid(tab, transport);
            String drawn = drawing(tab);

            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"input\"}]");
            assertFalse(net.transportArcs().iterator().hasNext());
            TimedInputArc in = input(net, "P1", "T3");
            TimedOutputArc out = output(net, "T3", "P6");
            assertEquals(a, uid(tab, in), "the input arc keeps the transport arc's id");
            assertEquals("[4,7]", in.interval().toString());
            assertTrue(answer.contains("Updated transport arc " + a + " (P1 -> T3 -> P6): kind transport -> input, split into input arc " + a
                + " (P1 -> T3) and output arc " + uid(tab, out) + " (T3 -> P6)."), answer);
            assertEquals(drawn.replaceAll("Timed\\w+ArcComponent", "X"), drawing(tab).replaceAll("Timed\\w+ArcComponent", "X"),
                "both halves keep their bends");

            String outUid = uid(tab, out);
            answer = ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"transport\", \"to\": \"P6\"}]");
            TransportArc again = net.transportArcs().iterator().next();
            assertEquals(a, uid(tab, again));
            assertEquals("[4,7]", again.interval().toString());
            assertNull(output(net, "T3", "P6"));
            assertTrue(answer.contains("kind input -> transport, to P6, taking in output arc " + outUid + " (T3 -> P6) as its second half."), answer);
            assertEquals(drawn, drawing(tab));
        });
    }

    @Test
    void anInputArcBecomesATransportArcToAPlaceWithoutAnOutputArc() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            String a = uid(tab, input(net, "P2", "T1"));
            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"transport\", \"to\": \"Start\"}]");
            TransportArc t = net.transportArcs().iterator().next().destination().name().equals("Start")
                ? net.transportArcs().iterator().next() : null;
            for (TransportArc x : net.transportArcs()) if (x.destination().name().equals("Start")) t = x;
            assertNotNull(t);
            assertEquals(a, uid(tab, t));
            assertEquals("[2,6]", t.interval().toString());
            assertTrue(answer.contains("kind input -> transport, to Start."), answer);
        });
    }

    @Test
    void impossibleKindsAreRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            String out = uid(tab, output(net, "T0", "P1"));
            String in = uid(tab, input(net, "P5", "T4"));
            String transport = uid(tab, net.transportArcs().iterator().next());
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + out + "\", \"kind\": \"input\"}]")
                .contains("cannot become an input arc: an output arc goes from a transition to a place"));
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + in + "\", \"kind\": \"output\"}]")
                .contains("cannot become an output arc"));
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + in + "\", \"kind\": \"transport\"}]")
                .contains("give `to`, the place it puts them in"));
            // P5 -> T4 has weight 2, T4 -> Target weight 1
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + in + "\", \"kind\": \"transport\", \"to\": \"Target\"}]")
                .contains("give them the same weight first"));
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + in + "\", \"to\": \"Target\"}]").contains("has no field `to`"));
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + transport + "\", \"kind\": \"inhibitor\"}]")
                .contains("kind input first splits it"));
            ok(tab, "[{\"op\": \"update\", \"target\": \"" + in + "\", \"kind\": \"inhibitor\"}]");
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + in + "\", \"kind\": \"transport\", \"to\": \"Target\"}]")
                .contains("make it an input arc first"));
        });
    }

    @Test
    void asNamesAndAddedFollowAnArcWhoseKindChanged() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "[{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Target\", \"to\": \"T0\", \"interval\": \"[2,5]\", "
                + "\"weight\": 3, \"as\": \"back\"}, "
                + "{\"op\": \"update\", \"target\": \"back\", \"kind\": \"inhibitor\"}, "
                + "{\"op\": \"update\", \"target\": \"back\", \"weight\": 2}]");
            TimedInputArc arc = input(template(tab, "IntroExample").model(), "Target", "T0");
            assertInstanceOf(TimedInhibitorArc.class, arc);
            assertEquals(2, arc.getWeight().value());
            String a = uid(tab, arc);
            // the add's line describes the arc as it is now: an inhibitor arc, without the interval, with its last weight
            assertTrue(answer.contains("\nAdded inhibitor arc " + a + " (Target -> T0) weight 2.\n"), answer);
            assertFalse(answer.contains("Added inhibitor arc " + a + " (Target -> T0) [2,5]"), answer);
            assertTrue(answer.contains("kind input -> inhibitor (an inhibitor arc has no interval, so [2,5] is gone)"), answer);
            assertTrue(answer.contains("\nAdded: back \u2192 " + a + "\n"), answer);
        });
    }

    @Test
    void anAddedArcsLineKeepsItsColorIntervalsAfterAKindChange() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "[{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"voted_no\", \"to\": \"no\", \"as\": \"late\", "
                + "\"colorIntervals\": [{\"color\": \"Voters4\", \"interval\": \"[1,4)\"}]}, "
                + "{\"op\": \"update\", \"target\": \"late\", \"kind\": \"transport\", \"to\": \"voted_yes\"}]");
            TransportArc t = null;
            for (TransportArc x : tab.allTemplates().iterator().next().model().transportArcs()) t = x;
            assertNotNull(t);
            assertTrue(answer.matches("(?s).*\nAdded transport arc " + uid(tab, t) + " \\(voted_no -> no -> voted_yes\\) color intervals [^\n]*for Voters4\\.\n.*"),
                answer);
        });
    }

    @Test
    void anUrgentTransitionsTransportArcCannotEndAtAPlaceWithAnInvariant() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            // T4 is urgent, P2 has the invariant <= 5
            String a = uid(tab, input(template(tab, "IntroExample").model(), "P6", "T4"));
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"transport\", \"to\": \"P2\"}]")
                .contains("transport arcs going through urgent transitions cannot have an invariant at the destination"));
            // and so is a new one
            assertTrue(refused(tab, "[{\"op\": \"addArc\", \"kind\": \"transport\", \"from\": \"Start\", \"via\": \"T4\", \"to\": \"P2\"}]")
                .contains("transport arcs going through urgent transitions cannot have an invariant at the destination"));
        });
    }

    @Test
    void untimedNetsHaveNoTransportArcs() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.allTemplates().iterator().next().model();
            TimedInputArc arc = net.inputArcs().iterator().next();
            String place = net.places().get(0).name();
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"" + uid(tab, arc) + "\", \"kind\": \"transport\", \"to\": \"" + place + "\"}]")
                .contains("the net is untimed, so it has no transport arcs"));
            assertTrue(refused(tab, "[{\"op\": \"addArc\", \"kind\": \"transport\", \"from\": \"" + arc.source().name() + "\", \"via\": \""
                + arc.destination().name() + "\", \"to\": \"" + place + "\"}]").contains("the net is untimed, so it has no transport arcs"));
        });
    }

    @Test
    void coloredArcsKeepTheirExpressions() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.allTemplates().iterator().next().model();
            TimedInputArc arc = input(net, "voting", "no");
            String a = uid(tab, arc);
            String inExpression = arc.getArcExpression().toString();
            String outExpression = output(net, "no", "voted_no").getExpression().toString();
            String drawn = drawing(tab);

            ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"transport\", \"to\": \"voted_no\"}]");
            TransportArc t = net.transportArcs().iterator().next();
            assertEquals(a, uid(tab, t));
            assertNotSame(arc.getArcExpression(), t.getInputExpression(), "the new arc has its own expression");
            assertNotSame(t.getInputExpression(), t.getOutputExpression());
            assertEquals(inExpression, t.getInputExpression().toString());
            assertEquals(outExpression, t.getOutputExpression().toString());
            assertEquals("[1,2]", t.interval().toString());

            ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"input\"}]");
            assertEquals(inExpression, input(net, "voting", "no").getArcExpression().toString());
            assertEquals(outExpression, output(net, "no", "voted_no").getExpression().toString());
            assertEquals(drawn.replaceAll("Timed\\w+ArcComponent", "X"), drawing(tab).replaceAll("Timed\\w+ArcComponent", "X"));

            // an inhibitor arc of a colored net names one color, not a variable, as TAPAAL's arc editor and the engines have it
            assertEquals("1'v", inExpression);
            ToolResult refused = call(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"inhibitor\"}]");
            assertTrue(refused.isError() && refused.text().contains("the arc's expression 1'v uses a variable, which an inhibitor arc cannot have"),
                refused.text());
            ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"kind\": \"inhibitor\", \"expression\": \"1'Voters1\"}]");
            assertEquals("1'Voters1", String.valueOf(input(net, "voting", "no").getArcExpression()));
        });
    }
}
