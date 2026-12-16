package net.tapaal.mcp.explain;

import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.UnsharePlaceCommand;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.widgets.QueryPane;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ChangeTracker;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import java.awt.Point;
import java.awt.geom.Point2D;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** highlight and clearHighlights on real tabs of the example nets, headless (no frame). */
class HighlightToolsTest {

    /** Runs a tool as the server does: arguments validated, before- and after-call hooks around it. Call on the EDT. */
    @SuppressWarnings("unchecked")
    private static ToolResult call(ToolRegistry registry, String toolName, String argumentsJson) throws Exception {
        Tool tool = registry.get(toolName);
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        assertEquals(List.of(), JsonSchema.validateArguments(registry.inputSchema(toolName), args));
        registry.beforeCall().run();
        try {
            return tool.handler().call(args);
        } finally {
            registry.afterCall().run();
        }
    }

    private static String ok(ToolRegistry registry, String toolName, String argumentsJson) throws Exception {
        ToolResult result = call(registry, toolName, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String refused(ToolRegistry registry, String argumentsJson) throws Exception {
        Exception e = assertThrows(Exception.class, () -> call(registry, "highlight", argumentsJson));
        return e.getMessage();
    }

    private static IdSource ids(PetriNetTab tab) {
        return IdSource.forNetwork(tab.network());
    }

    private static TimedArcPetriNet component(PetriNetTab tab, String name) {
        for (Template t : tab.allTemplates()) if (t.model().name().equals(name)) return t.model();
        throw new AssertionError("no component " + name);
    }

    private static TAPNQuery firstQuery(PetriNetTab tab) {
        return tab.queries().iterator().next();
    }

    @Test
    void toolsAreExplainingEdtToolsAndTheInstructionsMentionThem() {
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(null));
        for (String name : List.of("highlight", "clearHighlights")) {
            assertEquals("explaining", registry.get(name).group());
            assertEquals(ThreadMark.EDT, registry.get(name).mark());
        }
        assertTrue(ToolCatalog.instructions().contains("highlight"));
    }

    @Test
    void highlightsElementsQueriesAndPassagesWithoutChangingTheNet() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "getContext", "{}");
            String xml = NetDocument.fromTab(tab).toXml();
            String model = TestTabs.snapshot(tab);
            int steps = tab.getUndoManager().undoableCount();
            boolean changed = tab.getNetChanged();

            TimedArcPetriNet c = component(tab, "IntroExample");
            TimedPlace p1 = c.getPlaceByName("P1");
            String p1Uid = ids(tab).of(p1);
            String t0Uid = ids(tab).of(c.getTransitionByName("T0"));
            TAPNQuery q = firstQuery(tab);
            String qUid = ids(tab).ofQuery(q);
            String answer = ok(registry, "highlight", "{\"items\": ["
                + "{\"target\": \"P1\", \"note\": \"the buffer\"}, {\"target\": \"" + t0Uid + "\"}, "
                + "{\"target\": {\"query\": \"" + qUid + "\", \"text\": \"EF\"}, \"note\": \"reachability\"}, "
                + "{\"target\": \"" + q.getName() + "\"}]}");

            assertTrue(answer.startsWith("Net: " + tab.getTabTitle() + "\nHighlighted 4 items: 1 " + p1Uid + " P1, 2 " + t0Uid
                + " T0, 3 " + qUid + " (passage \"EF\"), 4 " + qUid + " \"" + q.getName() + "\".\n"), answer);
            assertTrue(answer.contains("Agent highlights panel"), answer);
            assertFalse(answer.contains("Not on the shown component"), answer);

            Highlights h = Highlights.existing(tab);
            assertEquals(List.of(1, 2, 3, 4), h.items().stream().map(Highlights.Item::number).toList());
            assertSame(p1, h.items().get(0).target());
            assertEquals(List.of("1 · " + p1Uid + " P1 — the buffer", "2 · " + t0Uid + " T0",
                "3 · " + qUid + " (passage \"EF\") — reachability", "4 · " + qUid + " \"" + q.getName() + "\""),
                h.panel().entries());
            // the panel shows the name in bold, the id and component in grey, and the note under them
            // by names, as the user knows them: no ids
            assertEquals(new Highlights.Entry(1, "P1", "IntroExample", "the buffer", false), h.entry(h.items().get(0)));
            assertEquals(new Highlights.Entry(3, "passage \"EF\"", "\"" + q.getName() + "\" · query", "reachability", false),
                h.entry(h.items().get(2)));
            assertEquals(new Highlights.Entry(4, q.getName(), "query", null, false), h.entry(h.items().get(3)));
            assertSame(h.panel(), tab.getAgentSidePanel());
            assertSame(h.overlay(), tab.drawingSurface().getOverlay());
            assertEquals(new QueryPane.AgentMark("3, 4", List.of("EF")), h.queryMark(q));

            // badges on the canvas: P1 and T0, at their top right corners
            List<HighlightOverlay.Badge> badges = h.overlay().badges();
            assertEquals(List.of(1, 2), badges.stream().map(HighlightOverlay.Badge::number).toList());
            PlaceTransitionObject drawnP1 = (PlaceTransitionObject) tab.currentTemplate().guiModel().getPlaceByName("P1");
            assertEquals(HighlightOverlay.elementAnchor(drawnP1.getOriginalX(), drawnP1.getOriginalY(), tab.drawingSurface().getZoom()),
                badges.get(0).centre());

            // not part of the net: no undo step, same file, no change reported
            assertEquals(steps, tab.getUndoManager().undoableCount());
            assertEquals(xml, NetDocument.fromTab(tab).toXml());
            assertEquals(model, TestTabs.snapshot(tab));
            assertEquals(changed, tab.getNetChanged());
            String context = ok(registry, "getContext", "{}");
            assertTrue(context.contains(ChangeTracker.NO_CHANGES), context);
        });
    }

    @Test
    void replaceRestartsNumberingAndAddContinuesIt() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}, {\"target\": \"P2\"}]}");
            String added = ok(registry, "highlight", "{\"items\": [{\"target\": \"P3\"}], \"mode\": \"add\"}");
            String p3 = ids(tab).of(component(tab, "IntroExample").getPlaceByName("P3"));
            assertTrue(added.contains("Added 1 item (3 highlighted in all): 3 " + p3 + " P3."), added);
            Highlights h = Highlights.existing(tab);
            assertEquals(List.of(1, 2, 3), h.items().stream().map(Highlights.Item::number).toList());

            String replaced = ok(registry, "highlight", "{\"items\": [{\"target\": \"P4\"}]}");
            assertTrue(replaced.contains("Highlighted 1 item, replacing your earlier highlights: 1 "), replaced);
            assertEquals(1, h.items().size());
            assertEquals(1, h.items().get(0).number());
        });
    }

    @Test
    void clearRemovesBadgesPanelAndQueryMarks() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            assertEquals("Net: " + tab.getTabTitle() + "\nThere were no highlights.", ok(registry, "clearHighlights", "{}"));
            String qUid = ids(tab).ofQuery(firstQuery(tab));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}, {\"target\": \"" + qUid + "\"}]}");
            int steps = tab.getUndoManager().undoableCount();

            assertEquals("Net: " + tab.getTabTitle() + "\nCleared 2 highlights.", ok(registry, "clearHighlights", "{}"));
            Highlights h = Highlights.existing(tab);
            assertTrue(h.items().isEmpty());
            assertNull(tab.drawingSurface().getOverlay());
            assertNull(tab.getAgentSidePanel());
            assertNull(h.queryMark(firstQuery(tab)));
            assertEquals(steps, tab.getUndoManager().undoableCount());
        });
    }

    @Test
    void deletedElementLosesItsBadgeAndIsListedAsDeleted() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            String p1 = ids(tab).of(component(tab, "IntroExample").getPlaceByName("P1"));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\", \"note\": \"gone soon\"}, {\"target\": \"P2\"}]}");
            ok(registry, "editNet", "{\"operations\": [{\"op\": \"delete\", \"target\": \"P1\"}]}");

            Highlights h = Highlights.existing(tab);
            assertFalse(h.exists(h.items().get(0)));
            assertEquals("1 · " + p1 + " P1 (deleted) — gone soon", h.panel().entries().get(0));
            assertEquals(new Highlights.Entry(1, "P1", "IntroExample", "gone soon", true), h.entry(h.items().get(0)));
            assertEquals(List.of(2), h.overlay().badges().stream().map(HighlightOverlay.Badge::number).toList());

            tab.getUndoManager().undo();
            assertTrue(h.exists(h.items().get(0)), "undo brings the same place back");
            assertEquals(List.of(1, 2), h.overlay().badges().stream().map(HighlightOverlay.Badge::number).toList());
        });
    }

    @Test
    void aQueryTheUserEditsInTheQueryDialogKeepsItsHighlightAndUid() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "getContext", "{}");
            TAPNQuery old = firstQuery(tab);
            String qUid = ids(tab).ofQuery(old);
            ok(registry, "highlight", "{\"items\": [{\"target\": \"" + qUid + "\", \"note\": \"this one\"}]}");

            // What QueryPane.updateQuery does on the query dialog's OK: a new query object in the old one's place
            TAPNQuery edited = old.copy();
            edited.setName("Edited by the user");
            edited.setActive(old.isActive());
            edited.setUid(old.getUid());
            @SuppressWarnings("unchecked")
            javax.swing.DefaultListModel<TAPNQuery> list = (javax.swing.DefaultListModel<TAPNQuery>) tab.getQueryPane().getJList().getModel();
            list.set(list.indexOf(old), edited);

            Highlights h = Highlights.existing(tab);
            Highlights.Item item = h.items().get(0);
            assertTrue(h.exists(item), "the highlight follows the edited query");
            assertEquals("1 · " + qUid + " \"Edited by the user\" — this one", h.entryText(item));
            assertEquals(new QueryPane.AgentMark("1", List.of()), h.queryMark(edited));
            assertNull(h.queryMark(old));
            assertEquals(qUid, ids(tab).ofQuery(edited), "the agent's id of the query stays the same");

            String context = ok(registry, "getContext", "{}");
            assertTrue(context.contains("changed query " + qUid), context);
            assertFalse(context.contains("deleted query " + qUid) || context.contains("added query"), context);
        });
    }

    @Test
    void theUsersOwnUndoAndRedoReachThePanelWithoutAToolCall() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        int[] before = new int[1];
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}]}");
            ok(registry, "editNet", "{\"operations\": [{\"op\": \"delete\", \"target\": \"P1\"}]}");
            Highlights h = Highlights.existing(tab);
            assertTrue(h.panel().entries().get(0).contains("(deleted)"));
            before[0] = h.panel().rebuilds();
            tab.getUndoManager().undo(); // as the user's Undo does: no tool call, no paint (headless)
        });
        TestTabs.runOnEdt(() -> {
            Highlights h = Highlights.existing(tab);
            assertFalse(h.panel().entries().get(0).contains("(deleted)"), h.panel().entries().toString());
            assertTrue(h.panel().rebuilds() > before[0]);
            tab.getUndoManager().redo();
        });
        TestTabs.runOnEdt(() -> {
            Highlights h = Highlights.existing(tab);
            assertTrue(h.panel().entries().get(0).contains("(deleted)"), h.panel().entries().toString());
        });
    }

    @Test
    void aHighlightFollowsItsUidWhenTheUserUndoesAShare() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            TimedArcPetriNet sender = component(tab, "Sender");
            ok(registry, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"Sender.Sender_A\"}]}");
            ok(registry, "highlight", "{\"items\": [{\"target\": \"Sender_A\"}]}");
            Highlights h = Highlights.existing(tab);
            SharedPlace shared = (SharedPlace) tab.network().getSharedPlaceByName("Sender_A");
            assertSame(shared, h.items().get(0).target());
            tab.getUndoManager().undo(); // as the user's Undo does
        });
        TestTabs.runOnEdt(() -> {
            Highlights h = Highlights.existing(tab);
            TimedArcPetriNet sender = component(tab, "Sender");
            assertSame(sender.getPlaceByName("Sender_A"), h.items().get(0).target(), "the uid is the local place's again");
            assertSame(sender, h.items().get(0).component());
            assertFalse(h.panel().entries().get(0).contains("(deleted)"), h.panel().entries().toString());
            Highlights.Entry entry = h.entry(h.items().get(0));
            assertTrue(entry.changed(), "the note was about the shared place");
            assertEquals("Sender · " + Highlights.CHANGED, entry.detail(), "by its name: no id");
            assertTrue(h.label(h.items().get(0)).endsWith("(" + Highlights.CHANGED + ")"), h.label(h.items().get(0)));
            tab.getUndoManager().redo();
        });
        TestTabs.runOnEdt(() -> {
            Highlights h = Highlights.existing(tab);
            assertSame(tab.network().getSharedPlaceByName("Sender_A"), h.items().get(0).target());
            assertFalse(h.panel().entries().get(0).contains("(deleted)"), h.panel().entries().toString());
            assertFalse(h.entry(h.items().get(0)).changed(), "the highlighted shared place is back");
        });
    }

    @Test
    void aPassageTheQueryNoLongerHasLosesItsBadge() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            TAPNQuery q = tab.queries().iterator().next();
            String qUid = IdSource.forNetwork(tab.network()).ofQuery(q);
            // before the share, the passage is only the tail of the name Sender.Sender_A
            String refusal = refused(registry, "{\"items\": [{\"target\": {\"query\": \"" + qUid + "\", \"text\": \"Sender_A >= 1\"}}]}");
            assertTrue(refusal.contains("as whole names"), refusal);
            ok(registry, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"Sender.Sender_A\"}]}");
            ok(registry, "highlight", "{\"items\": [{\"target\": {\"query\": \"" + qUid + "\", \"text\": \"Sender_A >= 1\"}, \"note\": \"rewritten\"}]}");
            Highlights h = Highlights.existing(tab);
            assertNotNull(h.queryMark(q));
            assertFalse(h.entry(h.items().get(0)).deleted());
            tab.getUndoManager().undo(); // the query reads Sender.Sender_A again
            Highlights.Entry entry = h.entry(h.items().get(0));
            assertTrue(entry.deleted(), "greyed");
            assertEquals("\"" + q.getName() + "\" · query · " + Highlights.PASSAGE_GONE, entry.detail(), "the query by its name");
            assertNull(h.queryMark(q), "no badge on the query");
            tab.getUndoManager().redo();
            assertFalse(h.entry(h.items().get(0)).deleted());
            assertNotNull(h.queryMark(q));
        });
    }

    @Test
    void aSharedPlaceKeepsItsBadgeWhenTheUserUnsharesAndUndoes() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            TimedArcPetriNet sender = component(tab, "Sender");
            Highlights.showComponent(tab, sender);
            ok(registry, "highlight", "{\"items\": [{\"target\": \"MediumC\"}]}");
            Highlights h = Highlights.existing(tab);
            SharedPlace mediumC = (SharedPlace) tab.network().getSharedPlaceByName("MediumC");
            assertSame(mediumC, h.items().get(0).target());
            assertEquals(List.of(1), h.overlay().badges().stream().map(HighlightOverlay.Badge::number).toList());

            // The user unshares MediumC in Sender, as the place editor does, and undoes that: the drawn place stands
            // for another model object each time while the canvas keeps the same number of objects.
            TimedPlaceComponent drawn = (TimedPlaceComponent) tab.currentTemplate().guiModel().getPlaceByName("MediumC");
            Command unshare = new UnsharePlaceCommand(sender, mediumC, new LocalTimedPlace("MediumC_local"), drawn, tab::queries);
            unshare.redo();
            assertEquals(List.of(), h.overlay().badges(), "the local place is not the highlighted shared place");
            assertEquals("shared (not in Sender)", h.entry(h.items().get(0)).detail());
            unshare.undo();
            assertSame(mediumC, drawn.underlyingPlace());
            assertEquals("shared", h.entry(h.items().get(0)).detail());
            assertEquals(List.of(1), h.overlay().badges().stream().map(HighlightOverlay.Badge::number).toList(),
                "the shared place is drawn again and has its badge");
        });
    }

    @Test
    void showsTheFirstItemsComponentAndKeepsBadgesAcrossComponents() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            TimedArcPetriNet sender = component(tab, "Sender");
            TimedArcPetriNet receiver = component(tab, "Receiver");
            Highlights.showComponent(tab, sender);
            assertSame(sender, tab.currentTemplate().model());

            // a replace with nothing on the shown component shows the first item's component
            String answer = ok(registry, "highlight", "{\"items\": [{\"target\": \"Receiver.Receiver_A\"}, {\"target\": \"Receiver\"}]}");
            assertSame(receiver, tab.currentTemplate().model());
            assertTrue(answer.contains("The canvas now shows component " + ids(tab).of(receiver) + " Receiver, where item 1 is."), answer);

            // adding never moves the canvas
            String added = ok(registry, "highlight", "{\"items\": [{\"target\": \"Sender.Sender_A\"}, {\"target\": \"MediumA\"}], "
                + "\"mode\": \"add\"}");
            assertSame(receiver, tab.currentTemplate().model(), "adding keeps the shown component");
            assertFalse(added.contains("The canvas now shows"), added);
            assertTrue(added.contains("Not on the shown component: 3 in " + ids(tab).of(sender) + " Sender; their badges show"), added);

            Highlights h = Highlights.existing(tab);
            // the shared place is drawn in every component that has it
            assertTrue(h.componentsOf(h.items().get(3)).containsAll(List.of(sender, receiver)));
            assertEquals(List.of(1, 2, 4), h.overlay().badges().stream().map(HighlightOverlay.Badge::number).toList());

            Highlights.showComponent(tab, sender);
            assertSame(sender, tab.currentTemplate().model());
            assertSame(h.overlay(), tab.drawingSurface().getOverlay(), "the overlay stays when another component is shown");
            assertEquals(List.of(3, 4), h.overlay().badges().stream().map(HighlightOverlay.Badge::number).toList());
            assertEquals(4, h.items().size());

            // clicking an entry shows its component and selects the element
            h.show(h.items().get(0));
            assertSame(receiver, tab.currentTemplate().model());
            PetriNetObject drawn = tab.currentTemplate().guiModel().getPlaceByName("Receiver_A");
            assertTrue(drawn.isSelected());
        });
    }

    @Test
    void aReplaceWithAnItemOnTheShownComponentKeepsTheCanvas() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            TimedArcPetriNet sender = component(tab, "Sender");
            TimedArcPetriNet receiver = component(tab, "Receiver");
            Highlights.showComponent(tab, sender);

            String answer = ok(registry, "highlight", "{\"items\": [{\"target\": \"Receiver.Receiver_A\"}, "
                + "{\"target\": \"Sender.Sender_A\"}]}");
            assertSame(sender, tab.currentTemplate().model());
            assertFalse(answer.contains("The canvas now shows"), answer);
            assertTrue(answer.contains("Not on the shown component: 1 in " + ids(tab).of(receiver) + " Receiver"), answer);
            assertTrue(registry.get("highlight").description().contains("add never switches it"));
        });
    }

    @Test
    void errorsListTheChoicesAndKeepTheHighlights() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}]}");
            TAPNQuery q = firstQuery(tab);
            String qUid = ids(tab).ofQuery(q);
            String header = "Net: " + tab.getTabTitle() + "\n";

            String unknown = refused(registry, "{\"items\": [{\"target\": \"P2\"}, {\"target\": \"Nope\"}]}");
            assertTrue(unknown.startsWith(header + "Nothing was highlighted. Item 2: There is no element `Nope`. The elements are "), unknown);
            assertTrue(unknown.contains("`P1`") && unknown.contains("The queries are " + qUid + " \"" + q.getName() + "\"."), unknown);

            String passage = refused(registry, "{\"items\": [{\"target\": {\"query\": \"" + qUid + "\", \"text\": \"AG\"}}]}");
            assertEquals(header + "Nothing was highlighted. Item 1: Query " + qUid + " \"" + q.getName() + "\" has no passage `AG`. "
                + "Its text is: " + q.getQuery(), passage);

            String noQuery = refused(registry, "{\"items\": [{\"target\": \"q99\"}]}");
            assertTrue(noQuery.contains("Item 1: ") && noQuery.contains("The queries are " + qUid), noQuery);

            Highlights h = Highlights.existing(tab);
            assertEquals(1, h.items().size(), "a refused call keeps the earlier highlights");
        });
    }

    @Test
    void badgePositionsFollowZoom() {
        assertEquals(new Point(130, 200), HighlightOverlay.elementAnchor(100, 200, 100));
        assertEquals(new Point(260, 400), HighlightOverlay.elementAnchor(100, 200, 200));
        assertEquals(new Point(65, 100), HighlightOverlay.elementAnchor(100, 200, 50));
        int half = HighlightOverlay.BADGE_SIZE / 2;
        assertEquals(new Point(50 - half, -half), HighlightOverlay.arcAnchor(List.of(new Point2D.Double(0, 0), new Point2D.Double(100, 0))));
        // halfway along a bent arc of length 70 is 5 into its second segment
        assertEquals(new Point(5 - half, 30 - half), HighlightOverlay.arcAnchor(List.of(
            new Point2D.Double(0, 0), new Point2D.Double(0, 30), new Point2D.Double(40, 30))));
    }
}
