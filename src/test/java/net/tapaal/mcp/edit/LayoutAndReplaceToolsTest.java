package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import pipe.gui.Constants;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** improveLayout, replaceComponent and replaceModel through their tool handlers, on real tabs, headless. */
class LayoutAndReplaceToolsTest {

    /** A workspace whose selected tab is {@code tab}. */
    private record TabWorkspace(PetriNetTab tab) implements Workspace {
        @Override
        public NetDocument selected() {
            return NetDocument.fromTab(tab);
        }

        @Override
        public PetriNetTab selectedTab() {
            return tab;
        }

        @Override
        public IdSource ids(NetDocument doc) {
            return IdSource.forNetwork(doc.network());
        }

        @Override
        public EditorContext context() {
            NetDocument doc = selected();
            return new EditorContext(List.of(doc.name()), 0, doc, null, List.of());
        }
    }

    private static ToolResult call(PetriNetTab tab, String tool, Map<String, Object> args) throws ToolException {
        return ToolCatalog.build(new TabWorkspace(tab)).get(tool).handler().call(args);
    }

    private static ToolResult ok(PetriNetTab tab, String tool, Map<String, Object> args) throws ToolException {
        ToolResult result = call(tab, tool, args);
        assertFalse(result.isError(), result.text());
        assertTrue(result.text().startsWith("Net: " + tab.getTabTitle() + "\n"), result.text());
        // the problems, then layout warnings where the drawing is hard to read (advice; LayoutWarningsTest covers them) and
        // how many other layout problems the component has
        String problems = result.text().replaceFirst("(?s)Layout warnings \\(.*$", "").replaceFirst("(?:\\d+ more layout problems? in [^\\n]*\\n)+$", "");
        assertTrue(problems.endsWith("No problems.\n") || problems.contains("\nProblems ("), result.text());
        return result;
    }

    /** The XML a reading tool answered with, without the "Net: ..." line. */
    private static String body(String answer) {
        return answer.substring(answer.indexOf('\n') + 1);
    }

    private static String modelXml(PetriNetTab tab) throws ToolException {
        return body(call(tab, "getModel", Map.of("format", "xml")).text());
    }

    /** The XML without annotation note sizes, which TAPAAL's loader grows by one pixel on every load. */
    private static String withoutNoteSizes(String xml) {
        return xml.replaceAll("(<labels [^>]*?)height=\"\\d+\"([^>]*?)width=\"\\d+\"", "$1$2");
    }

    @Test
    void theToolsAreRegisteredAsEditingToolsOnTheEdt() {
        var registry = ToolCatalog.build(new TabWorkspace(null));
        for (String name : List.of("improveLayout", "replaceComponent", "replaceModel")) {
            var tool = registry.get(name);
            assertEquals("editing", tool.group(), name);
            assertEquals(net.tapaal.mcp.tools.ThreadMark.EDT, tool.mark(), name);
            assertTrue(tool.description().contains("One undo step"), name);
        }
    }

    // --- improveLayout ---------------------------------------------------------------------------------------------

    /** "Component.Name x,y" for every drawn place and transition, sorted. */
    private static List<String> positions(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            for (PetriNetObject o : t.guiModel().getPlaceTransitionObjects()) {
                lines.add(t.model().name() + "." + o.getName() + " " + o.getOriginalX() + "," + o.getOriginalY());
            }
        }
        Collections.sort(lines);
        return lines;
    }

    private static void assertNoOverlaps(Template template) {
        List<PetriNetObject> objects = template.guiModel().getPlaceTransitionObjects();
        for (int i = 0; i < objects.size(); i++) {
            for (int j = i + 1; j < objects.size(); j++) {
                PetriNetObject a = objects.get(i);
                PetriNetObject b = objects.get(j);
                boolean apart = Math.abs(a.getOriginalX() - b.getOriginalX()) >= LayeredLayout.MIN_DISTANCE
                    || Math.abs(a.getOriginalY() - b.getOriginalY()) >= LayeredLayout.MIN_DISTANCE;
                assertTrue(apart, a.getName() + " and " + b.getName() + " overlap");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"intro-example.tapn", "alternating-bit-protocol-components.tapn"})
    void improveLayoutIsOneUndoStepWithoutOverlapsAndDeterministic(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        PetriNetTab twin = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            Template first = tab.allTemplates().iterator().next();
            String component = first.model().name();
            List<String> before = positions(tab);
            int steps = tab.getUndoManager().undoableCount();

            String answer = ok(tab, "improveLayout", Map.of("component", component)).text();
            assertTrue(answer.matches("(?s)Net: [^\n]+\nMoved \\d+ elements in " + component + "\\.\n.*"), answer);
            List<String> after = positions(tab);
            assertNotEquals(before, after);
            assertEquals(steps + 1, tab.getUndoManager().undoableCount());
            assertNoOverlaps(first);
            for (PetriNetObject o : first.guiModel().getPlaceTransitionObjects()) {
                assertEquals(0, o.getOriginalX() % LayeredLayout.GRID, o.getName() + " is off the grid");
                assertEquals(0, o.getOriginalY() % LayeredLayout.GRID, o.getName() + " is off the grid");
            }

            ok(twin, "improveLayout", Map.of("component", component));
            assertEquals(after, positions(twin), "the same net is laid out the same way");

            tab.getUndoManager().undo();
            assertEquals(before, positions(tab), "one undo restores every position");
            tab.getUndoManager().redo();
            assertEquals(after, positions(tab));
        });
    }

    /** "Component.Name x,y label offsetX,offsetY" for every drawn place and transition, then the arcs' label offsets, sorted. */
    private static List<String> layoutWithLabels(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            for (PetriNetObject o : t.guiModel().getPlaceTransitionObjects()) {
                PlaceTransitionObject e = (PlaceTransitionObject) o;
                lines.add(t.model().name() + "." + e.getName() + " " + e.getOriginalX() + "," + e.getOriginalY()
                    + " label " + e.getNameOffsetX() + "," + e.getNameOffsetY());
            }
            for (pipe.gui.petrinet.graphicElements.Arc a : t.guiModel().getArcs()) {
                lines.add(t.model().name() + "." + a.getSource().getName() + "->" + a.getTarget().getName() + " " + a.getClass().getSimpleName()
                    + " label " + a.getNameOffsetX() + "," + a.getNameOffsetY());
            }
        }
        Collections.sort(lines);
        return lines;
    }

    @ParameterizedTest
    @CsvSource({"intro-example.tapn, IntroExample", "alternating-bit-protocol-components.tapn, Sender"})
    void improveLayoutPutsLabelsWhereTheyOverlapNothing(String net, String component) throws Exception {
        // label spots follow the global grid: pinned on (as TAPAAL starts) and off, then put back
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        try {
            for (boolean on : new boolean[]{true, false}) {
                if (on) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
                PetriNetTab tab = TestTabs.load(net);
                PetriNetTab twin = TestTabs.load(net);
                TestTabs.runOnEdt(() -> {
                    List<String> before = layoutWithLabels(tab);
                    int steps = tab.getUndoManager().undoableCount();
                    String answer = ok(tab, "improveLayout", Map.of("component", component)).text();
                    // Before, labels stayed at TAPAAL's default spot, and 4 name labels lay on arcs in either net (and, in
                    // the Sender with the grid on, the label of Sender_B -> ReSend_0 on the arc Ack_rec_1 -> Sender_A); and
                    // elements were moved under the note, which improveLayout leaves where it is (n29 covered P5, T2 and
                    // T4, n74 MediumA and Sender_C). Now the layout keeps clear of the notes and nothing is reported.
                    Template laidOut = template(tab, component);
                    assertLaidOutWell(answer, laidOut, "grid " + on + ": ");
                    for (pipe.gui.petrinet.graphicElements.AnnotationNote note : laidOut.guiModel().getLabels()) {
                        java.awt.Rectangle box = LayoutWarnings.noteBox(note);
                        for (PetriNetObject o : laidOut.guiModel().getPlaceTransitionObjects()) {
                            assertFalse(box.intersects(LayoutWarnings.body((PlaceTransitionObject) o)), o.getName() + " is under a note");
                        }
                        for (pipe.gui.petrinet.graphicElements.Arc a : laidOut.guiModel().getArcs()) {
                            java.awt.Rectangle label = LayoutWarnings.arcLabel(a);
                            assertFalse(label != null && box.intersects(label), "the label of an arc to " + a.getTarget().getName() + " is under a note");
                        }
                    }
                    List<String> after = layoutWithLabels(tab);
                    assertTrue(after.stream().anyMatch(l -> !l.endsWith(" label -5,35")), "some label left the default spot: " + after);
                    assertEquals(steps + 1, tab.getUndoManager().undoableCount(), "one undo step");

                    ok(twin, "improveLayout", Map.of("component", component));
                    assertEquals(after, layoutWithLabels(twin), "the same net gets the same positions and labels");

                    tab.getUndoManager().undo();
                    assertEquals(before, layoutWithLabels(tab), "one undo restores positions and labels");
                    tab.getUndoManager().redo();
                    assertEquals(after, layoutWithLabels(tab));
                });
            }
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void improveLayoutPutsLabelsBesideTheirArcsAndNearTheirElements(boolean on) throws Exception {
        // label spots follow the global grid: pinned (on as TAPAAL starts, and off), then put back
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        try {
            if (on) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
            PetriNetTab tab = TestTabs.load("intro-example.tapn");
            TestTabs.runOnEdt(() -> {
                String answer = ok(tab, "improveLayout", Map.of("component", "IntroExample")).text();
                assertFalse(answer.contains("Layout warnings"), "grid " + on + ": " + answer);
                Template laidOut = template(tab, "IntroExample");
                // Before, with the grid on, every name label touched its element (TAPAAL's default spot ends 1 pixel left of
                // it, the spot above lay on it); now each is centred above it where that is clear, else below, a few pixels
                // away: 6 with the grid off; with it on (at 15) 15 above and 4 below, at the grid points nearest (which may
                // shift it sideways too).
                int above = 0;
                for (PetriNetObject po : laidOut.guiModel().getPlaceTransitionObjects()) {
                    PlaceTransitionObject o = (PlaceTransitionObject) po;
                    java.awt.Rectangle label = LayoutWarnings.nameLabel(o);
                    if (label == null) continue;
                    double gap = LayoutWarnings.gap(label, o);
                    boolean isAbove = label.y + label.height <= o.getOriginalY();
                    if (isAbove) above++;
                    else assertTrue(label.y >= o.getOriginalY() + 30, "grid " + on + ": " + o.getName() + "'s label is above or below it: " + label);
                    assertTrue(on || Math.abs(label.getCenterX() - (o.getOriginalX() + 15)) <= 1, "grid " + on + ": centred on " + o.getName() + ": " + label);
                    // with the grid on, the gap is where the grid's points fall for the font's height (with Dialog at 10, 15
                    // above, 17 for two lines, and 4 below), within the bounds
                    if (!on) assertEquals(LayeredLayout.LABEL_GAP, gap, o.getName() + "'s label: " + label);
                    assertTrue(gap >= LayoutWarnings.LABEL_TOUCH && gap <= LayoutWarnings.LABEL_FAR);
                }
                assertTrue(above >= laidOut.guiModel().getPlaceTransitionObjects().size() / 2, "grid " + on + ": most labels above: " + above);
                // The arc P6 -> T4 falls to the right: its label "[0,inf)" at TAPAAL's own spot (0, 0), up and left of the
                // midpoint, would lie across it, so it moves beside the arc, a clearance away. The label of the level arc
                // Start -> T0 moves too: at (0, 0) the feet of its brackets would touch the line. No label touches its arc.
                for (pipe.gui.petrinet.graphicElements.Arc a : laidOut.guiModel().getArcs()) {
                    java.awt.Rectangle label = LayoutWarnings.arcLabel(a);
                    if (label == null) continue;
                    String arc = a.getSource().getName() + " -> " + a.getTarget().getName();
                    java.util.List<java.awt.geom.Point2D.Double> path = LayoutWarnings.drawnPath(a);
                    boolean atMiddle = a.getNameOffsetX() == 0 && a.getNameOffsetY() == 0;
                    if (arc.equals("P6 -> T4")) {
                        assertTrue(a.getSource().getOriginalX() < a.getTarget().getOriginalX()
                            && a.getSource().getOriginalY() < a.getTarget().getOriginalY(), "P6 -> T4 falls to the right");
                        assertTrue(LayoutWarnings.crossesOwnArc(a.getNameLabel(), path, LayoutWarnings.arcLabel(a, 0, 0)), "the default spot is across it");
                        assertFalse(atMiddle, "grid " + on + ": P6 -> T4's label moved");
                    }
                    // at (0, 0) only where the text neither touches nor is crossed by the arc there (which depends on the font:
                    // with Dialog at 10 the level Start -> T0's brackets touch)
                    java.awt.Rectangle middle = LayoutWarnings.arcLabel(a, 0, 0);
                    if (atMiddle) {
                        assertFalse(LayoutWarnings.touchesArc(a.getNameLabel(), path, middle), "grid " + on + ": " + arc + " at (0, 0) touches");
                    }
                    assertFalse(LayoutWarnings.touchesArc(a.getNameLabel(), path, LayoutWarnings.arcLabel(a)), "grid " + on + ": the label of "
                        + arc + " touches its arc: " + a.getNameOffsetX() + "," + a.getNameOffsetY());
                    if (atMiddle) {
                        assertFalse(LayoutWarnings.crossesOwnArc(a.getNameLabel(), path, label), "grid " + on + ": the label of " + arc + " is across its arc");
                    } else {
                        label.grow(LayeredLayout.ARC_LABEL_CLEARANCE, LayeredLayout.ARC_LABEL_CLEARANCE);
                        assertFalse(LayoutWarnings.crosses(path, label), "grid " + on + ": the label of " + arc + " is on its arc: "
                            + a.getNameOffsetX() + "," + a.getNameOffsetY());
                    }
                }
            });
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
        }
    }

    @Test
    void improveLayoutKeepsAnArcLabelAtTheMiddleUnlessItsArcRunsThroughIt() throws Exception {
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        try {
            for (boolean on : new boolean[]{false, true}) {
                if (on) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
                PetriNetTab tab = TestTabs.load("intro-example.tapn");
                TestTabs.runOnEdt(() -> {
                    // A fork: Src -> Split, then Split -> Up (rising to the right) and Split -> Down (falling), each of weight 2
                    ok(tab, "editNet", Map.of("operations", List.of(
                        Map.of("op", "addComponent", "name", "Fork"),
                        Map.of("op", "addPlace", "component", "Fork", "name", "Src", "tokens", 1),
                        Map.of("op", "addTransition", "component", "Fork", "name", "Split"),
                        Map.of("op", "addPlace", "component", "Fork", "name", "Up"),
                        Map.of("op", "addPlace", "component", "Fork", "name", "Down"),
                        Map.of("op", "addArc", "kind", "input", "from", "Fork.Src", "to", "Fork.Split"),
                        Map.of("op", "addArc", "kind", "output", "from", "Fork.Split", "to", "Fork.Up", "weight", 2),
                        Map.of("op", "addArc", "kind", "output", "from", "Fork.Split", "to", "Fork.Down", "weight", 2))));
                    String answer = ok(tab, "improveLayout", Map.of("component", "Fork")).text();
                    Template fork = template(tab, "Fork");
                    assertLaidOutWell(answer, fork, "grid " + on + ": ");
                    for (pipe.gui.petrinet.graphicElements.Arc a : fork.guiModel().getArcs()) {
                        java.util.List<java.awt.geom.Point2D.Double> path = LayoutWarnings.drawnPath(a);
                        String offset = a.getNameOffsetX() + "," + a.getNameOffsetY();
                        java.awt.Rectangle label = LayoutWarnings.arcLabel(a);
                        if (label != null) {
                            assertFalse(LayoutWarnings.touchesArc(a.getNameLabel(), path, label), "grid " + on + ": the label of the arc to "
                                + a.getTarget().getName() + " touches it: " + offset);
                        }
                        if (on || a.getSource().getName().equals("Src")) continue;
                        boolean rising = a.getTarget().getOriginalY() < a.getSource().getOriginalY();
                        assertTrue(a.getTarget().getOriginalX() > a.getSource().getOriginalX() && a.getTarget().getOriginalY() != a.getSource().getOriginalY(),
                            "the arcs to Up and Down run diagonally to the right");
                        if (rising) {
                            // "2x " ends in a space, so its text ends some pixels short of the arc's middle: clear of the arc
                            // with Dialog at 10, so it stays; with any font it stays exactly when clear there
                            boolean clear = !LayoutWarnings.touchesArc(a.getNameLabel(), path, LayoutWarnings.arcLabel(a, 0, 0));
                            assertEquals(clear, offset.equals("0,0"), "the label of the rising arc to " + a.getTarget().getName() + ": " + offset);
                        } else {
                            assertTrue(LayoutWarnings.crossesOwnArc(a.getNameLabel(), path, LayoutWarnings.arcLabel(a, 0, 0)));
                            assertNotEquals("0,0", offset, "the label of the falling arc to " + a.getTarget().getName() + " moves");
                        }
                    }
                });
            }
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
        }
    }

    /**
     * What improveLayout's answer and drawing must show: with TAPAAL's label font (Dialog bold 10), no layout warning at
     * all. Measured with another, larger font (LayoutOtherFontsTest), a crowded net may have no clear spot for every
     * label, so a label may overlap other things there; but whatever the font, no label's text crosses or touches its
     * own arc or element, none is far from it, and no note covers an element.
     */
    static void assertLaidOutWell(String answer, Template laidOut, String context) {
        if (LayoutWarnings.measuredFont == LayoutWarnings.LABEL_FONT) {
            assertFalse(answer.contains("Layout warnings"), context + answer);
        } else {
            for (String line : answer.lines().filter(l -> l.startsWith("  ")).toList()) {
                boolean allowed = line.contains(" overlaps ") && !line.contains(" itself")
                    && !(line.startsWith("  Note ") && (line.contains(" place ") || line.contains(" transition ")));
                assertTrue(allowed, context + "with " + LayoutWarnings.measuredFont + ": " + line);
            }
        }
        for (PetriNetObject po : laidOut.guiModel().getPlaceTransitionObjects()) {
            PlaceTransitionObject o = (PlaceTransitionObject) po;
            java.awt.Rectangle label = LayoutWarnings.nameLabel(o);
            if (label == null) continue;
            assertFalse(label.intersects(LayoutWarnings.body(o)), context + o.getName() + "'s label on it");
            assertTrue(LayoutWarnings.visibleGap(LayoutWarnings.ink(o.getNameLabel(), label), o) >= LayoutWarnings.LABEL_TOUCH,
                context + o.getName() + "'s label touches it");
            assertTrue(LayoutWarnings.gap(label, o) <= LayoutWarnings.LABEL_FAR, context + o.getName() + "'s label is far from it");
        }
        for (pipe.gui.petrinet.graphicElements.Arc a : laidOut.guiModel().getArcs()) {
            java.awt.Rectangle label = LayoutWarnings.arcLabel(a);
            if (label == null || LayoutWarnings.textSize(a.getNameLabel()) == null) continue;
            String arc = a.getSource().getName() + " -> " + a.getTarget().getName();
            java.util.List<java.awt.geom.Point2D.Double> path = LayoutWarnings.drawnPath(a);
            assertFalse(LayoutWarnings.touchesArc(a.getNameLabel(), path, label), context + "the label of " + arc + " touches or crosses it");
            assertTrue(LayoutWarnings.distance(path, label) <= LayoutWarnings.ARC_LABEL_FAR, context + "the label of " + arc + " is far from it");
        }
    }

    @Test
    void getComponentListsTheDrawingsLayoutProblemsAndLabelsOnlyFixesTheLabels() throws Exception {
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        try {
            for (boolean on : new boolean[]{false, true}) {
                if (on) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
                PetriNetTab tab = TestTabs.load("intro-example.tapn");
                TestTabs.runOnEdt(() -> {
                    // the shipped drawing: "[2,5]" at (0, 0) lies across the falling arc P3 -> T2; "[1,3]" on P4 -> T2 is
                    // listed when its text comes within 2.5 pixels of the arc's drawn line: with Dialog at 10 and the grid
                    // off, as the user saw it, 2.0 pixels (the grid moves it further)
                    String layout = call(tab, "getComponent", Map.of("component", "IntroExample", "format", "layout")).text();
                    assertTrue(layout.contains("\nLayout problems now ("), layout);
                    assertTrue(layout.contains("\n  Label of the arc P3 -> T2 crosses its own arc: "), "grid " + on + ": " + layout);
                    pipe.gui.petrinet.graphicElements.Arc p4 = null;
                    for (pipe.gui.petrinet.graphicElements.Arc a : template(tab, "IntroExample").guiModel().getArcs()) {
                        if (a.getSource().getName().equals("P4")) p4 = a;
                    }
                    boolean touches = LayoutWarnings.touchesArc(p4.getNameLabel(), LayoutWarnings.drawnPath(p4), LayoutWarnings.arcLabel(p4));
                    assertEquals(touches, layout.contains("\n  Label of the arc P4 -> T2 touches its arc: "), "grid " + on + ": " + layout);
                    if (!on && LayoutWarnings.measuredFont == LayoutWarnings.LABEL_FONT) assertTrue(touches, "the user's [1,3] touches its arc");

                    // an edit of one name label reports its own warnings, and how many others the component has
                    String moved = ok(tab, "editNet", Map.of("operations", List.of(
                        Map.of("op", "update", "target", "P1", "nameOffsetX", -5, "nameOffsetY", 36)))).text();
                    assertTrue(java.util.regex.Pattern.compile("\n\\d+ more layout problems in this component \\(getComponent format layout lists them\\)\n")
                        .matcher(moved).find(), moved);

                    List<String> before = positions(tab);
                    String placed = ok(tab, "improveLayout", Map.of("component", "IntroExample", "labelsOnly", true)).text();
                    assertTrue(placed.contains("\nPlaced "), placed);
                    assertTrue(placed.contains(" labels in IntroExample; no element moved.\n"), placed);
                    assertFalse(placed.contains("more layout problem"), placed);
                    assertEquals(before, positions(tab), "no element moved");
                    String after = call(tab, "getComponent", Map.of("component", "IntroExample", "format", "layout")).text();
                    // what is left is not about labels: an element or note
                    for (String line : after.substring(after.indexOf("Layout problems now")).lines().skip(1).toList()) {
                        assertFalse(line.contains("Label of") || line.contains("label of"), "grid " + on + ": " + after);
                    }
                });
            }
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
        }
    }

    @Test
    void improveLayoutRefusesLabelsOnlyWithElements() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult result = call(tab, "improveLayout", Map.of("elements", List.of("P1"), "labelsOnly", true));
            assertTrue(result.isError(), result.text());
            assertTrue(result.text().contains("labelsOnly moves no element"), result.text());
        });
    }

    private static Template template(PetriNetTab tab, String component) {
        for (Template t : tab.allTemplates()) {
            if (t.model().name().equals(component)) return t;
        }
        throw new AssertionError("no component " + component);
    }

    @Test
    void improveLayoutWithElementsPutsThemClearOfNotes() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Template template = tab.allTemplates().iterator().next();
            pipe.gui.petrinet.graphicElements.AnnotationNote note = template.guiModel().getLabels()[0];
            // P1 and T1 under the note, so they must move
            for (PetriNetObject o : template.guiModel().getPlaceTransitionObjects()) {
                if (o.getName().equals("P1") || o.getName().equals("T1")) {
                    o.setOriginalX(note.getOriginalX() + 60);
                    o.setOriginalY(note.getOriginalY() + 60);
                }
            }
            String answer = ok(tab, "improveLayout", Map.of("elements", List.of("P1", "T1"))).text();
            assertTrue(answer.contains("\nMoved 2 elements in "), answer);
            assertFalse(answer.contains("  Note "), answer);
            java.awt.Rectangle box = LayoutWarnings.noteBox(note);
            box.grow(LayeredLayout.NOTE_CLEARANCE, LayeredLayout.NOTE_CLEARANCE);
            for (PetriNetObject o : template.guiModel().getPlaceTransitionObjects()) {
                if (o.getName().equals("P1") || o.getName().equals("T1")) {
                    assertFalse(box.intersects(LayoutWarnings.body((PlaceTransitionObject) o)), o.getName() + " is near the note");
                }
            }
            assertNoOverlaps(template);
        });
    }

    @Test
    void improveLayoutWithElementsKeepsTheirArcsFromPassingBehindANote() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        PetriNetTab twin = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            // Target (whose only arc comes from T4) on top of Start, so it must move; the note small and far away
            for (PetriNetTab t : List.of(tab, twin)) {
                Template template = t.allTemplates().iterator().next();
                PlaceTransitionObject start = template.guiModel().getPlaceByName("Start");
                PlaceTransitionObject target = template.guiModel().getPlaceByName("Target");
                target.setOriginalX(start.getOriginalX());
                target.setOriginalY(start.getOriginalY());
                pipe.gui.petrinet.graphicElements.AnnotationNote note = template.guiModel().getLabels()[0];
                note.setOriginalX(3000);
                note.getNote().setSize(4, 4);
            }
            Map<String, Object> args = Map.of("elements", List.of("Target"));
            ok(twin, "improveLayout", args);
            Template twinTemplate = twin.allTemplates().iterator().next();
            PlaceTransitionObject landed = twinTemplate.guiModel().getPlaceByName("Target");
            PlaceTransitionObject t4 = (PlaceTransitionObject) twinTemplate.guiModel().getTransitionByName("T4");

            // in the tab, the note halfway along the arc from T4 to where Target lands without it
            Template template = tab.allTemplates().iterator().next();
            pipe.gui.petrinet.graphicElements.AnnotationNote note = template.guiModel().getLabels()[0];
            java.awt.Rectangle box = LayoutWarnings.noteBox(note);
            note.setOriginalX((landed.getOriginalX() + t4.getOriginalX()) / 2 + 15 - (box.x - note.getOriginalX()) - box.width / 2);
            note.setOriginalY((landed.getOriginalY() + t4.getOriginalY()) / 2 + 15 - (box.y - note.getOriginalY()) - box.height / 2);
            java.awt.Rectangle area = LayoutWarnings.noteBox(note);
            area.grow(LayeredLayout.NOTE_CLEARANCE, LayeredLayout.NOTE_CLEARANCE);
            java.awt.Rectangle landing = new java.awt.Rectangle(landed.getOriginalX(), landed.getOriginalY(), 30, 30);
            assertFalse(area.intersects(landing), "the note leaves Target's spot free: " + area + " " + landing);
            assertTrue(area.intersectsLine(landed.getOriginalX() + 15, landed.getOriginalY() + 15, t4.getOriginalX() + 15, t4.getOriginalY() + 15));

            ok(tab, "improveLayout", args);
            PlaceTransitionObject target = template.guiModel().getPlaceByName("Target");
            PlaceTransitionObject t4There = (PlaceTransitionObject) template.guiModel().getTransitionByName("T4");
            assertNotEquals(landing.getLocation(), new java.awt.Point(target.getOriginalX(), target.getOriginalY()), "Target went elsewhere");
            assertFalse(area.intersectsLine(target.getOriginalX() + 15, target.getOriginalY() + 15, t4There.getOriginalX() + 15, t4There.getOriginalY() + 15),
                "the arc T4 -> Target passes behind the note");
            assertFalse(area.intersects(LayoutWarnings.body(target)), "Target is clear of the note");
        });
    }

    @Test
    void improveLayoutWithElementsMovesOnlyThose() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.network().allTemplates().get(0);
            TimedPlace p1 = net.getPlaceByName("P1");
            TimedTransition t1 = net.transitions().get(0);
            // Put both on top of another element, so they must move.
            Template template = tab.allTemplates().iterator().next();
            PlaceTransitionObject start = template.guiModel().getPlaceByName("Start");
            for (PetriNetObject o : template.guiModel().getPlaceTransitionObjects()) {
                if (o.getName().equals("P1") || o.getName().equals(t1.name())) {
                    o.setOriginalX(start.getOriginalX());
                    o.setOriginalY(start.getOriginalY());
                }
            }
            List<String> before = positions(tab);

            String answer = ok(tab, "improveLayout", Map.of("elements", List.of(Ids.of(tab.network(), p1), t1.name()))).text();
            assertTrue(answer.contains("\nMoved 2 elements in " + net.name() + ".\n"), answer);
            List<String> after = positions(tab);
            List<String> changed = new ArrayList<>(after);
            changed.removeAll(before);
            assertEquals(2, changed.size(), "only the two elements moved: " + changed);
            assertTrue(changed.stream().allMatch(l -> l.contains(".P1 ") || l.contains("." + t1.name() + " ")), changed.toString());
            assertNoOverlaps(template);
        });
    }

    @Test
    void improveLayoutWithElementsPlacesAgainOnlyTheLabelsItDisturbs() throws Exception {
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        pipe.gui.canvas.Grid.disableGrid();
        try {
            PetriNetTab tab = TestTabs.load("intro-example.tapn");
            PetriNetTab twin = TestTabs.load("intro-example.tapn");
            TestTabs.runOnEdt(() -> {
                // P1 and T1 on top of Start, so they must move; in the twin, to learn where P1 goes
                for (PetriNetTab t : List.of(tab, twin)) {
                    Template template = t.allTemplates().iterator().next();
                    PlaceTransitionObject start = template.guiModel().getPlaceByName("Start");
                    for (PetriNetObject o : template.guiModel().getPlaceTransitionObjects()) {
                        if (o.getName().equals("P1") || o.getName().equals("T1")) {
                            o.setOriginalX(start.getOriginalX());
                            o.setOriginalY(start.getOriginalY());
                        }
                    }
                }
                Map<String, Object> args = Map.of("elements", List.of("P1", "T1"));
                ok(twin, "improveLayout", args);
                Template twinTemplate = twin.allTemplates().iterator().next();
                PlaceTransitionObject p1There = twinTemplate.guiModel().getPlaceByName("P1");
                java.awt.Point landing = new java.awt.Point(p1There.getOriginalX(), p1There.getOriginalY());

                // Target's name label put where P1 will land: improveLayout must place it again
                Template template = tab.allTemplates().iterator().next();
                PlaceTransitionObject target = template.guiModel().getPlaceByName("Target");
                new net.tapaal.gui.petrinet.undo.UpdateNameLabelOffsetCommand(landing.x + 20 - target.getOriginalX(),
                    landing.y + 17 - target.getOriginalY(), target.getNameOffsetX(), target.getNameOffsetY(), target).redo();
                java.awt.Rectangle landingBody = new java.awt.Rectangle(landing.x, landing.y, 30, 30);
                assertTrue(LayoutWarnings.nameLabel(target).intersects(landingBody), "the label lies where P1 lands");

                String answer = ok(tab, "improveLayout", args).text();
                PlaceTransitionObject p1 = template.guiModel().getPlaceByName("P1");
                assertEquals(landing, new java.awt.Point(p1.getOriginalX(), p1.getOriginalY()), "labels do not change where P1 goes");
                assertFalse(LayoutWarnings.nameLabel(target).intersects(LayoutWarnings.body(p1)), "Target's label left P1");
                // back on a clear spot: centred above or below Target, a gap from it
                java.awt.Rectangle label = LayoutWarnings.nameLabel(target);
                assertTrue(label.y + label.height == target.getOriginalY() - LayeredLayout.LABEL_GAP
                    || label.y == target.getOriginalY() + 30 + LayeredLayout.LABEL_GAP, "above or below Target: " + label);
                assertTrue(Math.abs(label.getCenterX() - (target.getOriginalX() + 15)) <= 1, "centred on Target: " + label);
                assertFalse(answer.contains("Label of Target"), answer);

                // only that label changed besides what the twin changed too: the moved elements' and their arcs' labels
                List<String> changed = new ArrayList<>(layoutWithLabels(tab));
                changed.removeAll(layoutWithLabels(twin));
                for (String line : changed) {
                    assertTrue(line.contains(".Target ") || line.contains(".P1") || line.contains("P1->") || line.contains(".T1")
                        || line.contains("T1->") || line.contains("->T1 ") || line.contains("->P1 "), "only labels it disturbed: " + changed);
                }
            });
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid(); else pipe.gui.canvas.Grid.disableGrid();
        }
    }

    @Test
    void improveLayoutRefusesArcsAndUnknownElements() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult result = call(tab, "improveLayout", Map.of("elements", List.of("Nowhere")));
            assertTrue(result.isError());
            assertTrue(result.text().startsWith("Net: " + tab.getTabTitle() + "\nNothing was changed: There is no element `Nowhere`"), result.text());
        });
    }

    // --- replaceComponent --------------------------------------------------------------------------------------------

    /** "uid kind name" for every element with a uid, sorted. */
    private static List<String> uids(PetriNetTab tab) {
        var network = tab.network();
        List<String> lines = new ArrayList<>();
        for (SharedPlace p : network.sharedPlaces()) lines.add(Ids.of(network, p) + " shared place " + p.name());
        for (SharedTransition t : network.sharedTransitions()) lines.add(Ids.of(network, t) + " shared transition " + t.name());
        for (TimedArcPetriNet c : network.allTemplates()) {
            lines.add(Ids.of(network, c) + " component " + c.name());
            for (TimedPlace p : c.places()) lines.add(Ids.of(network, p) + " place " + c.name() + "." + p.name());
            for (TimedTransition t : c.transitions()) lines.add(Ids.of(network, t) + " transition " + c.name() + "." + t.name());
            c.inputArcs().forEach(a -> lines.add(Ids.of(network, a) + " input " + a.source().name() + "->" + a.destination().name()));
            c.outputArcs().forEach(a -> lines.add(Ids.of(network, a) + " output " + a.source().name() + "->" + a.destination().name()));
            c.inhibitorArcs().forEach(a -> lines.add(Ids.of(network, a) + " inhibitor " + a.source().name() + "->" + a.destination().name()));
            c.transportArcs().forEach(a -> lines.add(Ids.of(network, a) + " transport " + a.source().name() + "->" + a.destination().name()));
        }
        tab.queries().forEach(q -> lines.add(Ids.of(network, q) + " query " + q.getName()));
        Collections.sort(lines);
        return lines;
    }

    /** The GUI shows exactly the model: drawn objects per component, component list, shared list, canvas. */
    private static void assertGuiInSync(PetriNetTab tab) {
        int components = 0;
        boolean canvasShowsAComponent = false;
        for (Template t : tab.allTemplates()) {
            components++;
            TimedArcPetriNet net = t.model();
            assertEquals(net.places().size(), t.guiModel().getPlaces().length, net.name() + " places");
            assertEquals(net.transitions().size(), t.guiModel().getTransitions().length, net.name() + " transitions");
            int[] arcs = {0};
            net.inputArcs().forEach(a -> arcs[0]++);
            net.outputArcs().forEach(a -> arcs[0]++);
            net.inhibitorArcs().forEach(a -> arcs[0]++);
            net.transportArcs().forEach(a -> arcs[0] += 2);
            assertEquals(arcs[0], t.guiModel().getArcs().length, net.name() + " arcs");
            assertEquals(net, tab.guiModelToModel.get(t.guiModel()));
            if (tab.getModel() == t.guiModel()) canvasShowsAComponent = true;
        }
        assertEquals(tab.network().allTemplates().size(), components);
        assertTrue(canvasShowsAComponent, "the canvas shows a component of the net");
        assertTrue(tab.network().allTemplates().contains(tab.currentTemplate().model()), "the component list selects a component of the net");
    }

    @Test
    void aUserEditThenReplaceModelUndoAndRedoInOrder() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            var undo = tab.getUndoManager();
            String start = TestTabs.snapshot(tab);
            List<String> uidsStart = uids(tab);
            // the user adds a place, as the GUI does
            undo.newEdit();
            tab.guiModelManager.addNewTimedPlace(tab.getModel(), new java.awt.Point(600, 600));
            String afterUser = TestTabs.snapshot(tab);
            List<String> uidsUser = uids(tab);
            String xml = modelXml(tab).replace("\"Target\"", "\"Goal\"");
            ok(tab, "replaceModel", Map.of("xml", xml));
            String afterAgent = TestTabs.snapshot(tab);
            List<String> uidsAgent = uids(tab);
            assertGuiInSync(tab);

            undo.undo();
            assertEquals(afterUser, TestTabs.snapshot(tab));
            assertEquals(uidsUser, uids(tab));
            assertGuiInSync(tab);
            undo.undo();
            assertEquals(start, TestTabs.snapshot(tab));
            assertEquals(uidsStart, uids(tab));
            assertGuiInSync(tab);
            undo.redo();
            assertEquals(afterUser, TestTabs.snapshot(tab));
            assertGuiInSync(tab);
            undo.redo();
            assertEquals(afterAgent, TestTabs.snapshot(tab));
            assertEquals(uidsAgent, uids(tab));
            assertGuiInSync(tab);
        });
    }

    @Test
    void replaceComponentRoundTripKeepsUidsAndIsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String xml = body(call(tab, "getComponent", Map.of("component", "Sender", "format", "xml")).text());
            String changed = xml.replace("\"Sender_B\"", "\"Sender_Wait\"");
            assertNotEquals(xml, changed);
            List<String> uidsBefore = uids(tab);
            int nextUid = tab.network().nextUid();
            String componentUid = Ids.of(tab.network(), tab.network().getTAPNByName("Sender"));

            String[] answer = new String[1];
            assertOneUndoableStep(tab, () -> answer[0] = ok(tab, "replaceComponent", Map.of("component", "Sender", "xml", changed)).text());
            assertTrue(answer[0].contains("\nReplaced component " + componentUid + " Sender: "), answer[0]);

            // Same uids, only the renamed place has a new name; the component keeps its uid and position.
            List<String> expected = new ArrayList<>();
            for (String line : uidsBefore) expected.add(line.replace("Sender.Sender_B", "Sender.Sender_Wait").replace("Sender_B->", "Sender_Wait->").replaceAll("->Sender_B$", "->Sender_Wait"));
            Collections.sort(expected);
            assertEquals(expected, uids(tab));
            assertEquals("Sender", tab.network().allTemplates().get(0).name());
            assertTrue(tab.network().nextUid() >= nextUid);
            assertGuiInSync(tab);

            tab.getUndoManager().undo();
            assertEquals(uidsBefore, uids(tab), "undo restores the elements with their uids");
            assertTrue(tab.network().nextUid() >= nextUid, "the uid counter never decreases");
            assertGuiInSync(tab);
            tab.getUndoManager().redo();
            assertEquals(expected, uids(tab));
        });
    }

    @Test
    void replaceComponentGivesClashingUidsNewOnesAndChecksSharedPlaces() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            var network = tab.network();
            TimedArcPetriNet sender = network.getTAPNByName("Sender");
            TimedArcPetriNet receiver = network.getTAPNByName("Receiver");
            String senderPlaceUid = Ids.of(network, sender.getPlaceByName("Sender_A"));
            TimedPlace receiverPlace = null;
            for (TimedPlace p : receiver.places()) if (!p.isShared()) receiverPlace = p;
            String receiverPlaceUid = Ids.of(network, receiverPlace);
            String xml = body(call(tab, "getComponent", Map.of("component", "Sender", "format", "xml")).text());
            int nextUid = network.nextUid();

            // A uid of the Receiver's place on a Sender place: the Sender place gets a fresh uid, the Receiver keeps its.
            String clashing = xml.replace("uid=\"" + senderPlaceUid + "\"", "uid=\"" + receiverPlaceUid + "\"");
            String answer = ok(tab, "replaceComponent", Map.of("component", "Sender", "xml", clashing)).text();
            assertTrue(answer.contains("New uids for 1 element whose uid was not theirs: " + receiverPlaceUid + " (Sender_A)."), answer);
            assertEquals(receiverPlaceUid, Ids.of(network, network.getTAPNByName("Receiver").getPlaceByName(receiverPlace.name())));
            String fresh = Ids.of(network, network.getTAPNByName("Sender").getPlaceByName("Sender_A"));
            assertTrue(Integer.parseInt(fresh.substring(1)) >= nextUid, "a fresh uid, never a used one: " + fresh);

            // A place carrying a shared place's uid under another name is a new local place with a fresh uid.
            String mediumUid = Ids.of(network, network.getSharedPlaceByName("MediumA"));
            String current = body(call(tab, "getComponent", Map.of("component", "Sender", "format", "xml")).text());
            String renamedShared = current.replace("\"MediumA\"", "\"MediumX\"");
            answer = ok(tab, "replaceComponent", Map.of("component", "Sender", "xml", renamedShared)).text();
            assertTrue(answer.contains("whose uid was not theirs: " + mediumUid + " (MediumX)."), answer);
            TimedPlace mediumX = network.getTAPNByName("Sender").getPlaceByName("MediumX");
            assertFalse(mediumX.isShared());
            assertNotEquals(mediumUid, Ids.of(network, mediumX));
            assertEquals(mediumUid, Ids.of(network, network.getSharedPlaceByName("MediumA")));
        });
    }

    // --- replaceModel ------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"intro-example.tapn", "alternating-bit-protocol-components.tapn"})
    void replaceModelRoundTrip(String net) throws Exception {
        // as in TAPAAL, which starts with the grid on (loading places annotation notes by it)
        // Grid is global: put it back for the tests that run after this one
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        pipe.gui.canvas.Grid.enableGrid();
        try {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            String title = tab.getTabTitle();
            String xml = modelXml(tab);
            List<String> uidsBefore = uids(tab);
            String snapshotBefore = TestTabs.snapshot(tab);
            int steps = tab.getUndoManager().undoableCount();

            // The unchanged XML gives the same net, uids and drawing, as one undo step.
            String answer = ok(tab, "replaceModel", Map.of("xml", xml)).text();
            assertTrue(answer.contains("\nReplaced the whole net: "), answer);
            assertEquals(steps + 1, tab.getUndoManager().undoableCount());
            assertEquals(snapshotBefore, TestTabs.snapshot(tab));
            assertEquals(uidsBefore, uids(tab));
            assertEquals(withoutNoteSizes(xml), withoutNoteSizes(modelXml(tab)));
            assertEquals(title, tab.getTabTitle());
            assertGuiInSync(tab);

            // A changed XML: one undo step that undo reverts completely.
            String firstPlace = tab.network().allTemplates().get(0).places().get(0).name();
            String changed = xml.replace("\"" + firstPlace + "\"", "\"Renamed_" + firstPlace + "\"");
            assertOneUndoableStep(tab, () -> ok(tab, "replaceModel", Map.of("xml", changed)));
            assertGuiInSync(tab);
            tab.getUndoManager().undo();
            assertEquals(uidsBefore, uids(tab));
            assertEquals(withoutNoteSizes(xml), withoutNoteSizes(modelXml(tab)));
            assertGuiInSync(tab);
        });
        } finally {
            if (!grid) pipe.gui.canvas.Grid.disableGrid();
        }
    }

    @Test
    void replaceModelNeverReusesUids() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String xml = modelXml(tab);
            int nextUid = tab.network().nextUid();
            String startUid = Ids.of(tab.network(), tab.network().allTemplates().get(0).getPlaceByName("Start"));
            // The XML claims a smaller counter and has a place without uid.
            String changed = xml.replaceFirst("nextUid=\"\\d+\"", "nextUid=\"1\"").replace(" uid=\"" + startUid + "\"", "");
            ok(tab, "replaceModel", Map.of("xml", changed));
            String fresh = Ids.of(tab.network(), tab.network().allTemplates().get(0).getPlaceByName("Start"));
            assertTrue(Integer.parseInt(fresh.substring(1)) >= nextUid, "fresh uid " + fresh + ", counter was " + nextUid);
            assertTrue(tab.network().nextUid() > nextUid);
            int after = tab.network().nextUid();
            tab.getUndoManager().undo();
            assertEquals(after, tab.network().nextUid(), "undo does not lower the uid counter");
        });
    }

    @Test
    void replaceModelRefusesAnotherLens() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        PetriNetTab colored = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            String before = TestTabs.snapshot(tab);
            int steps = tab.getUndoManager().undoableCount();
            ToolResult result = call(tab, "replaceModel", Map.of("xml", modelXml(colored)));
            assertTrue(result.isError());
            assertTrue(result.text().matches("Net: " + java.util.regex.Pattern.quote(tab.getTabTitle()) + "\nNothing was changed: The XML is a .*colored.* but the open net is a timed-arc Petri net; create a net of that type with newNet, or open the file with openNet\\."), result.text());
            assertEquals(before, TestTabs.snapshot(tab));
            assertEquals(steps, tab.getUndoManager().undoableCount());
        });
    }

    @Test
    void malformedOrUnloadableXmlChangesNothing() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String before = TestTabs.snapshot(tab);
            List<String> uidsBefore = uids(tab);
            int steps = tab.getUndoManager().undoableCount();
            ToolResult malformed = call(tab, "replaceModel", Map.of("xml", "<pnml><net id=\"A\">"));
            assertTrue(malformed.isError());
            assertTrue(malformed.text().startsWith("Net: " + tab.getTabTitle() + "\nNothing was changed: The XML is not well-formed (line 1"), malformed.text());

            String brokenArc = body(call(tab, "getComponent", Map.of("component", "Sender", "format", "xml")).text())
                .replaceFirst("source=\"[^\"]+\"", "source=\"NoSuchPlace\"");
            ToolResult unloadable = call(tab, "replaceComponent", Map.of("component", "Sender", "xml", brokenArc));
            assertTrue(unloadable.isError());
            assertTrue(unloadable.text().startsWith("Net: " + tab.getTabTitle() + "\nNothing was changed: TAPAAL could not read the XML: "), unloadable.text());

            ToolResult wrongRoot = call(tab, "replaceComponent", Map.of("component", "Sender", "xml", modelXml(tab)));
            assertTrue(wrongRoot.text().startsWith("Net: " + tab.getTabTitle() + "\nNothing was changed: The XML is a whole .tapn document"), wrongRoot.text());

            assertEquals(before, TestTabs.snapshot(tab));
            assertEquals(uidsBefore, uids(tab));
            assertEquals(steps, tab.getUndoManager().undoableCount());
        });
    }
}
