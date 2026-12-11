package net.tapaal.mcp.tools.workspace;

import dk.aau.cs.util.NameTransformer;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.reading.ChangeTracker;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** openNet and newNet on real tabs, headless: a workspace that opens and selects tabs like TAPAAL's tab bar. */
class WorkspaceToolsTest {
    private static final File EXAMPLES = new File("src/main/resources/Example nets");

    /** Open tabs and the selected one, as the GUI keeps them. */
    static final class TabsWorkspace implements Workspace {
        final List<PetriNetTab> tabs = new ArrayList<>();
        int selected = -1;
        /** The net of the chat conversation making the calls, or null for calls from no chat conversation. */
        PetriNetTab own;

        @Override
        public PetriNetTab ownTab() {
            return own;
        }

        PetriNetTab tab() {
            return tabs.get(selected);
        }

        @Override
        public NetDocument selected() throws ToolException {
            return NetDocument.fromTab(selectedTab());
        }

        @Override
        public PetriNetTab selectedTab() throws ToolException {
            if (tabs.isEmpty()) throw new ToolException(ReadingTools.NO_NET);
            return tab();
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

        @Override
        public List<PetriNetTab> allTabs() {
            return List.copyOf(tabs);
        }

        @Override
        public void open(PetriNetTab tab, boolean sidePanelsAsPreferred) {
            tabs.add(tab);
            selected = tabs.size() - 1;
        }

        @Override
        public void select(PetriNetTab tab) {
            selected = tabs.indexOf(tab);
        }

        /** As a JTabbedPane: the tab after the closed one is selected, or the last one. */
        @Override
        public void close(PetriNetTab tab) {
            int index = tabs.indexOf(tab);
            tabs.remove(index);
            if (selected > index || selected == tabs.size()) selected--;
        }
    }

    @TempDir
    Path dir;

    private final TabsWorkspace ws = new TabsWorkspace();
    private final ToolRegistry registry = ToolCatalog.build(ws);

    /** One call as the server makes it for an EDT tool outside the reading group: keep the user's changes, run, snapshot. */
    private String call(String tool, Map<String, Object> args) throws Exception {
        return TestTabs.onEdt(() -> {
            registry.beforeCall().run();
            try {
                return registry.get(tool).handler().call(args).text();
            } finally {
                registry.afterCall().run();
            }
        });
    }

    private String refusal(String tool, Map<String, Object> args) {
        return assertThrows(ToolException.class, () -> call(tool, args)).getMessage();
    }

    private Path copyOfExample(String example, String fileName) throws Exception {
        Path file = dir.resolve(fileName);
        Files.copy(new File(EXAMPLES, example).toPath(), file);
        return file;
    }

    @Test
    void bothToolsAreWorkspaceToolsOnTheEdtAndNotUndoSteps() {
        for (String name : List.of("openNet", "newNet", "selectTab")) {
            Tool tool = registry.get(name);
            assertEquals("workspace", tool.group(), name);
            assertEquals(ThreadMark.EDT, tool.mark(), name);
            assertTrue(tool.description().contains("Not an undo step"), name);
        }
        assertEquals("workspace", registry.get("closeTab").group());
        assertEquals(ThreadMark.EDT, registry.get("closeTab").mark());
        assertTrue(registry.get("closeTab").description().contains("never saves"));
        assertTrue(ToolCatalog.instructions().contains("ask the user to save"));
        assertTrue(ToolCatalog.instructions().contains("openNet"));
        assertTrue(ReadingTools.NO_NET.contains("openNet"));
    }

    // --- openNet: examples ------------------------------------------------------------------------------------------

    /** A net the agent opens shows its top left, not the end of a long note (see AnnotationNoteScrollTest). */
    @Test
    void aNetTheAgentOpensShowsItsTopLeft() throws Exception {
        javax.swing.JViewport[] viewport = new javax.swing.JViewport[1];
        TestTabs.runOnEdt(() -> {
            call("openNet", Map.of("example", "intro-example"));
            viewport[0] = (javax.swing.JViewport) ws.tab().drawingSurface().getParent();
            javax.swing.JScrollPane scroller = (javax.swing.JScrollPane) viewport[0].getParent();
            scroller.setSize(800, 600); // laid out before the queued updates run
            scroller.doLayout();
            viewport[0].doLayout();
        });
        TestTabs.runOnEdt(() -> { });
        assertEquals(new java.awt.Point(0, 0), TestTabs.onEdt(() -> viewport[0].getViewPosition()));
    }

    @Test
    void anExampleOpensInANewSelectedTabWithOrWithoutTapn() throws Exception {
        String answer = call("openNet", Map.of("example", "Intro-Example"));
        assertTrue(answer.startsWith("Net: intro-example.tapn\nOpened example net intro-example in a new tab and selected it.\n"
            + "Open tabs: intro-example.tapn (selected)\nType: timed-arc Petri net\n"), answer);
        assertTrue(answer.contains("Components (1):"), answer);
        assertEquals(1, ws.tabs.size());
        assertNull(ws.tab().getFile());

        call("newNet", Map.of());
        String again = call("openNet", Map.of("example", "alternating-bit-protocol-components.tapn"));
        assertTrue(again.startsWith("Net: alternating-bit-protocol-components.tapn\n"), again);
        assertTrue(again.contains("Open tabs: intro-example.tapn, New Petri net 1.tapn, alternating-bit-protocol-components.tapn (selected)"), again);
        assertTrue(again.contains("Violation of Behaviour"), "the queries are listed: " + again);
        assertEquals(2, ws.selected);
    }

    @Test
    void anExampleAlreadyOpenIsSelectedNotOpenedTwice() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        PetriNetTab first = ws.tab();
        call("newNet", Map.of());
        String answer = call("openNet", Map.of("example", "intro-example"));
        assertTrue(answer.startsWith("Net: intro-example.tapn\nExample net intro-example was already open in this tab; selected it"), answer);
        assertEquals(2, ws.tabs.size());
        assertSame(first, ws.tab());
    }

    @Test
    void aMissedExampleNamesTheCloseOnesOrAllOfThem() throws Exception {
        String close = refusal("openNet", Map.of("example", "alternating-bit"));
        assertTrue(close.startsWith("There is no example net \"alternating-bit\". Did you mean alternating-bit-protocol, "
            + "alternating-bit-protocol-components, alternating-bit-protocol-transport?"), close);
        String typo = refusal("openNet", Map.of("example", "philosopers"));
        assertTrue(typo.contains("Did you mean philosophers?"), typo);
        String none = refusal("openNet", Map.of("example", "zzzz"));
        assertTrue(none.contains("The example nets are: ") && none.contains("intro-example") && none.contains("producer-consumer"), none);
        assertTrue(ws.tabs.isEmpty());
    }

    @Test
    void theExampleNamesAreTheShippedFiles() throws Exception {
        List<String> names = WorkspaceTools.exampleNames();
        String[] files = EXAMPLES.list((d, n) -> n.endsWith(".tapn"));
        assertEquals(files.length, names.size());
        assertTrue(names.contains("alternating-bit-protocol-components"));
    }

    @Test
    void exampleOrPathMustBeGivenButNotBoth() {
        assertTrue(refusal("openNet", Map.of()).startsWith("Give either example"));
        assertTrue(refusal("openNet", Map.of("example", "intro-example", "path", "/x.tapn")).startsWith("Give either example"));
    }

    // --- openNet: files ---------------------------------------------------------------------------------------------

    @Test
    void aFileOpensWithItsFileAndIsSelectedWhenOpenedAgain() throws Exception {
        Path file = copyOfExample("producer-consumer.tapn", "pc.tapn");
        String answer = call("openNet", Map.of("path", file.toString()));
        assertTrue(answer.startsWith("Net: pc.tapn\nOpened " + file + " in a new tab and selected it.\n"), answer);
        PetriNetTab tab = ws.tab();
        assertEquals(file.toFile(), tab.getFile());

        call("newNet", Map.of("name", "other"));
        String again = call("openNet", Map.of("path", dir.resolve(".").resolve("pc.tapn").toString()));
        assertTrue(again.startsWith("Net: pc.tapn\nThe file was already open in this tab; selected it"), again);
        assertSame(tab, ws.tab());
        assertEquals(2, ws.tabs.size());
    }

    @Test
    void aFileTheAgentOpensIsMarkedUntilTheUserSavesIt() throws Exception {
        Path file = copyOfExample("producer-consumer.tapn", "pc.tapn");
        call("openNet", Map.of("path", file.toString()));
        PetriNetTab tab = ws.tab();
        assertEquals(file.toFile(), tab.openedByAgentFrom());
        assertEquals("Opened by the AI agent from " + file, tab.tabToolTip());
        assertEquals("pc.tapn", tab.getTabTitle(), "the title stays, since agents select tabs by it");

        TestTabs.runOnEdt(() -> tab.saveNet(file.toFile()));
        assertNull(tab.openedByAgentFrom(), "saved by the user: the mark is gone");
        assertNull(tab.tabToolTip());

        call("newNet", Map.of("name", "mine"));
        assertNull(ws.tab().openedByAgentFrom(), "a new net is not from a file");
        call("openNet", Map.of("example", "intro-example"));
        assertNull(ws.tab().openedByAgentFrom(), "an example has no file to write into");
    }

    @Test
    void anXmlFileOpensAsAnUnsavedTapnWithANote() throws Exception {
        Path file = copyOfExample("intro-example.tapn", "old.xml");
        String answer = call("openNet", Map.of("path", file.toString()));
        assertTrue(answer.startsWith("Net: old.tapn\n"), answer);
        assertTrue(answer.contains("Note: TAPAAL now uses .tapn instead of .xml"), answer);
        assertNull(ws.tab().getFile());
    }

    @Test
    void badPathsAreRefusedWithTheReasonAndOpenNothing() throws Exception {
        assertTrue(refusal("openNet", Map.of("path", "nets/a.tapn")).contains("is not absolute"));
        assertTrue(refusal("openNet", Map.of("path", dir.resolve("missing.tapn").toString())).startsWith("There is no file "));
        assertTrue(refusal("openNet", Map.of("path", dir.toString())).contains("is a folder"));
        Path text = Files.writeString(dir.resolve("notes.txt"), "hello");
        assertTrue(refusal("openNet", Map.of("path", text.toString())).contains("notes.txt is none of these"));
        Path broken = Files.writeString(dir.resolve("broken.tapn"), "<pnml><net id=");
        String parse = refusal("openNet", Map.of("path", broken.toString()));
        assertTrue(parse.startsWith("TAPAAL could not open broken.tapn: "), parse);
        assertFalse(parse.contains("\n"), parse);
        assertTrue(ws.tabs.isEmpty());
    }

    @Test
    void aNetFileReadsNoOtherFileThroughAnEntity() throws Exception {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "TOPSECRET");
        Path net = Files.writeString(dir.resolve("entity.tapn"), "<?xml version=\"1.0\"?>\n"
            + "<!DOCTYPE pnml [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]>\n"
            + "<pnml xmlns=\"http://www.informatik.hu-berlin.de/top/pnml/ptNetb\"><net active=\"true\" id=\"C&x;\" type=\"P/T net\">"
            + "<place id=\"P&x;\" initialMarking=\"0\" invariant=\"&lt; inf\" name=\"P&x;\" nameOffsetX=\"0\" nameOffsetY=\"0\" "
            + "positionX=\"100\" positionY=\"100\"/></net></pnml>");
        String answer;
        try {
            answer = call("openNet", Map.of("path", net.toString()));
            answer += call("getModel", Map.of());
        } catch (ToolException e) {
            answer = e.getMessage();
        }
        assertFalse(answer.contains("TOPSECRET"), answer);
    }

    @Test
    void aNetFileOverTheLimitIsRefused() throws Exception {
        Path big = dir.resolve("big.tapn");
        try (var out = new java.io.RandomAccessFile(big.toFile(), "rw")) {
            out.setLength(WorkspaceTools.MAX_NET_BYTES + 1); // sparse: nothing is written
        }
        assertTrue(refusal("openNet", Map.of("path", big.toString())).contains("is more than the " + WorkspaceTools.MAX_NET_BYTES + " bytes"));
        assertTrue(ws.tabs.isEmpty());
    }

    @Test
    void namesTapaalTransformsAreANoteNotADialog() throws Exception {
        String xml = Files.readString(new File(EXAMPLES, "cpn-packet.tapn").toPath(), StandardCharsets.UTF_8)
            .replace("<variabledecl id=\"pck\"", "<namedsort id=\"extra\" name=\"extra-sort\"><cyclicenumeration>"
                + "<feconstant id=\"e1\" name=\"extra\"/></cyclicenumeration></namedsort><variabledecl id=\"pck\"");
        Path file = Files.writeString(dir.resolve("renamed.tapn"), xml);
        String answer = call("openNet", Map.of("path", file.toString()));
        assertTrue(answer.contains("Note: " + NameTransformer.RENAMED_NOTICE), answer);
        assertTrue(answer.contains("extra_sort"), answer);
    }

    @Test
    void collectedNoticesReplaceTheDialogOnlyInsideTheCall() throws Exception {
        List<String> notices = new ArrayList<>();
        String name = NameTransformer.collectingNotices(notices, () -> new NameTransformer().transform("a-b"));
        assertEquals("a_b", name);
        assertEquals(List.of(NameTransformer.RENAMED_NOTICE), notices);
    }

    // --- newNet -----------------------------------------------------------------------------------------------------

    @Test
    void aNewNetIsTimedByDefaultAndGetsAFreeName() throws Exception {
        String answer = call("newNet", Map.of());
        assertTrue(answer.startsWith("Net: New Petri net 1.tapn\nCreated an empty net in a new tab and selected it; its component is TAPN1.\n"
            + "Open tabs: New Petri net 1.tapn (selected)\nType: timed-arc Petri net\n"), answer);
        call("newNet", Map.of());
        assertEquals("New Petri net 2.tapn", ws.tab().getTabTitle());
        Template only = ws.tab().allTemplates().iterator().next();
        assertTrue(only.model().places().isEmpty());
    }

    @Test
    void theTypeFlagsMakeTheLens() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("name", "cpn");
        args.put("timed", false);
        args.put("colored", true);
        assertTrue(call("newNet", args).contains("Type: colored Petri net\n"));
        assertTrue(call("newNet", Map.of("name", "smc", "stochastic", true)).contains("Type: stochastic timed-arc Petri net\n"));
        String game = call("newNet", Map.of("name", "cgame.tapn", "game", true, "colored", true));
        assertTrue(game.startsWith("Net: cgame.tapn\n"), game);
        assertTrue(game.contains("Note: No engine verifies colored games"), game);
        assertTrue(ws.tab().lens.isGame() && ws.tab().lens.isColored() && ws.tab().lens.isTimed());
    }

    @Test
    void impossibleCombinationsAndTakenNamesAreRefused() throws Exception {
        assertTrue(refusal("newNet", Map.of("timed", false, "stochastic", true)).startsWith("A stochastic net must be timed"));
        assertTrue(refusal("newNet", Map.of("game", true, "stochastic", true)).startsWith("A stochastic net cannot be a game"));
        call("newNet", Map.of("name", "mine"));
        assertEquals("A tab named mine.tapn is already open; choose another name.", refusal("newNet", Map.of("name", "mine.tapn")));
        assertTrue(refusal("newNet", Map.of("name", "a/b")).contains("must not contain"));
        assertEquals(1, ws.tabs.size());
    }

    // --- selectTab and closeTab ------------------------------------------------------------------------------------

    @Test
    void selectTabSelectsByTitleWithOrWithoutTapn() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        call("newNet", Map.of());
        String answer = call("selectTab", Map.of("tab", "intro-example"));
        assertTrue(answer.startsWith("Net: intro-example.tapn\nSelected this tab.\n"
            + "Open tabs: intro-example.tapn (selected), New Petri net 1.tapn\nType: timed-arc Petri net\n"), answer);
        assertEquals(0, ws.selected);
        String again = call("selectTab", Map.of("tab", "INTRO-EXAMPLE.tapn"));
        assertTrue(again.startsWith("Net: intro-example.tapn\nThis tab was already selected.\n"), again);
        call("selectTab", Map.of("tab", "New Petri net 1.tapn"));
        assertEquals(1, ws.selected);
    }

    @Test
    void selectTabNamesTheOpenTabsWhenTheTitleIsUnknown() throws Exception {
        assertEquals(ReadingTools.NO_NET, refusal("selectTab", Map.of("tab", "x")));
        call("openNet", Map.of("example", "intro-example"));
        call("newNet", Map.of());
        assertEquals("There is no open tab \"intro\". Open tabs: intro-example.tapn, New Petri net 1.tapn.",
            refusal("selectTab", Map.of("tab", "intro")));
        assertEquals(1, ws.selected);
    }

    @Test
    void closeTabRefusesUnsavedChangesAndClosesASavedTab() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        call("newNet", Map.of());
        call("editNet", Map.of("operations", List.of(Map.of("op", "addPlace", "name", "Fresh"))));
        PetriNetTab edited = ws.tab();
        assertTrue(edited.getNetChanged(), "an edit marks the net as changed");
        String refused = refusal("closeTab", Map.of());
        assertEquals("Net: New Petri net 1.tapn\nTAPAAL has unsaved changes in New Petri net 1.tapn; ask the user to save or close it. "
            + "You cannot save, and closeTab never discards changes.", refused);
        assertEquals(2, ws.tabs.size());
        assertSame(edited, ws.tab());

        String closed = call("closeTab", Map.of("tab", "intro-example.tapn"));
        assertEquals("Net: intro-example.tapn\nClosed this tab; nothing was saved or written to disk.\n"
            + "Open tabs: New Petri net 1.tapn (selected)\n", closed);
        assertEquals(List.of(edited), ws.tabs);

        edited.setNetChanged(false); // as after the user saved it
        assertEquals("Net: New Petri net 1.tapn\nClosed this tab; nothing was saved or written to disk.\nNo tab is open now.\n",
            call("closeTab", Map.of()));
        assertTrue(ws.tabs.isEmpty());
        assertEquals(ReadingTools.NO_NET, refusal("closeTab", Map.of()));
    }

    @Test
    void closeTabRefusesATabWhoseChatConversationIsNotSaved() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        PetriNetTab chatted = ws.tab();
        assertFalse(chatted.getNetChanged(), "the net itself is unchanged");
        var before = PetriNetTab.agentConversationNotSaved;
        PetriNetTab.agentConversationNotSaved = tab -> tab == chatted; // as AgentChat answers for a conversation not saved
        try {
            String refused = refusal("closeTab", Map.of("tab", "intro-example.tapn"));
            assertEquals("Net: intro-example.tapn\nThe chat conversation of intro-example.tapn is not saved, and closing the tab "
                + "would end it; ask the user to close the tab, and TAPAAL asks them whether to keep it. closeTab never discards "
                + "a conversation.", refused);
            assertEquals(List.of(chatted), ws.tabs, "the tab stays open");
        } finally {
            PetriNetTab.agentConversationNotSaved = before;
        }
        // with the conversation saved (or none), the unchanged tab closes as before
        assertTrue(call("closeTab", Map.of("tab", "intro-example.tapn")).contains("Closed this tab"));
        assertTrue(ws.tabs.isEmpty());
    }

    @Test
    void closeTabNamesTheOpenTabsWhenTheTitleIsUnknown() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        assertEquals("There is no open tab \"nope\". Open tabs: intro-example.tapn.", refusal("closeTab", Map.of("tab", "nope")));
        assertEquals(1, ws.tabs.size());
    }

    // --- change tracking --------------------------------------------------------------------------------------------

    @Test
    void theAgentsNewTabIsNotReportedAsTheUsersChange() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        call("newNet", Map.of());
        String context = call("getContext", Map.of());
        assertFalse(context.contains("opened tab"), context);
        assertFalse(context.contains("selected tab changed"), context);
        assertTrue(context.contains("Open tabs: intro-example.tapn, New Petri net 1.tapn (selected)"), context);

        ws.select(ws.tabs.get(0)); // the user selects the example again
        String after = call("getContext", Map.of());
        assertTrue(after.contains(ChangeTracker.CHANGES) && after.contains("selected tab changed from New Petri net 1.tapn to intro-example.tapn"), after);
    }

    @Test
    void aChatConversationHandsTheNewNetOverToItsConversation() throws Exception {
        call("openNet", Map.of("example", "intro-example"));
        ws.own = ws.tab(); // the calls come from intro-example's chat conversation
        List<String> handed = new ArrayList<>();
        var before = net.tapaal.mcp.ui.ConversationTabs.handOver;
        try {
            net.tapaal.mcp.ui.ConversationTabs.handOver = (tab, from, text) -> handed.add(tab.getTabTitle() + " | " + from + " | " + text);
            String answer = call("newNet", Map.of("name", "scalable", "timed", false, "colored", true,
                "handover", " Build the colored net: ... "));
            assertEquals(List.of("scalable.tapn | intro-example.tapn | Build the colored net: ..."), handed);
            assertTrue(answer.contains("scalable.tapn was opened in a new tab, which is now shown; its own conversation has started "
                + "on your handover and does that work there. You keep working on intro-example.tapn"), answer);

            String without = call("newNet", Map.of("name", "plain"));
            assertTrue(without.contains("Its conversation has not started, and nothing of yours reaches it: to have work done "
                + "there, call handOver with this tab and the whole task."), without);
            assertEquals(1, handed.size(), "no handover, nothing started");
            // the agent forgot handover (or knew the tools from before it existed): handOver afterwards
            String later = call("handOver", Map.of("tab", "plain", "task", "Build it now"));
            assertEquals("plain.tapn | intro-example.tapn | Build it now", handed.get(1));
            assertTrue(later.startsWith("plain.tapn's own conversation has started on your task"), later);
            assertTrue(refusal("handOver", Map.of("tab", "intro-example", "task", "x")).contains("is your own net"));

            net.tapaal.mcp.ui.ConversationTabs.handOver = (tab, from, text) -> false;
            String failed = call("convertNet", Map.of("timed", false, "handover", "Add the queries"));
            assertTrue(failed.contains("TAPAAL could not start its conversation with your handover; give the user the task"), failed);

            net.tapaal.mcp.ui.ConversationTabs.handOver = (tab, from, text) -> false;
            assertTrue(refusal("handOver", Map.of("tab", "plain", "task", "again")).contains("has begun already"));
            ws.own = null; // a terminal agent or another MCP client: it works on the new net itself
            assertTrue(refusal("handOver", Map.of("tab", "plain", "task", "x")).contains("only for TAPAAL's chat"));
            String elsewhere = call("newNet", Map.of("name", "mine", "handover", "Build it"));
            assertTrue(elsewhere.contains("(No handover was needed: you work on the new net yourself.)"), elsewhere);
            assertTrue(refusal("newNet", Map.of("name", "bad", "handover", 3)).contains("handover must be text"));
        } finally {
            net.tapaal.mcp.ui.ConversationTabs.handOver = before;
        }
    }
}
