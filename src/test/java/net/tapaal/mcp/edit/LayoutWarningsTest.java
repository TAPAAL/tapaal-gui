package net.tapaal.mcp.edit;

import java.awt.Rectangle;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.Constants;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;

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
            // An arc along y = 315 from x = 2015 to 2415; Process's label is put on it (its right end at x 2150, its top at
            // 307), well clear of Source (which ends at x 2030, so a label up to 120 px wide fits) and of the arc's own
            // label, which ends at the arc's midpoint (x about 2220) when it shows [0,inf).
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Source\", \"x\": 2000, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"Sink\", \"x\": 2400, \"y\": 300},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Source\", \"to\": \"Sink\"},"
                + "{\"op\": \"addPlace\", \"name\": \"Process\", \"x\": 2100, \"y\": 500},"
                + "{\"op\": \"update\", \"target\": \"Process\", \"nameOffsetX\": 50, \"nameOffsetY\": -181}]}");
            String process = Ids.of(tab.network(), tab.network().allTemplates().get(0).getPlaceByName("Process"));
            assertTrue(text.contains("  Label of Process (" + process + ") overlaps the arc Source -> Sink: move the label "
                + "(nameOffsetX/nameOffsetY) or the element.\n"), text);
            assertEquals(1, text.lines().filter(l -> l.startsWith("  Label of")).count(), "only Process's label: " + text);

            // renaming the arc's target lays out nothing else: the overlap is not reported again
            String renamed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Sink\", \"name\": \"Drain\"}]}");
            assertFalse(renamed.contains("Layout warnings"), renamed);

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
            // with wider fonts it may overlap more besides
            assertTrue(warnings.stream().anyMatch(w -> w.startsWith("Label of P4 (" + p4 + ") overlaps ") && w.contains("the arc P4 -> T2")
                && w.endsWith(": move the label (nameOffsetX/nameOffsetY) or the element.")), warnings.toString());
            // the others depend on the fonts (wider text reaches further); none is off the canvas. The whole net is
            // checked here; an edit checks only what it laid out (see theShippedNetsGetNoWarningsForAnEditElsewhere).
            for (String w : warnings) {
                assertTrue(w.contains(" overlaps ") || w.endsWith(" crosses its own arc: move it beside the arc (nameOffsetX/nameOffsetY).")
                    || w.endsWith(": leave a few pixels between them.") || w.contains(" px): put it next to ")
                    || w.endsWith(" touches its arc: move it a few pixels away (nameOffsetX/nameOffsetY).")
                    || w.contains(" is far from its arc ("), w);
                assertFalse(w.contains("canvas edge"), w);
            }
        });
    }

    @Test
    void theShippedNetsGetNoWarningsForAnEditElsewhere() throws Exception {
        // Their drawings have labels across their arcs and touching their elements, but an edit reports only what it
        // laid out: a place added far from the rest, its label below it (where a colored net's place shows its type too,
        // a label at (0, 0) ends beside the circle).
        String[] nets = new java.io.File("src/main/resources/Example nets").list((dir, name) -> name.endsWith(".tapn"));
        java.util.Arrays.sort(nets);
        for (String net : nets) {
            PetriNetTab tab = TestTabs.load(net);
            withoutGrid(() -> {
                String component = template(tab).model().name();
                String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"component\": \"" + component
                    + "\", \"name\": \"FarAway\", \"x\": 9000, \"y\": 9000},"
                    + "{\"op\": \"update\", \"target\": \"FarAway\", \"nameOffsetX\": -5, \"nameOffsetY\": 35}]}");
                assertFalse(text.contains("Layout warnings"), net + ": " + text);
            });
        }
    }

    @Test
    void aNameLabelTouchingOrFarFromItsElementIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // Close's label ends 1 pixel left of its square (its box one more), Far's 40 pixels; both beside the lower half
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Close\", \"x\": 2000, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"Far\", \"x\": 2000, \"y\": 600},"
                + "{\"op\": \"update\", \"target\": \"Close\", \"nameOffsetX\": 0, \"nameOffsetY\": 25},"
                + "{\"op\": \"update\", \"target\": \"Far\", \"nameOffsetX\": -40, \"nameOffsetY\": 25}]}");
            String close = uid(tab, template(tab).guiModel().getPlaceByName("Close"));
            String far = uid(tab, (PlaceTransitionObject) template(tab).guiModel().getTransitionByName("Far"));
            assertTrue(text.contains("  Name label of Close (" + close + ") touches Close: leave a few pixels between them.\n"), text);
            assertTrue(text.contains("  Name label of Far (" + far + ") is far from Far (41 px): put it next to Far.\n"), text);
            assertEquals(2, text.lines().filter(l -> l.startsWith("  Label of") || l.startsWith("  Name label of")).count(), text);

            // a gap of 6, below Close and left of Far
            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Close\", \"nameOffsetX\": -5, \"nameOffsetY\": 35},"
                + "{\"op\": \"update\", \"target\": \"Far\", \"nameOffsetX\": -5, \"nameOffsetY\": 25}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
            assertEquals(6.0, LayoutWarnings.gap(LayoutWarnings.nameLabel(template(tab).guiModel().getPlaceByName("Close")),
                template(tab).guiModel().getPlaceByName("Close")));
        });
    }

    @Test
    void newElementsGetTheirLabelsBelowOrAboveUnlessTheCallGivesAnOffset() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // Crowded has Overhead right above it, so its label goes below it; Free's goes above, as improveLayout puts
            // it; Kept's stays where the call puts it: right of it, 10 pixels away whatever the font's width
            int keptX = 30 + 10 + LayoutWarnings.textSize(new pipe.gui.petrinet.graphicElements.NameLabel("Kept")).width - 1;
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Crowded\", \"x\": 2000, \"y\": 600},"
                + "{\"op\": \"addTransition\", \"name\": \"Overhead\", \"x\": 2000, \"y\": 555},"
                + "{\"op\": \"addPlace\", \"name\": \"Free\", \"x\": 2300, \"y\": 600},"
                + "{\"op\": \"addPlace\", \"name\": \"Kept\", \"x\": 2600, \"y\": 600},"
                + "{\"op\": \"update\", \"target\": \"Kept\", \"nameOffsetX\": " + keptX + ", \"nameOffsetY\": 20}]}");
            assertFalse(text.contains("Layout warnings"), text);
            PlaceTransitionObject crowded = template(tab).guiModel().getPlaceByName("Crowded");
            assertEquals(crowded.getOriginalY() + 30 + LayeredLayout.LABEL_GAP, LayoutWarnings.nameLabel(crowded).y, "below Crowded");
            PlaceTransitionObject free = template(tab).guiModel().getPlaceByName("Free");
            Rectangle above = LayoutWarnings.nameLabel(free);
            assertEquals(free.getOriginalY() - LayeredLayout.LABEL_GAP, above.y + above.height, "above Free: " + above);
            PlaceTransitionObject kept = template(tab).guiModel().getPlaceByName("Kept");
            assertEquals(List.of(keptX, 20), List.of(kept.getNameOffsetX(), kept.getNameOffsetY()), "Kept's label where the call put it");

            // one undo takes the elements and their labels away
            tab.getUndoManager().undo();
            assertEquals(null, template(tab).guiModel().getPlaceByName("Crowded"));
        });
    }

    @Test
    void withTheGridOnANewElementsLabelGoesAboveAtTheGridPoint() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        boolean grid = Grid.isEnabled();
        Grid.enableGrid();
        try {
            TestTabs.runOnEdt(() -> {
                // the grid (at 15, as TAPAAL starts) puts a label above an element touching it or about 15 away (with
                // these fonts' heights; 15 with Dialog at 10): the further one
                String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Gridded\", \"x\": 2010, \"y\": 900}]}");
                assertFalse(text.contains("Layout warnings"), text);
                PlaceTransitionObject gridded = template(tab).guiModel().getPlaceByName("Gridded");
                Rectangle label = LayoutWarnings.nameLabel(gridded);
                assertTrue(label.y + label.height <= gridded.getOriginalY(), "above Gridded: " + label);
                double gap = LayoutWarnings.gap(label, gridded);
                assertTrue(gap >= LayoutWarnings.LABEL_TOUCH && gap <= LayoutWarnings.LABEL_FAR, "a few pixels above: " + gap);
            });
        } finally {
            if (!grid) Grid.disableGrid();
        }
    }

    @Test
    void anArcLabelFarFromItsArcIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // A vertical arc along x = 2015; its label ends 40 pixels left of the arc's middle, so its box ends 41 left of the arc.
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"North\", \"x\": 2000, \"y\": 1200},"
                + "{\"op\": \"addTransition\", \"name\": \"South\", \"x\": 2000, \"y\": 1500},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"North\", \"to\": \"South\", \"interval\": \"[2,5]\", \"as\": \"down\"},"
                + "{\"op\": \"update\", \"target\": \"down\", \"nameOffsetX\": -40}]}");
            Arc arc = arc(tab, "North", "South");
            long away = Math.round(LayoutWarnings.distance(LayoutWarnings.drawnPath(arc), LayoutWarnings.arcLabel(arc)));
            assertTrue(away > LayoutWarnings.ARC_LABEL_FAR, "far: " + away);
            assertTrue(text.contains("  Label of the arc North -> South is far from its arc (" + away + " px): put it beside the arc's middle "
                + "(nameOffsetX/nameOffsetY).\n"), text);
            assertEquals(1, text.lines().filter(l -> l.startsWith("  Label of") || l.startsWith("  Name label of")).count(), text);

            // its text 6 pixels left of it
            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, arc)
                + "\", \"nameOffsetX\": " + textLeftOf(arc, 2015, 6) + "}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
        });
    }

    @Test
    void zoomedOutANameLabelRightOfAPlaceStaysClearOfIt() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        boolean grid = Grid.isEnabled();
        Grid.enableGrid();
        try {
            TestTabs.runOnEdt(() -> {
                edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Zoomed\", \"x\": 2010, \"y\": 1800}]}");
                PlaceTransitionObject place = template(tab).guiModel().getPlaceByName("Zoomed");
                // its label right of it, RIGHT_LABEL_GAP from it and centred, as improveLayout's spot on the right
                java.awt.Dimension size = LayoutWarnings.textSize(place.getNameLabel());
                int offsetX = 30 + LayeredLayout.RIGHT_LABEL_GAP + size.width - 1;
                edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Zoomed\", \"nameOffsetX\": " + offsetX
                    + ", \"nameOffsetY\": " + (27 - size.height / 2) + "}]}");
                pipe.gui.petrinet.graphicElements.NameLabel label = place.getNameLabel();
                int rightAt100 = (int) label.getXPosition();
                try {
                    for (int zoom : new int[]{50, 60}) {
                        place.zoomUpdate(zoom);
                        label.zoomUpdate(zoom);
                        // the label's right end where it is at 100%, scaled (the zoomed grid's points are the 100% ones, scaled)
                        assertEquals(rightAt100 * zoom / 100.0, label.getXPosition(), 1, "zoom " + zoom);
                        int placeRight = (int) Math.round((place.getOriginalX() + 30) * zoom / 100.0);
                        assertTrue(label.getX() >= placeRight, "zoom " + zoom + ": the label (from x " + label.getX()
                            + ") stays right of the place (to x " + placeRight + ")");
                    }
                } finally {
                    place.zoomUpdate(100);
                    label.zoomUpdate(100);
                }
            });
        } finally {
            if (!grid) Grid.disableGrid();
        }
    }

    @Test
    void anArcLabelAcrossItsOwnArcIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // An arc falling to the right, from (2015, 315) to (2415, 435): its label "[2,5]" put at TAPAAL's default spot
            // ends at the midpoint and lies up and left of it, where the arc runs through it.
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"High\", \"x\": 2000, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"Low\", \"x\": 2400, \"y\": 420},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"High\", \"to\": \"Low\", \"interval\": \"[2,5]\", \"as\": \"fall\"},"
                + "{\"op\": \"update\", \"target\": \"fall\", \"nameOffsetX\": 0, \"nameOffsetY\": 0}]}");
            assertTrue(text.contains("  Label of the arc High -> Low crosses its own arc: move it beside the arc (nameOffsetX/nameOffsetY).\n"), text);
            assertEquals(1, text.lines().filter(l -> l.startsWith("  Label of") || l.startsWith("  Name label of")).count(), text);

            // beside it, below and left of the midpoint
            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, arc(tab, "High", "Low"))
                + "\", \"nameOffsetY\": 20}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);

            // a level arc's label put at the default spot lies along the arc, the feet of its brackets on the line
            String level = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"West\", \"x\": 2000, \"y\": 900},"
                + "{\"op\": \"addTransition\", \"name\": \"East\", \"x\": 2400, \"y\": 900},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"West\", \"to\": \"East\", \"interval\": \"[2,5]\", \"as\": \"level\"},"
                + "{\"op\": \"update\", \"target\": \"level\", \"nameOffsetX\": 0, \"nameOffsetY\": 0}]}");
            // (with Dialog at 10, the feet of the brackets end 0.4 pixels above the line; other fonts' text reaches higher
            // or lower, down across the line)
            Arc levelArc = arc(tab, "West", "East");
            List<Point2D.Double> levelPath = LayoutWarnings.drawnPath(levelArc);
            Rectangle levelLabel = LayoutWarnings.arcLabel(levelArc);
            String expected = LayoutWarnings.crossesOwnArc(levelArc.getNameLabel(), levelPath, levelLabel)
                ? "  Label of the arc West -> East crosses its own arc: move it beside the arc (nameOffsetX/nameOffsetY).\n"
                : LayoutWarnings.touchesArc(levelArc.getNameLabel(), levelPath, levelLabel)
                ? "  Label of the arc West -> East touches its arc: move it a few pixels away (nameOffsetX/nameOffsetY).\n"
                : null;
            if (expected != null) assertTrue(level.contains(expected), level);
            else assertFalse(level.contains("Layout warnings"), level);
            if (LayoutWarnings.measuredFont == LayoutWarnings.LABEL_FONT) assertTrue(expected != null && expected.contains("touches"), level);

            // a new arc without an offset gets its label placed: beside the arc, clear of it
            String placed = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Wester\", \"x\": 2000, \"y\": 1200},"
                + "{\"op\": \"addTransition\", \"name\": \"Easter\", \"x\": 2400, \"y\": 1200},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Wester\", \"to\": \"Easter\", \"interval\": \"[2,5]\"}]}");
            assertFalse(placed.contains("Layout warnings"), placed);
        });
    }

    @Test
    void anArcLabelTouchingItsArcIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // A vertical arc along x = 2015, its middle at (2015, 1365); its label "[2,5]" right of it, its text's left
            // edge 1 pixel from the line
            edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Top\", \"x\": 2000, \"y\": 1200},"
                + "{\"op\": \"addTransition\", \"name\": \"Bottom\", \"x\": 2000, \"y\": 1500},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Top\", \"to\": \"Bottom\", \"interval\": \"[2,5]\"}]}");
            Arc arc = arc(tab, "Top", "Bottom");
            // where the text starts with offset (0, 0), measured as LayoutWarnings does
            double inkLeft = LayoutWarnings.ink(arc.getNameLabel(), LayoutWarnings.arcLabel(arc, 0, 0)).getX();
            int touching = (int) Math.round(2016 - inkLeft);
            String text = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, arc) + "\", \"nameOffsetX\": "
                + touching + ", \"nameOffsetY\": 0}]}");
            assertTrue(text.contains("  Label of the arc Top -> Bottom touches its arc: move it a few pixels away (nameOffsetX/nameOffsetY).\n"), text);
            assertEquals(1, text.lines().filter(l -> l.startsWith("  Label of") || l.startsWith("  Name label of")).count(), text);

            // about 5 pixels away: fine
            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, arc) + "\", \"nameOffsetX\": "
                + (touching + 4) + "}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
        });
    }

    private static Template template(PetriNetTab tab) {
        return tab.allTemplates().iterator().next();
    }

    private static Arc arc(PetriNetTab tab, String from, String to) {
        for (Arc a : template(tab).guiModel().getArcs()) {
            if (a.getSource().getName().equals(from) && a.getTarget().getName().equals(to)) return a;
        }
        throw new AssertionError("no arc " + from + " -> " + to);
    }

    private static String uid(PetriNetTab tab, PetriNetObject o) {
        return Ids.of(tab.network(), GuiWorkspace.underlying(o));
    }

    @Test
    void aLabelOnTheBulgeOfACurvedArcIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Source\", \"x\": 2000, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"Sink\", \"x\": 2400, \"y\": 300},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Source\", \"to\": \"Sink\"},"
                + "{\"op\": \"addPlace\", \"name\": \"Q\", \"x\": 1500, \"y\": 1500}]}");
            edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, arc(tab, "Source", "Sink"))
                + "\", \"bends\": [{\"x\": 2200, \"y\": 500, \"curved\": true}], \"curvedEnd\": true}]}");
            // The straight lines TAPAAL's curve goes through: Source's centre, the bend point, Sink's centre.
            List<Point2D.Double> straight = List.of(new Point2D.Double(2015, 315), new Point2D.Double(2200, 500), new Point2D.Double(2415, 315));
            Point2D.Double far = null;
            double farthest = 0;
            for (Point2D.Double p : LayoutWarnings.path(arc(tab, "Source", "Sink"))) {
                double d = Math.min(Line2D.ptSegDist(2015, 315, 2200, 500, p.x, p.y), Line2D.ptSegDist(2200, 500, 2415, 315, p.x, p.y));
                if (d > farthest) {
                    farthest = d;
                    far = p;
                }
            }
            assertTrue(farthest > 15, "the curve bulges away from the straight lines: " + farthest);

            // Q's label put over that point of the curve, on the side away from the straight lines.
            PlaceTransitionObject q = template(tab).guiModel().getPlaceByName("Q");
            java.awt.Dimension size = LayoutWarnings.textSize(q.getNameLabel());
            String placed = null;
            // the point near the label's right or left end, near its top or bottom
            for (int[] corner : new int[][]{{2, -2}, {2, 2 - size.height}, {size.width - 2, -2}, {size.width - 2, 2 - size.height}}) {
                int offsetX = (int) Math.round(far.x) + corner[0] - q.getOriginalX();
                int offsetY = (int) Math.round(far.y) + corner[1] + Constants.NAMELABEL_OFFSET - q.getOriginalY();
                Rectangle label = LayoutWarnings.nameLabel(q, offsetX, offsetY);
                if (!label.contains(far) || LayoutWarnings.crosses(straight, label)) continue;
                placed = "{\"operations\": [{\"op\": \"update\", \"target\": \"Q\", \"nameOffsetX\": " + offsetX + ", \"nameOffsetY\": " + offsetY + "}]}";
                break;
            }
            assertTrue(placed != null, "a spot on the curve off the straight lines");
            String text = edit(tab, placed);
            assertTrue(text.contains("  Label of Q (" + uid(tab, q) + ") overlaps the arc Source -> Sink: move the label "
                + "(nameOffsetX/nameOffsetY) or the element.\n"), text);

            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Q\", \"nameOffsetX\": -5, \"nameOffsetY\": 35}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
        });
    }

    @Test
    void anArcLabelOnAPlaceIsReportedUntilItMoves() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // A vertical arc along x = 2015 with its label "[2,5]" ending at its midpoint (y about 455); Blocker lies left
            // of the arc, under the label.
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"From\", \"x\": 2000, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"To\", \"x\": 2000, \"y\": 600},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"From\", \"to\": \"To\", \"interval\": \"[2,5]\", \"as\": \"ft\"},"
                + "{\"op\": \"update\", \"target\": \"ft\", \"nameOffsetX\": 0, \"nameOffsetY\": 0},"
                + "{\"op\": \"addPlace\", \"name\": \"Blocker\", \"x\": 1975, \"y\": 435},"
                // Blocker's own label well above, away from the arc's label whatever the font
                + "{\"op\": \"update\", \"target\": \"Blocker\", \"nameOffsetX\": 30, \"nameOffsetY\": -20}]}");
            Arc arc = arc(tab, "From", "To");
            String blocker = uid(tab, template(tab).guiModel().getPlaceByName("Blocker"));
            assertTrue(text.contains("  Label of the arc From -> To overlaps place Blocker (" + blocker + "): move the label "
                + "(the arc's nameOffsetX/nameOffsetY) or the elements.\n"), text);
            // (with wider fonts the text at (0, 0) also touches the arc, which is reported too)
            assertEquals(1, text.lines().filter(l -> l.startsWith("  Label of") && l.contains(" overlaps ")).count(), "only the arc's label overlaps: " + text);

            // its text 6 pixels right of the arc
            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, arc) + "\", \"nameOffsetX\": "
                + textRightOf(arc, 2015, 6) + "}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
        });
    }

    /**
     * The nameOffsetX that puts the visible text of the arc's label (with nameOffsetY 0, the grid off) {@code gap}
     * pixels right of the upright line at {@code x}, measured as LayoutWarnings does, so whatever the font's width.
     */
    private static int textRightOf(Arc arc, double x, double gap) {
        return (int) Math.ceil(x + gap - LayoutWarnings.ink(arc.getNameLabel(), LayoutWarnings.arcLabel(arc, 0, 0)).getX());
    }

    /** As {@link #textRightOf}, but left of the line. */
    private static int textLeftOf(Arc arc, double x, double gap) {
        return (int) Math.floor(x - gap - LayoutWarnings.ink(arc.getNameLabel(), LayoutWarnings.arcLabel(arc, 0, 0)).getMaxX());
    }

    @Test
    void anArcLabelLeftOfTheCanvasIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // The arc runs down x = 15, so its label, which ends at the midpoint, starts left of the canvas edge.
            // (L's and M's labels are placed for them, above, on the canvas)
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"L\", \"x\": 0, \"y\": 1500},"
                + "{\"op\": \"addTransition\", \"name\": \"M\", \"x\": 0, \"y\": 1800},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"L\", \"to\": \"M\", \"interval\": \"[2,5]\", \"as\": \"lm\"},"
                + "{\"op\": \"update\", \"target\": \"lm\", \"nameOffsetX\": 0, \"nameOffsetY\": 0}]}");
            assertTrue(text.contains("  Label of the arc L -> M is left of the canvas edge and not visible: move the arc's elements right or its "
                + "label right (nameOffsetX).\n"), text);
            // nothing else, but (with wider fonts) that its text at (0, 0) touches the arc
            assertEquals(1, text.lines().filter(l -> l.startsWith("  ") && !l.contains(" touches its arc")).count(), text);

            Arc lm = arc(tab, "L", "M");
            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, lm) + "\", \"nameOffsetX\": "
                + textRightOf(lm, 15, 6) + "}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);
        });
    }

    @Test
    void aNoteOverAPlaceIsReportedButANoteBehindAnArcIsNot() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            String text = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Under\", \"x\": 2040, \"y\": 320},"
                // its label where the agent puts it, so under the note too (without an offset it would go clear of the note)
                + "{\"op\": \"update\", \"target\": \"Under\", \"nameOffsetX\": -5, \"nameOffsetY\": 35},"
                + "{\"op\": \"addNote\", \"text\": \"covers\", \"x\": 2000, \"y\": 300, \"width\": 120, \"height\": 60}]}");
            AnnotationNote note = template(tab).guiModel().getLabels()[template(tab).guiModel().getLabels().length - 1];
            String under = uid(tab, template(tab).guiModel().getPlaceByName("Under"));
            String id = Ids.of(tab.network(), note);
            assertTrue(text.contains("  Note " + id + " overlaps place Under (" + under + "), the label of Under (" + under + "): "
                + "move the note (x, y, width, height) or what it covers.\n"), text);

            String fixed = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + id + "\", \"x\": 2300}]}");
            assertFalse(fixed.contains("Layout warnings"), fixed);

            // An arc along y = 715 runs through this note: that is fine.
            String behind = edit(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Left\", \"x\": 2000, \"y\": 700},"
                + "{\"op\": \"addTransition\", \"name\": \"Right\", \"x\": 2300, \"y\": 700},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Left\", \"to\": \"Right\"},"
                + "{\"op\": \"addNote\", \"text\": \"behind\", \"x\": 2100, \"y\": 690, \"width\": 100, \"height\": 20}]}");
            assertFalse(behind.contains("Layout warnings"), behind);
        });
    }

    @Test
    void aNotePartlyLeftOfTheCanvasIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        withoutGrid(() -> {
            // editNet keeps notes on the canvas; the user can drag one off it
            edit(tab, "{\"operations\": [{\"op\": \"addNote\", \"text\": \"edge\", \"x\": 2000, \"y\": 1500, \"width\": 100, \"height\": 20}]}");
            AnnotationNote note = template(tab).guiModel().getLabels()[template(tab).guiModel().getLabels().length - 1];
            LayoutWarnings.Layouts before = LayoutWarnings.keys(tab);
            note.setOriginalX(-50);
            assertEquals(List.of("Note " + Ids.of(tab.network(), note) + " is partly left of the canvas edge and not fully visible: move it right."),
                LayoutWarnings.collect(tab, before));
            note.setOriginalX(2000);
            assertEquals(List.of(), LayoutWarnings.collect(tab, before));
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
