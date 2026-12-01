package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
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
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** editNet's layout fields (bends, angle, showName, nameOffsetX/Y) and how getComponent shows them. Headless. */
class LayoutFieldsTest {
    private boolean gridWas;

    /**
     * The tests compare exact positions; the grid is a global setting (and MovePetriNetObjectCommand turns it on), so it is
     * pinned off, or on where a test says so, and restored.
     */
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
    private static ToolResult call(PetriNetTab tab, String toolName, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get(toolName);
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertEquals(List.of(), JsonSchema.validateArguments(schema, args));
        return tool.handler().call(args);
    }

    private static String ok(PetriNetTab tab, String operationsJson) throws Exception {
        ToolResult result = call(tab, "editNet", "{\"operations\": " + operationsJson + "}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String component(PetriNetTab tab, String name) throws Exception {
        return call(tab, "getComponent", "{\"component\": \"" + name + "\"}").text();
    }

    /**
     * Every drawn element's layout: positions, name label offsets and visibility, angles, and the arcs' points between their
     * ends (the end points are worked out again from the elements whenever the arc is redrawn, at times one pixel off). Sorted.
     */
    private static String layout(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            for (PetriNetObject o : t.guiModel().getPetriNetObjects()) {
                String c = t.model().name() + " ";
                if (o instanceof PlaceTransitionObject p) {
                    lines.add(c + p.getName() + " at " + p.getOriginalX() + "," + p.getOriginalY() + " label " + p.getNameOffsetX() + ","
                        + p.getNameOffsetY() + (p.getAttributesVisible() ? "" : " hidden") + (p instanceof Transition tr ? " angle " + tr.getAngle() : ""));
                } else if (o instanceof Arc a) {
                    StringBuilder line = new StringBuilder(c + "arc " + a.getName() + " label " + a.getNameOffsetX() + "," + a.getNameOffsetY() + " path");
                    ArcPath path = a.getArcPath();
                    for (int i = 1; i < path.getEndIndex(); i++) {
                        line.append(' ').append(path.getArcPathPoint(i).getOriginalX()).append(',').append(path.getArcPathPoint(i).getOriginalY())
                            .append(path.getPointType(i) ? "c" : "");
                    }
                    if (path.getPointType(path.getEndIndex())) line.append(" curved end");
                    lines.add(line.toString());
                }
            }
        }
        Collections.sort(lines);
        return String.join("\n", lines);
    }

    /** Runs the edit, checks it is one undo step that changed the layout, and that undo and redo restore and repeat it exactly. */
    private static String assertOneLayoutStep(PetriNetTab tab, String operationsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = layout(tab);
        String model = TestTabs.snapshot(tab);
        int steps = undo.undoableCount();
        boolean grid = Grid.isEnabled();
        String answer = ok(tab, operationsJson);
        String after = layout(tab);
        assertNotEquals(before, after, "the edit changed nothing");
        assertEquals(model, TestTabs.snapshot(tab), "a layout edit changed the model");
        assertEquals(steps + 1, undo.undoableCount());
        undo.undo();
        assertEquals(before, layout(tab), "undo did not restore the layout");
        undo.redo();
        assertEquals(after, layout(tab), "redo did not repeat the edit");
        assertEquals(grid, Grid.isEnabled(), "the edit changed the user's grid setting");
        return answer;
    }

    private static String assertRefused(PetriNetTab tab, String operationsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = layout(tab);
        int steps = undo.undoableCount();
        ToolResult result = call(tab, "editNet", "{\"operations\": " + operationsJson + "}");
        assertTrue(result.isError(), result.text());
        assertTrue(result.text().contains("Nothing was changed: "), result.text());
        assertEquals(before, layout(tab));
        assertEquals(steps, undo.undoableCount());
        return result.text();
    }

    /** The text the canvas draws in an element's name label (a place's label also shows its invariant). */
    private static String shownText(PlaceTransitionObject o) throws Exception {
        var label = o.getNameLabel();
        return label.getDocument().getText(0, label.getDocument().getLength());
    }

    /** Calls editNet without checking the arguments against the schema, as a client that does not validate them might. */
    @SuppressWarnings("unchecked")
    private static ToolResult unchecked(PetriNetTab tab, String operationsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        return tool.handler().call((Map<String, Object>) Json.parse("{\"operations\": " + operationsJson + "}"));
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    private static TimedInputArc inputArc(TimedArcPetriNet c, String from) {
        for (TimedInputArc a : c.inputArcs()) {
            if (a.source().name().equals(from)) return a;
        }
        throw new AssertionError("no input arc from " + from);
    }

    private static Arc drawn(PetriNetTab tab, String component, String arcName) {
        for (Arc a : template(tab, component).guiModel().getArcs()) {
            if (a.getName().equals(arcName)) return a;
        }
        throw new AssertionError("no arc " + arcName);
    }

    // ---------------------------------------------------------------- bends

    @Test
    void bendsAreSetAddedRemovedAndStraightenedAsOneUndoStepEach() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet c = template(tab, "IntroExample").model();
            String a = uid(tab, inputArc(c, "Start"));
            Arc arc = drawn(tab, "IntroExample", "Start to T0");
            assertFalse(component(tab, "IntroExample").contains("bends"));

            // set: two points, the second curved, at coordinates off the grid
            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 203, \"y\": 77}, "
                + "{\"x\": 181, \"y\": 101, \"curved\": true}]}]");
            assertTrue(answer.contains("Updated input arc " + a + " (Start -> T0): bends straight -> (203, 77), curved (181, 101).\n"), answer);
            ArcPath path = arc.getArcPath();
            assertEquals(4, path.getNumPoints());
            assertEquals(203, path.getArcPathPoint(1).getOriginalX());
            assertEquals(77, path.getArcPathPoint(1).getOriginalY());
            assertFalse(path.getPointType(1));
            assertTrue(path.getPointType(2));
            // the points are in the drawing, so the user can drag them, and the path goes through them
            assertTrue(arc.getGuiModel().getPNObjects().contains(path.getArcPathPoint(1)));
            assertTrue(path.getBounds().contains(203, 77) || path.getBounds().getMaxX() >= 203);
            assertTrue(component(tab, "IntroExample").contains("Start -> T0  [2,4]  bends (203, 77), curved (181, 101)\n"), component(tab, "IntroExample"));

            // add one at the end, remove the first: the whole list each time
            answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 181, \"y\": 101, \"curved\": true}, "
                + "{\"x\": 160, \"y\": 110}]}]");
            assertTrue(answer.contains("bends (203, 77), curved (181, 101) -> curved (181, 101), (160, 110)."), answer);
            assertEquals(4, path.getNumPoints());

            // the same list again changes nothing
            String same = ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 181, \"y\": 101, \"curved\": true}, {\"x\": 160, \"y\": 110}]}]");
            assertTrue(same.contains("Nothing needed changing."), same);

            // straight again
            answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": []}]");
            assertTrue(answer.contains("bends curved (181, 101), (160, 110) -> straight."), answer);
            assertEquals(2, path.getNumPoints());
            assertFalse(component(tab, "IntroExample").contains("bends"));
        });
    }

    @Test
    void bendsOfAnArcFromTheFileAreShownAndUndoBringsBackTheSamePoints() throws Exception {
        PetriNetTab tab = TestTabs.load("train-level-crossing.tapn");
        TestTabs.runOnEdt(() -> {
            Arc arc = drawn(tab, "TrafficLight", "Red to RedTimerReset");
            int points = arc.getArcPath().getNumPoints();
            assertTrue(points > 2);
            var inner = new ArrayList<>(arc.getArcPath().getArcPathPoints().subList(1, points - 1));
            String text = component(tab, "TrafficLight");
            String a = null;
            for (TimedInputArc candidate : template(tab, "TrafficLight").model().inputArcs()) {
                if (candidate.source().name().equals("Red") && candidate.destination().name().equals("RedTimerReset")) a = uid(tab, candidate);
            }
            assertTrue(text.matches("(?s).*\n  " + a + " +input +Red -> RedTimerReset  bends curved \\(521, 146\\)\n.*"), text);

            assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": []}]");
            tab.getUndoManager().undo();
            assertEquals(inner, arc.getArcPath().getArcPathPoints().subList(1, points - 1), "undo puts the user's point objects back");
        });
    }

    // ---------------------------------------------------------------- transport arcs and shared transitions

    @Test
    void transportArcsAreTwoArcsChosenByHalf() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TransportArc transport = template(tab, "IntroExample").model().transportArcs().iterator().next();
            String a = uid(tab, transport);
            assertTrue(assertRefused(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": []}]")
                .contains("Operation 1 (update): a transport arc is drawn as two arcs; give `half`: \"in\" (place to transition) or \"out\""));
            assertTrue(assertRefused(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"half\": \"in\", \"interval\": \"[4,8]\"}]")
                .contains("`half` goes with bends, curvedEnd, nameOffsetX or nameOffsetY."));
            String input = uid(tab, inputArc(template(tab, "IntroExample").model(), "Start"));
            assertTrue(assertRefused(tab, "[{\"op\": \"update\", \"target\": \"" + input + "\", \"half\": \"in\", \"bends\": []}]")
                .contains("input arc has no field `half` to update"));

            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"half\": \"out\", \"bends\": [{\"x\": 90, \"y\": 360}], "
                + "\"nameOffsetX\": 20}, {\"op\": \"update\", \"target\": \"" + a + "\", \"half\": \"in\", \"nameOffsetY\": -10}]");
            assertTrue(answer.contains("Updated transport arc " + a + " (P1 -> T3 -> P6): out bends straight -> (90, 360), out label offset (0, 0) -> (20, 0).\n"), answer);
            assertTrue(answer.contains("in label offset (0, 0) -> (0, -10)."), answer);
            TimedTransportArcComponent in = (TimedTransportArcComponent) drawn(tab, "IntroExample", "P1 to T3");
            TimedTransportArcComponent out = (TimedTransportArcComponent) drawn(tab, "IntroExample", "T3 to P6");
            assertTrue(in.getSource() instanceof Place);
            assertEquals(2, in.getArcPath().getNumPoints());
            assertEquals(3, out.getArcPath().getNumPoints());
            assertEquals(20, out.getNameOffsetX());
            assertEquals(-10, in.getNameOffsetY());
            assertTrue(component(tab, "IntroExample").contains("P1 -> T3 -> P6  [4,7]  bends out (90, 360)\n"), component(tab, "IntroExample"));
            String layout = call(tab, "getComponent", "{\"component\": \"IntroExample\", \"format\": \"layout\"}").text();
            assertTrue(layout.contains("  " + a + " P1 -> T3 -> P6  bends out (90, 360)  label in (0, -10)  label out (20, 0)\n"), layout);
        });
    }

    @Test
    void aSharedTransitionIsRotatedAndLabelledPerComponent() throws Exception {
        PetriNetTab tab = TestTabs.load("train-level-crossing.tapn");
        TestTabs.runOnEdt(() -> {
            String shared = uid(tab, tab.network().getSharedTransitionByName("SensorActivation"));
            String refused = assertRefused(tab, "[{\"op\": \"update\", \"target\": \"" + shared + "\", \"angle\": 90}]");
            assertTrue(refused.contains("has no field `angle` to update") && refused.contains("it is drawn in each component; name the transition in one "
                + "component, like Component.Name"), refused);

            Transition inTrain = template(tab, "Train").guiModel().getTransitionByName("SensorActivation");
            Transition inLight = template(tab, "TrafficLight").guiModel().getTransitionByName("SensorActivation");
            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"Train.SensorActivation\", \"angle\": 90, \"showName\": false}]");
            assertTrue(answer.contains(": angle 0 -> 90, name hidden."), answer);
            assertEquals(90, inTrain.getAngle());
            assertFalse(inTrain.getAttributesVisible());
            assertEquals(0, inLight.getAngle());
            assertTrue(inLight.getAttributesVisible());
            String train = component(tab, "Train");
            assertTrue(train.matches("(?s).*  t\\d+ +SensorActivation +shared s\\d+  angle 90  name hidden\n.*"), train);
            assertFalse(component(tab, "TrafficLight").matches("(?s).*SensorActivation[^\n]*angle.*"));
        });
    }

    @Test
    void aSharedPlaceIsLabelledPerComponent() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            var shared = tab.network().sharedPlaces().iterator().next();
            String refused = assertRefused(tab, "[{\"op\": \"update\", \"target\": \"" + uid(tab, shared) + "\", \"showName\": false}]");
            assertTrue(refused.contains("name the place in one component"), refused);
            TimedArcPetriNet user = null;
            for (TimedArcPetriNet c : tab.network().activeTemplates()) {
                if (c.places().contains(shared)) user = c;
            }
            assertNotNull(user);
            assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + user.name() + "." + shared.name() + "\", \"showName\": false, "
                + "\"nameOffsetX\": 7, \"nameOffsetY\": -12}]");
            PlaceTransitionObject drawn = template(tab, user.name()).guiModel().getPlaceByName(shared.name());
            assertFalse(drawn.getAttributesVisible());
            assertFalse(shownText(drawn).contains(shared.name()), "the canvas hides the name at once");
            assertEquals(7, drawn.getNameOffsetX());
            assertEquals(-12, drawn.getNameOffsetY());
        });
    }

    // ---------------------------------------------------------------- angle and names

    @Test
    void angleTurnsTheTransitionAndItsArcEnds() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Transition t4 = template(tab, "IntroExample").guiModel().getTransitionByName("T4");
            Arc into = drawn(tab, "IntroExample", "P6 to T4");
            var end = into.getArcPath().getArcPathPoint(1).getRealPoint();
            assertFalse(component(tab, "IntroExample").matches("(?s).*T4[^\n]*angle.*"));
            assertTrue(component(tab, "IntroExample").matches("(?s).*T0 +angle 180\n.*"), component(tab, "IntroExample"));

            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"T4\", \"angle\": 90}]");
            assertTrue(answer.contains("transition " + uid(tab, template(tab, "IntroExample").model().getTransitionByName("T4")) + " T4: angle 0 -> 90."), answer);
            assertEquals(90, t4.getAngle());
            assertNotEquals(end, into.getArcPath().getArcPathPoint(1).getRealPoint(), "the arc ends move with the rotation");
            assertTrue(component(tab, "IntroExample").matches("(?s).*T4 +urgent  angle 90\n.*"), component(tab, "IntroExample"));

            // -45 is 315; 360 is 0; T0 at 180 goes back to 0
            assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"T4\", \"angle\": -45}, {\"op\": \"update\", \"target\": \"T0\", \"angle\": 360}]");
            assertEquals(315, t4.getAngle());
            assertEquals(0, template(tab, "IntroExample").guiModel().getTransitionByName("T0").getAngle());

            assertTrue(assertRefused(tab, "[{\"op\": \"update\", \"target\": \"T4\", \"angle\": 30}]")
                .contains("`angle` must be a multiple of 45 degrees"));
            assertTrue(assertRefused(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"angle\": 90}]")
                .contains("a place has no field `angle` to update"));
        });
    }

    @Test
    void namesAreHiddenShownAndTheirLabelsMoved() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            PlaceTransitionObject p1 = template(tab, "IntroExample").guiModel().getPlaceByName("P1");
            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"showName\": false, \"nameOffsetX\": 40}, "
                + "{\"op\": \"update\", \"target\": \"T0\", \"showName\": false}]");
            assertTrue(answer.contains(" P1: name hidden, name label offset (-5, 35) -> (40, 35).\n"), answer);
            assertTrue(answer.contains(" T0: name hidden.\n"), answer);
            assertFalse(p1.getAttributesVisible());
            assertFalse(shownText(p1).contains("P1"), "the canvas hides the name at once");
            String text = component(tab, "IntroExample");
            assertTrue(text.matches("(?s).*  p\\d+ +P1 +name hidden\n.*"), text);
            assertTrue(text.matches("(?s).*  t\\d+ +T0 +angle 180  name hidden\n.*"), text);

            answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"showName\": true}]");
            assertTrue(answer.contains(" P1: name shown.\n"), answer);
            assertTrue(shownText(p1).contains("P1"));

            // an arc's label: the interval label of Start -> T0
            String a = uid(tab, inputArc(template(tab, "IntroExample").model(), "Start"));
            answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"nameOffsetX\": 25, \"nameOffsetY\": -5}]");
            assertTrue(answer.contains("label offset (0, 0) -> (25, -5)."), answer);

            assertTrue(assertRefused(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"showName\": false}, {\"op\": \"update\", \"target\": \"T4\", \"angle\": 10}]")
                .contains("Operation 2 (update)"), "all or none");
        });
    }

    // ---------------------------------------------------------------- saving

    @Test
    void layoutIsSavedAsTapaalWritesItAndLoadsBack() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String a = uid(tab, inputArc(template(tab, "IntroExample").model(), "Start"));
            ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 203, \"y\": 77}, {\"x\": 181, \"y\": 101, \"curved\": true}], "
                + "\"nameOffsetX\": 25}, {\"op\": \"update\", \"target\": \"T4\", \"angle\": 135, \"showName\": false, \"nameOffsetY\": 50}]");
            String xml = NetDocument.fromTab(tab).toXml();
            assertTrue(xml.contains("<arcpath arcPointType=\"false\" id=\"1\" xCoord=\"203\" yCoord=\"77\"/>"), xml);
            assertTrue(xml.contains("<arcpath arcPointType=\"true\" id=\"2\" xCoord=\"181\" yCoord=\"101\"/>"), xml);
            assertTrue(xml.matches("(?s).*<arc [^>]*id=\"Start to T0\"[^>]*nameOffsetX=\"25\".*"), xml);
            assertTrue(xml.matches("(?s).*<transition angle=\"135\" displayName=\"false\"[^>]*name=\"T4\" nameOffsetX=\"-5\" nameOffsetY=\"50\".*"), xml);

            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            Template t = loaded.templates().iterator().next();
            Transition t4 = t.guiModel().getTransitionByName("T4");
            assertEquals(135, t4.getAngle());
            assertFalse(t4.getAttributesVisible());
            assertEquals(50, t4.getNameOffsetY());
            Arc arc = null;
            for (Arc candidate : t.guiModel().getArcs()) {
                if (candidate.getName().equals("Start to T0")) arc = candidate;
            }
            assertNotNull(arc);
            assertEquals(25, arc.getNameOffsetX());
            assertEquals("(203, 77), curved (181, 101)", net.tapaal.mcp.model.NetSummary.bends(arc));
        });
    }

    @Test
    void withTheGridOnBendsGoOnItAsTheUsersDoAndStayThereWhenLoadedAgain() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Grid.enableGrid();
            int x1 = Grid.align(203, 100), y1 = Grid.align(77, 100), x2 = Grid.align(181, 100), y2 = Grid.align(101, 100);
            assertNotEquals(203, x1, "the default grid spacing puts 203 elsewhere");
            String a = uid(tab, inputArc(template(tab, "IntroExample").model(), "Start"));
            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 203, \"y\": 77}, "
                + "{\"x\": 181, \"y\": 101, \"curved\": true}]}]");
            String placed = "(" + x1 + ", " + y1 + "), curved (" + x2 + ", " + y2 + ")";
            assertTrue(answer.contains("bends straight -> " + placed + ".\n"), "the answer shows where the points went: " + answer);
            // the same points again: they are where the grid puts them, so nothing changes
            assertTrue(ok(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 203, \"y\": 77}, "
                + "{\"x\": 181, \"y\": 101, \"curved\": true}]}]").contains("Nothing needed changing."));

            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(NetDocument.fromTab(tab).toXml().getBytes(StandardCharsets.UTF_8)));
            Arc arc = null;
            for (Arc candidate : loaded.templates().iterator().next().guiModel().getArcs()) {
                if (candidate.getName().equals("Start to T0")) arc = candidate;
            }
            assertNotNull(arc);
            assertEquals(placed, net.tapaal.mcp.model.NetSummary.bends(arc), "loading with the grid on leaves them where they are");
        });
    }

    @Test
    void theLastSegmentIsCurvedByCurvedEndAndStraightenedByBends() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String a = uid(tab, inputArc(template(tab, "IntroExample").model(), "Start"));
            ArcPath path = drawn(tab, "IntroExample", "Start to T0").getArcPath();
            String answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"curvedEnd\": true}]");
            assertTrue(answer.contains("bends straight -> curved end."), answer);
            assertTrue(path.getPointType(path.getEndIndex()));
            assertTrue(component(tab, "IntroExample").contains("Start -> T0  [2,4]  bends curved end\n"), component(tab, "IntroExample"));
            assertTrue(NetDocument.fromTab(tab).toXml().contains("<arcpath arcPointType=\"true\" id=\"1\" xCoord="));

            answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": [{\"x\": 210, \"y\": 75}], \"curvedEnd\": true}]");
            assertTrue(answer.contains("bends curved end -> (210, 75), curved end."), answer);
            // bends without curvedEnd straighten the end too
            answer = assertOneLayoutStep(tab, "[{\"op\": \"update\", \"target\": \"" + a + "\", \"bends\": []}]");
            assertTrue(answer.contains("bends (210, 75), curved end -> straight."), answer);
            assertFalse(path.getPointType(path.getEndIndex()));
        });
    }

    @Test
    void valuesOfTheWrongKindAreRefusedEvenWithoutTheSchema() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String before = layout(tab);
            ToolResult show = unchecked(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"showName\": \"no\"}]");
            assertTrue(show.isError() && show.text().contains("`showName` must be true or false."), show.text());
            ToolResult offset = unchecked(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"nameOffsetX\": " + Integer.MIN_VALUE + "}]");
            assertTrue(offset.isError() && offset.text().contains("`nameOffsetX` must be a whole number between"), offset.text());
            ToolResult end = unchecked(tab, "[{\"op\": \"update\", \"target\": \"T0 \", \"curvedEnd\": 1}]");
            assertTrue(end.isError(), end.text());
            assertEquals(before, layout(tab));
        });
    }

    @Test
    void theUsersLayoutChangesAreReportedAsChanges() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            var ids = net.tapaal.mcp.model.IdSource.forNetwork(tab.network());
            var before = net.tapaal.mcp.model.NetSnapshot.of(NetDocument.fromTab(tab), ids);
            // as the user: turn T4, hide P1's name, add a point to an arc, each with TAPAAL's own code
            template(tab, "IntroExample").guiModel().getTransitionByName("T4").rotate(45);
            template(tab, "IntroExample").guiModel().getPlaceByName("P1").toggleAttributesVisible();
            drawn(tab, "IntroExample", "Start to T0").getArcPath().insertPoint(new java.awt.geom.Point2D.Double(200, 90), false);
            List<String> changes = net.tapaal.mcp.model.NetSnapshot.of(NetDocument.fromTab(tab), ids).allChangesSince(before);
            assertEquals(List.of("changed how 3 elements are drawn (arc bends, angles, shown names or labels)"), changes);
        });
    }

    @Test
    void descriptionAndSchemaNameTheLayoutFields() {
        for (String field : List.of("bends", "curvedEnd", "angle", "showName", "nameOffsetX", "nameOffsetY", "half")) {
            assertTrue(EditNet.SCHEMA.contains("\"" + field + "\""), field);
            assertTrue(EditNet.DESCRIPTION.contains(field), field);
        }
    }
}
