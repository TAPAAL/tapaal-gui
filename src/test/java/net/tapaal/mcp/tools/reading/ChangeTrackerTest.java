package net.tapaal.mcp.tools.reading;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.model.tapn.Constant;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.TimedPlaceMarkingEditCommand;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** getContext's report of the user's changes, on real tabs edited the way the GUI edits them, headless. */
class ChangeTrackerTest {

    /** Real tabs as a {@link Workspace}; the test opens, closes and selects them. */
    static final class TabsWorkspace implements Workspace {
        final List<PetriNetTab> tabs = new ArrayList<>();
        int selected;

        TabsWorkspace(PetriNetTab... tabs) {
            this.tabs.addAll(List.of(tabs));
        }

        PetriNetTab tab() {
            return tabs.get(selected);
        }

        @Override
        public NetDocument selected() throws ToolException {
            if (tabs.isEmpty()) throw new ToolException(ReadingTools.NO_NET);
            return NetDocument.fromTab(tab());
        }

        @Override
        public IdSource ids(NetDocument doc) {
            return IdSource.forNetwork(doc.network());
        }

        @Override
        public EditorContext context() throws ToolException {
            List<String> names = new ArrayList<>();
            for (PetriNetTab t : tabs) names.add(t.getTabTitle());
            return new EditorContext(names, selected, selected(), null, List.of());
        }

        @Override
        public List<OpenTab> openTabs() {
            List<OpenTab> result = new ArrayList<>();
            for (int i = 0; i < tabs.size(); i++) result.add(new OpenTab(tabs.get(i), NetDocument.fromTab(tabs.get(i)), i == selected));
            return result;
        }
    }

    private final TabsWorkspace ws;
    private final ToolRegistry registry;

    ChangeTrackerTest() throws Exception {
        ws = new TabsWorkspace(TestTabs.load("intro-example.tapn"));
        registry = ToolCatalog.build(ws);
    }

    /** One agent call as the server makes it for an EDT tool: keeping the user's changes, the tool, then the snapshot. */
    private String call(String tool) throws Exception {
        return TestTabs.onEdt(() -> {
            registry.beforeCall().run();
            String text = registry.get(tool).handler().call(Map.of()).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", ""); // its closing guide pointer: ReadingToolsTest
            registry.afterCall().run();
            return text;
        });
    }

    /** The part of getContext's answer after the selection line. */
    private String changes() throws Exception {
        String context = call("getContext");
        return context.substring(context.indexOf('\n', context.indexOf("Selection: ")) + 1);
    }

    private String uid(Object element) {
        return Ids.of(ws.tab().network(), element);
    }

    private static Template template(PetriNetTab tab, String name) {
        for (Template t : tab.allTemplates()) {
            if (t.model().name().equals(name)) return t;
        }
        throw new AssertionError("no component " + name);
    }

    private TimedPlaceComponent place(String name) {
        return (TimedPlaceComponent) template(ws.tab(), "IntroExample").guiModel().getPlaceByName(name);
    }

    private TimedTransitionComponent transition(String name) {
        return (TimedTransitionComponent) template(ws.tab(), "IntroExample").guiModel().getTransitionByName(name);
    }

    @Test
    void firstCallHasNoSectionThenNoChanges() throws Exception {
        assertEquals("", changes());
        assertEquals("No changes by the user since your last call.\n", changes());
        call("getModel");
        assertEquals("No changes by the user since your last call.\n", changes());
    }

    @Test
    void userEditsAreReported() throws Exception {
        changes();
        TAPNQuery query = ws.tab().queries().iterator().next();
        String oldQuery = query.getQuery();
        String expected = TestTabs.onEdt(() -> {
            PetriNetTab tab = ws.tab();
            TimedTransitionComponent t0 = transition("T0");
            String t0Line = "deleted transition " + uid(t0.underlyingTransition()) + " T0 in IntroExample (and 3 arcs)";
            tab.getUndoManager().newEdit();
            tab.guiModelManager.deleteSelection(new ArrayList<>(List.of(t0)));

            TimedPlaceComponent added = tab.guiModelManager.addNewTimedPlace(tab.getModel(), new Point(600, 600)).result;

            TimedPlaceComponent p1 = place("P1");
            var marking = new TimedPlaceMarkingEditCommand(p1, 4);
            marking.redo();
            tab.getUndoManager().addNewEdit(marking);

            for (String name : List.of("P3", "P4")) {
                PetriNetObject p = place(name);
                p.setOriginalX(p.getOriginalX() + 200);
            }
            query.setProperty(TAPAALQueryParser.parse("EG IntroExample.Target <= 2"));
            tab.getUndoManager().addNewEdit(tab.network().addConstant("k", 3));

            return "Changes by the user since your last call:\n"
                + "  added place " + uid(added.underlyingPlace()) + " " + added.getName() + " in IntroExample\n"
                + "  " + t0Line + "\n"
                + "  changed place " + uid(p1.underlyingPlace()) + " P1: tokens 0 → 4\n"
                + "  moved 2 elements\n"
                + "  changed query " + Ids.of(tab.network(), query) + " \"Target Reachable\": " + oldQuery + " → " + query.getQuery() + "\n"
                + "  added constant k = 3\n";
        });
        assertEquals(expected, changes());
        assertEquals("No changes by the user since your last call.\n", changes());
    }

    @Test
    void renameAndConstantChanges() throws Exception {
        TestTabs.runOnEdt(() -> ws.tab().getUndoManager().addNewEdit(ws.tab().network().addConstant("k", 3)));
        changes();
        String expected = TestTabs.onEdt(() -> {
            PetriNetTab tab = ws.tab();
            TimedPlaceComponent target = place("Target");
            target.underlyingPlace().setName("Goal");
            tab.getUndoManager().addNewEdit(tab.network().updateConstant("k", new Constant("k", 5)));
            return "Changes by the user since your last call:\n"
                + "  changed place " + uid(target.underlyingPlace()) + " Goal: name Target → Goal\n"
                + "  changed constant k: 3 → 5\n";
        });
        assertEquals(expected, changes());
        TestTabs.runOnEdt(() -> ws.tab().getUndoManager().addNewEdit(ws.tab().network().removeConstant("k")));
        assertEquals("Changes by the user since your last call:\n  deleted constant k\n", changes());
    }

    @Test
    void componentChanges() throws Exception {
        ws.tabs.set(0, TestTabs.load("alternating-bit-protocol-components.tapn"));
        changes();
        String expected = TestTabs.onEdt(() -> {
            var sender = template(ws.tab(), "Sender").model();
            sender.setActive(false);
            return "Changes by the user since your last call:\n"
                + "  changed component " + uid(sender) + " Sender: active yes → no\n";
        });
        assertEquals(expected, changes());
    }

    @Test
    void theAgentsOwnEditsAreNotReportedButTheUsersUndoOfThemIs() throws Exception {
        changes();
        // An agent edit runs inside a call, so the snapshot after the call already contains it
        String deleted = TestTabs.onEdt(() -> {
            TimedPlaceComponent p = ws.tab().guiModelManager.addNewTimedPlace(ws.tab().getModel(), new Point(600, 600)).result;
            registry.afterCall().run();
            return "deleted place " + uid(p.underlyingPlace()) + " " + p.getName() + " in IntroExample";
        });
        assertEquals("No changes by the user since your last call.\n", changes());

        TestTabs.runOnEdt(() -> ws.tab().getUndoManager().undo());
        assertEquals("Changes by the user since your last call:\n  " + deleted + "\n", changes());
    }

    @Test
    void openedClosedAndSelectedTabs() throws Exception {
        PetriNetTab intro = ws.tab();
        PetriNetTab abp = TestTabs.load("alternating-bit-protocol-components.tapn");
        ws.tabs.add(abp);
        changes();

        PetriNetTab producer = TestTabs.load("producer-consumer.tapn");
        ws.tabs.add(producer);
        ws.selected = 2;
        assertEquals("Changes by the user since your last call:\n"
            + "  opened tab " + producer.getTabTitle() + "\n"
            + "  selected tab changed from " + intro.getTabTitle() + " to " + producer.getTabTitle() + "\n", changes());

        ws.tabs.remove(abp);
        ws.selected = 1;
        assertEquals("Changes by the user since your last call:\n  closed tab " + abp.getTabTitle() + "\n", changes());
    }

    @Test
    void longListsAreCapped() throws Exception {
        changes();
        TestTabs.runOnEdt(() -> {
            for (int i = 0; i < 25; i++) {
                ws.tab().guiModelManager.addNewTimedPlace(ws.tab().getModel(), new Point(100 + 50 * i, 700));
            }
        });
        String changes = changes();
        List<String> lines = changes.lines().toList();
        assertEquals(22, lines.size(), changes);
        assertTrue(lines.get(1).startsWith("  added place "), changes);
        assertEquals("  … and 5 more changes", lines.get(21));
        assertFalse(changes.contains("moved"), changes);
    }

    @Test
    void userEditsBeforeAnotherCallAreStillReported() throws Exception {
        changes();
        String line = TestTabs.onEdt(() -> {
            TimedPlaceComponent added = ws.tab().guiModelManager.addNewTimedPlace(ws.tab().getModel(), new Point(600, 600)).result;
            return "  added place " + uid(added.underlyingPlace()) + " " + added.getName() + " in IntroExample\n";
        });
        call("getModel");
        assertEquals("Changes by the user since your last call:\n" + line, changes());
        assertEquals("No changes by the user since your last call.\n", changes());
    }

    @Test
    void editsInOtherTabsAreCountedAndShownWhenTheTabIsSelected() throws Exception {
        PetriNetTab abp = TestTabs.load("alternating-bit-protocol-components.tapn");
        ws.tabs.add(abp);
        changes();
        TestTabs.runOnEdt(() -> template(abp, "Sender").model().setActive(false));
        String changes = changes();
        assertEquals("Changes by the user since your last call:\n  also changed by the user: tab " + abp.getTabTitle()
            + " (1 change); select a tab to see its changes\n", changes);

        ws.selected = 1;
        String sender = TestTabs.onEdt(() -> Ids.of(abp.network(), template(abp, "Sender").model()));
        assertEquals("Changes by the user since your last call:\n"
            + "  selected tab changed from " + ws.tabs.get(0).getTabTitle() + " to " + abp.getTabTitle() + "\n"
            + "  changed component " + sender + " Sender: active yes → no\n", changes());
    }

    @Test
    void userEditsDuringALongCallOffTheEdtAreKept() throws Exception {
        changes();
        // the server keeps the user's changes after a tool that runs off the EDT, instead of taking a snapshot
        String line = TestTabs.onEdt(() -> {
            TimedPlaceComponent p1 = place("P1");
            var marking = new TimedPlaceMarkingEditCommand(p1, 2);
            marking.redo();
            ws.tab().getUndoManager().addNewEdit(marking);
            registry.beforeCall().run();
            return "  changed place " + uid(p1.underlyingPlace()) + " P1: tokens 0 → 2\n";
        });
        TestTabs.runOnEdt(() -> registry.afterCall().run());
        assertEquals("Changes by the user since your last call:\n" + line, changes());
    }

    @Test
    void eachCollectBuildsOneSnapshotPerTab() throws Exception {
        TabsWorkspace two = new TabsWorkspace(ws.tab(), TestTabs.load("alternating-bit-protocol-components.tapn"));
        ChangeTracker tracker = new ChangeTracker();
        TestTabs.runOnEdt(() -> {
            tracker.collect(two);
            assertEquals(2, tracker.snapshotsBuilt());
            tracker.collect(two);
            assertEquals(4, tracker.snapshotsBuilt(), "the snapshot collect compared with becomes the new baseline");
            tracker.report(two);
            assertEquals(6, tracker.snapshotsBuilt());
        });
    }
}
