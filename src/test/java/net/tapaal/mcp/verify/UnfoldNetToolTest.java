package net.tapaal.mcp.verify;

import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * unfoldNet on real tabs, headless: refusals without an engine, and (tag "engine") unfoldings with the real engines,
 * found as in {@link VerifyingToolsTest}. Every test checks that no dialog was shown and no exception escaped.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class UnfoldNetToolTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    /** Open tabs and the selected one, as TAPAAL's tab bar keeps them. */
    private static final class Tabs implements Workspace {
        final List<PetriNetTab> tabs = new ArrayList<>();
        int selected = -1;
        /** In a chat conversation's call: its net, or a closed net when {@link #ownClosed}. */
        PetriNetTab own;
        boolean ownClosed;

        @Override
        public PetriNetTab ownTab() throws ToolException {
            if (net.tapaal.mcp.tools.OnEdt.conversation() == null) return null;
            if (ownClosed) throw new ToolException("The net of this conversation was closed.");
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
            // a chat conversation's calls act on its own net, as GuiWorkspace binds them
            if (net.tapaal.mcp.tools.OnEdt.conversation() != null && own != null && !ownClosed) return own;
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

        @Override
        public void close(PetriNetTab tab) {
            int index = tabs.indexOf(tab);
            tabs.remove(index);
            if (selected > index || selected == tabs.size()) selected--;
        }
    }

    private final Tabs ws = new Tabs();
    private final ToolRegistry registry = ToolCatalog.build(ws);

    private final List<File> filesBefore = new ArrayList<>();

    @BeforeEach
    void catchUncaught() throws Exception {
        stopActiveRun(); // a run of another test class must not block these tests
        filesBefore.addAll(unfoldFiles());
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogs() throws Exception {
        stopActiveRun(); // a failed test must not block the next one
        TestTabs.runOnEdt(() -> { }); // let queued EDT work (indicator) run
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

    private static void stopActiveRun() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    /** One call as the server makes it: an EDT tool with the hooks in one EDT task, an ENGINE tool on this thread. */
    private String call(String tool, Object... keyValues) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) args.put((String) keyValues[i], keyValues[i + 1]);
        var t = registry.get(tool);
        if (t.mark() == ThreadMark.EDT) {
            return TestTabs.onEdt(() -> {
                registry.beforeCall().run();
                try {
                    return t.handler().call(args).text();
                } finally {
                    registry.afterCall().run();
                }
            });
        }
        TestTabs.runOnEdt(() -> registry.beforeCall().run());
        try {
            ToolResult result = t.handler().call(args);
            assertFalse(result.text().contains("HeadlessException"), result.text());
            return result.text();
        } finally {
            TestTabs.runOnEdt(() -> registry.beforeCall().run()); // as the server after a verifying tool
        }
    }

    private String refusal(String tool, Object... keyValues) {
        return assertThrows(ToolException.class, () -> call(tool, keyValues)).getMessage();
    }

    private PetriNetTab open(String example) throws Exception {
        PetriNetTab tab = TestTabs.load(example);
        TestTabs.runOnEdt(() -> ws.open(tab, false));
        return tab;
    }

    private static String runId(String answer) {
        var m = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(answer);
        assertTrue(m.find(), answer);
        return m.group(1);
    }

    /** Temporary files of agent unfoldings in the temporary folder that were not there when the test started. */
    private List<File> unfoldFiles() {
        File[] left = new File(System.getProperty("java.io.tmpdir")).listFiles(f -> f.getName().startsWith("agent-unfold-"));
        List<File> files = new ArrayList<>(left == null ? List.of() : List.of(left));
        files.removeAll(filesBefore);
        return files;
    }

    /** Engine processes started by this JVM that are still alive; one whose command cannot be read counts as one. */
    private static List<ProcessHandle> engineProcesses() {
        return ProcessHandle.current().descendants()
            .filter(ProcessHandle::isAlive)
            .filter(p -> {
                try {
                    return p.info().command().map(c -> c.contains("verify")).orElse(false);
                } catch (RuntimeException e) { // e.g. a process that is just ending
                    return p.isAlive();
                }
            })
            .toList();
    }

    // ---- without an engine ----

    @Test
    void unfoldNetIsAVerifyingToolOnTheEngineThread() {
        var tool = registry.get("unfoldNet");
        assertEquals(VerifyingTools.GROUP, tool.group());
        assertEquals(ThreadMark.ENGINE, tool.mark());
        for (String option : List.of("partitioning", "colorFixpoint", "symmetricVars", "waitSeconds")) {
            assertTrue(tool.inputSchemaJson().contains("\"" + option + "\""), option);
        }
        assertTrue(ToolCatalog.instructions().contains("unfoldNet"));
    }

    @Test
    void anUncoloredNetIsRefused() throws Exception {
        PetriNetTab tab = open("intro-example.tapn");
        String before = TestTabs.onEdt(() -> TestTabs.snapshot(tab));
        assertEquals("Net: intro-example.tapn\nThe net is not colored, so there is nothing to unfold; TAPAAL unfolds colored nets only.",
            refusal("unfoldNet"));
        assertEquals(1, ws.tabs.size());
        assertEquals(before, TestTabs.onEdt(() -> TestTabs.snapshot(tab)));
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void aNetInSimulationIsRefused() throws Exception {
        open("referendum-colored.tapn");
        PetriNetTab tab = ws.tab();
        // simulation mode as the user enters it, without the engine startSimulation needs for a colored net (CI has none)
        TestTabs.runOnEdt(tab::toggleAnimationMode);
        try {
            assertTrue(TestTabs.onEdt(tab::isInAnimationMode));
            String refused = refusal("unfoldNet");
            assertTrue(refused.startsWith("Net: referendum-colored.tapn\n"), refused);
            assertTrue(refused.contains("simulation"), refused);
            assertEquals(1, ws.tabs.size());
            assertTrue(VerificationRunner.active().isEmpty(), "no run started");
        } finally {
            TestTabs.runOnEdt(() -> {
                if (tab.isInAnimationMode()) tab.toggleAnimationMode();
            });
        }
    }

    @Test
    void anOptionThatIsNotABooleanIsRefused() throws Exception {
        open("referendum-colored.tapn");
        assertEquals("partitioning must be true or false.", refusal("unfoldNet", "partitioning", "yes"));
        assertEquals("symmetricVars must be true or false.", refusal("unfoldNet", "symmetricVars", 1L));
        assertEquals(1, ws.tabs.size());
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void aMissingEngineIsAnErrorWithoutDialogAndOpensNoTab() throws Exception {
        java.lang.reflect.Field path = dk.aau.cs.verification.VerifyTAPN.VerifyPN.class.getDeclaredField("verifypnpath");
        path.setAccessible(true);
        Object saved = path.get(null);
        String savedPref = net.tapaal.Preferences.getInstance().getVerifypnLocation();
        try {
            path.set(null, "");
            net.tapaal.Preferences.getInstance().setVerifypnLocation("/nonexistent/verifypn");
            PetriNetTab tab = open("referendum-colored.tapn");
            String answer = call("unfoldNet", "waitSeconds", 30L);
            assertTrue(answer.startsWith("Net: referendum-colored.tapn\nRun r"), answer);
            assertTrue(answer.endsWith(": error: verifypn is not set up in TAPAAL; ask the user to set its path in Tools > Engine selection.\n"), answer);
            assertEquals(List.of(tab), ws.tabs, "no tab opened");
            assertEquals(List.of(), unfoldFiles());
            assertFalse(VerificationRunner.isRunningOn(tab));
        } finally {
            path.set(null, saved);
            net.tapaal.Preferences.getInstance().setVerifypnLocation(savedPref);
        }
    }

    @Test
    void aTabAnAgentToolOpenedBetweenCallsIsNotReportedAsTheUsers() throws Exception {
        open("intro-example.tapn");
        call("getContext"); // the baseline
        PetriNetTab made = TestTabs.load("referendum-colored.tapn");
        TestTabs.runOnEdt(() -> {
            net.tapaal.mcp.tools.workspace.AgentTabs.add(made);
            ws.open(made, false); // as an unfolding run does when it ends
        });
        String context = call("getContext");
        assertFalse(context.contains("opened tab"), context);
        assertFalse(context.contains("selected tab changed"), context);

        PetriNetTab users = TestTabs.load("philosophers.tapn");
        TestTabs.runOnEdt(() -> ws.open(users, false));
        String later = call("getContext");
        assertTrue(later.contains("opened tab philosophers.tapn"), later);
    }

    // ---- with the engines ----

    @Test
    @Tag("engine")
    void anUntimedColoredNetUnfoldsIntoANewUnsavedTab() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab original = open("referendum-colored.tapn");
        String before = TestTabs.onEdt(() -> TestTabs.snapshot(original));
        call("getContext"); // the baseline of the user's changes

        String answer = call("unfoldNet", "waitSeconds", 55L);
        assertEquals(2, ws.tabs.size(), answer);
        PetriNetTab unfolded = ws.tab();
        assertNotSame(original, unfolded);
        assertTrue(answer.startsWith("Net: referendum-colored-unfolded.tapn\nRun r"), answer);
        assertTrue(answer.contains(": unfolding referendum-colored.tapn with verifypn (partitioning: on, color fixpoint: on, "
            + "symmetric variables: on): finished in "), answer);
        assertTrue(answer.contains("the unfolded net is in this new tab, which is selected. The tab referendum-colored.tapn is unchanged. "
            + "The new tab is not saved;"), answer);
        assertTrue(answer.contains("Open tabs: referendum-colored.tapn, referendum-colored-unfolded.tapn (selected)"), answer);
        assertTrue(answer.contains("As in TAPAAL's own unfold, the 2 queries of referendum-colored.tapn are not copied to the new "
            + "tab; add them with editQueries if they are needed there."), answer);
        assertTrue(answer.contains("Type: Petri net\n"), answer);
        assertTrue(answer.contains("No problems.") || answer.contains("Problems ("), answer);
        assertFalse(unfolded.lens.isColored());
        assertFalse(unfolded.lens.isTimed());
        assertFalse(unfolded.allTemplates().iterator().next().model().places().isEmpty());

        assertEquals(before, TestTabs.onEdt(() -> TestTabs.snapshot(original)), "the original net is unchanged");
        assertFalse(original.getNetChanged());
        assertTrue(unfolded.getNetChanged(), "the unfolded net is unsaved");
        assertNull(unfolded.getFile());
        assertEquals(List.of(), unfoldFiles(), "the engine's files are removed");
        assertEquals(List.of(), engineProcesses());
        assertFalse(VerificationRunner.isRunningOn(original));

        // the agent opened the tab, so getContext does not report it as the user's
        String context = call("getContext");
        assertFalse(context.contains("opened tab"), context);
        assertFalse(context.contains("selected tab changed"), context);

        // getVerificationResults answers the same for the finished run
        String again = call("getVerificationResults", "runId", runId(answer), "waitSeconds", 0L);
        assertTrue(again.startsWith("Net: referendum-colored-unfolded.tapn\nRun " + runId(answer) + ": unfolding"), again);

        // the agent may close the untouched tab
        String closed = call("closeTab");
        assertTrue(closed.contains("Closed this tab; nothing was saved"), closed);
        assertEquals(List.of(original), ws.tabs);
        String gone = call("getVerificationResults", "runId", runId(answer), "waitSeconds", 0L);
        assertTrue(gone.contains("finished; its tab referendum-colored-unfolded.tapn has been closed since."), gone);
    }

    @Test
    @Tag("engine")
    void inAChatConversationTheAnswerSaysTheUnfoldedTabHasItsOwnConversation() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab original = open("referendum-colored.tapn");
        ws.own = original;
        String answer = net.tapaal.mcp.tools.OnEdt.inConversation("UnfoldTestConversation0001",
            () -> call("unfoldNet", "waitSeconds", 55L));
        assertEquals(2, ws.tabs.size(), answer);
        assertSame(ws.tabs.get(1), ws.tab(), "selected, as TAPAAL does");
        assertTrue(answer.contains("finished in "), answer);
        assertTrue(answer.contains(". referendum-colored-unfolded.tapn was opened in a new tab, which is now shown with its own "
            + "conversation; you keep working on referendum-colored.tapn; your answer stays in referendum-colored.tapn's chat. The tab "
            + "referendum-colored.tapn is unchanged. The new tab is not saved; only the user can save it."), answer);
        assertFalse(answer.contains("closeTab"), "not available in the chat: " + answer);
        assertFalse(answer.contains("the unfolded net is in"), answer);
    }

    @Test
    @Tag("engine")
    void anUnfoldingWhoseConversationEndedOpensItsTabAsForTheTerminalAgent() throws Exception {
        VerifyingToolsTest.useEngines();
        open("referendum-colored.tapn");
        ws.ownClosed = true; // the conversation's net closed while the engine ran
        ToolException ended = assertThrows(ToolException.class, () -> net.tapaal.mcp.tools.OnEdt.inConversation(
            "UnfoldTestConversation0002", () -> call("unfoldNet", "waitSeconds", 55L)));
        assertTrue(ended.getMessage().contains("The net of this conversation was closed."), "its answer has no net to go to");
        assertEquals(2, ws.tabs.size(), "the unfolded tab opened all the same");
        assertSame(ws.tabs.get(1), ws.tab(), "selected, as for the terminal agent");
    }

    @Test
    @Tag("engine")
    void aChatConversationSeesOnlyTheRunsOfItsOwnNet() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab other = open("intro-example.tapn");
        String answer = call("verifyQueries", "waitSeconds", 55L); // the terminal agent verifies the net shown
        String run = runId(answer);
        PetriNetTab own = open("producer-consumer.tapn");
        ws.own = own;
        String key = "RunsTestConversation0001";
        String refused = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> refusal("getVerificationResults", "runId", run));
        assertTrue(refused.contains("Run " + run + " verified another net (intro-example.tapn); in TAPAAL's chat you work only on "
            + "producer-consumer.tapn and its runs."), refused);
        String latest = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> refusal("getVerificationResults"));
        assertTrue(latest.contains("No verification has been run on producer-consumer.tapn yet"), "not the other net's latest run: " + latest);
        String stop = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> refusal("stopVerification", "runId", run));
        assertTrue(stop.contains("verified another net"), stop);
        String none = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> refusal("stopVerification"));
        assertTrue(none.contains("No verification is running on producer-consumer.tapn."), none);
        assertTrue(call("getVerificationResults", "runId", run, "waitSeconds", 0L).contains("Run " + run), "the terminal agent still may");
        assertNotNull(other);
    }

    /** As TAPAAL's RunVerification: a trace on the unfolded net opens with the unfolded net in a new tab, in its simulator. */
    @Test
    @Tag("engine")
    void aTraceOnTheUnfoldedNetOpensWithTheUnfoldedNetInANewTab() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab original = open("cpn-packet.tapn");
        String q = TestTabs.onEdt(() -> {
            net.tapaal.gui.petrinet.verification.TAPNQuery first = original.queries().iterator().next();
            first.setTraceOption(net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption.SOME);
            first.setTraceInOriginalNet(false); // traceNet unfolded
            return net.tapaal.mcp.model.Ids.of(original.network(), first);
        });
        ws.own = original;
        String key = "UnfoldedTraceConversation1";
        String verified = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> call("verifyQueries", "queries", List.of(q), "waitSeconds", 55L));
        for (int i = 0; i < 10 && verified.contains("still running"); i++) {
            verified = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> call("getVerificationResults", "waitSeconds", 30L));
        }
        assertTrue(verified.contains("trace available on the unfolded net (getTrace " + q + "; startSimulation trace " + q), verified);

        String answer = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> call("startSimulation", "trace", q));
        assertEquals(2, ws.tabs.size(), answer);
        PetriNetTab unfolded = ws.tab();
        assertNotSame(original, unfolded, "the new tab is selected");
        try {
            assertTrue(TestTabs.onEdt(unfolded::isInAnimationMode), "in simulation mode with the trace");
            int steps = TestTabs.onEdt(() -> unfolded.getAnimator().getActionHistory().size());
            assertTrue(steps > 0, answer);
            assertTrue(answer.startsWith("Net: cpn-packet.tapn\nThe trace of " + q), answer);
            assertTrue(answer.contains("so TAPAAL opened the unfolded net in a new tab, " + unfolded.getTabTitle() + ", with the trace "
                + "loaded in its simulator (" + steps + (steps == 1 ? " step)" : " steps)")), answer);
            assertTrue(answer.contains("that tab is now shown and has its own conversation; you keep working on cpn-packet.tapn"), answer);
            assertTrue(answer.contains("setQueryOptions"), "the alternative: " + answer);
            assertFalse(TestTabs.onEdt(original::isInAnimationMode), "the calling conversation's net stays in the editor");
            String again = net.tapaal.mcp.tools.OnEdt.inConversation(key, () -> refusal("startSimulation", "trace", q));
            assertTrue(again.contains("is open already, in tab " + unfolded.getTabTitle()), again);
        } finally {
            TestTabs.runOnEdt(() -> {
                if (unfolded.isInAnimationMode()) unfolded.toggleAnimationMode();
            });
        }
    }

    @Test
    @Tag("engine")
    void aTimedColoredNetUnfoldsWithVerifydtapn() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab original = open("cpn-packet.tapn");
        String before = TestTabs.onEdt(() -> TestTabs.snapshot(original));
        String answer = call("unfoldNet", "waitSeconds", 55L);
        assertTrue(answer.startsWith("Net: cpn-packet-unfolded.tapn\n"), answer);
        assertTrue(answer.contains(": unfolding cpn-packet.tapn with verifydtapn: finished in "), answer);
        assertTrue(ws.tab().lens.isTimed());
        assertFalse(ws.tab().lens.isColored());
        assertEquals(before, TestTabs.onEdt(() -> TestTabs.snapshot(original)));
        assertEquals(List.of(), unfoldFiles());
    }

    @Test
    @Tag("engine")
    void stopVerificationAnswersTruthfullyWhetherTheUnfoldingHadFinished() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab original = open("referendum-colored.tapn");
        // stopped at once: either it was stopped and opened no tab, or it had opened its tab and nothing was stopped
        for (int i = 0; i < 5; i++) {
            String id = runId(call("unfoldNet", "waitSeconds", 0L));
            String stopped = call("stopVerification", "runId", id);
            if (stopped.contains("Run " + id + " had already finished; nothing was stopped.")) {
                assertEquals(2, ws.tabs.size(), stopped);
                assertTrue(stopped.startsWith("Net: referendum-colored-unfolded.tapn\n"), stopped);
                assertTrue(stopped.contains(": finished in "), stopped);
                call("closeTab");
            } else {
                assertTrue(stopped.contains("Stopped run " + id + "."), stopped);
                assertTrue(stopped.contains(": stopped; no tab was opened."), stopped);
                assertEquals(1, ws.tabs.size(), stopped);
            }
            assertEquals(List.of(original), ws.tabs);
            assertEquals(List.of(), unfoldFiles(), "the engine's files are removed");
        }
        // after the run has ended
        String id = runId(call("unfoldNet", "waitSeconds", 55L));
        String late = call("stopVerification", "runId", id);
        assertTrue(late.startsWith("Net: referendum-colored-unfolded.tapn\nRun " + id + " had already finished; nothing was stopped.\n"), late);
        assertEquals(2, ws.tabs.size());
    }

    @Test
    @Tag("engine")
    void aChangedUnfoldedTabCannotBeClosedByTheAgent() throws Exception {
        VerifyingToolsTest.useEngines();
        open("referendum-colored.tapn");
        call("unfoldNet", "waitSeconds", 55L);
        PetriNetTab unfolded = ws.tab();
        call("editNet", "operations", List.of(Map.of("op", "addPlace", "name", "Extra")));
        assertTrue(refusal("closeTab").contains("TAPAAL has unsaved changes in referendum-colored-unfolded.tapn"));
        assertTrue(ws.tabs.contains(unfolded));
    }

    /**
     * An untimed colored net that the engine unfolds slowly when partitioning, the color fixpoint and symmetric variables
     * are off: referendum-colored with {@code n} voters, whose transition yes has the guard a != b on two more variables,
     * so it has {@code n}^3 bindings.
     */
    private PetriNetTab slowNet(int n) throws Exception {
        String xml = Files.readString(new File("src/main/resources/Example nets/referendum-colored.tapn").toPath());
        int from = xml.indexOf("<cyclicenumeration>");
        int to = xml.indexOf("</cyclicenumeration>") + "</cyclicenumeration>".length();
        xml = xml.substring(0, from) + "<finiteintrange end=\"" + n + "\" start=\"1\"/>" + xml.substring(to);
        StringBuilder variables = new StringBuilder();
        for (String name : List.of("a", "b")) {
            variables.append("<variabledecl id=\"").append(name).append("\" name=\"").append(name).append("\"><usersort declaration=\"Voters\"/></variabledecl>");
        }
        int decl = xml.indexOf("<variabledecl id=\"v\"");
        xml = xml.substring(0, decl) + variables + xml.substring(decl);
        String yes = "<transition angle=\"0\" displayName=\"true\" id=\"yes\"";
        int at = xml.indexOf(yes);
        int end = xml.indexOf("/>", at);
        xml = xml.substring(0, end) + "><condition><text>a !eq b</text><structure><inequality><subterm><variable refvariable=\"a\"/></subterm>"
            + "<subterm><variable refvariable=\"b\"/></subterm></inequality></structure></condition></transition>" + xml.substring(end + 2);
        File file = File.createTempFile("slow-unfold", ".tapn");
        file.deleteOnExit();
        Files.writeString(file.toPath(), xml);
        PetriNetTab tab = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromFile(file));
        TestTabs.runOnEdt(() -> ws.open(tab, false));
        return tab;
    }

    @Test
    @Tag("engine")
    void aSecondRunIsRefusedAndStopVerificationStopsTheUnfoldingWithoutATab() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = slowNet(1000);
        String first = call("unfoldNet", "partitioning", false, "colorFixpoint", false, "symmetricVars", false, "waitSeconds", 3L);
        assertTrue(first.contains(": still running.\nCall getVerificationResults "), first);
        String id = runId(first);
        assertTrue(VerificationRunner.isRunningOn(tab));
        ToolException edit = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> EditTransaction.run(tab, tx -> tx.changed("nothing"))));
        assertTrue(edit.getMessage().endsWith(EditTransaction.VERIFYING), edit.getMessage());
        // only one agent run goes at a time
        String busy = refusal("unfoldNet");
        assertTrue(busy.startsWith("Net: " + tab.getTabTitle() + "\nRun " + id + " is still unfolding " + tab.getTabTitle()
            + "; only one agent run goes at a time."), busy);
        assertTrue(refusal("verifyQueries").contains("Run " + id + " is still unfolding"));
        assertTrue(call("getVerificationResults", "waitSeconds", 0L).contains(": still running."));

        String stopped = call("stopVerification");
        assertTrue(stopped.contains("Stopped run " + id + "."), stopped);
        assertTrue(stopped.contains("Run " + id + ": unfolding "), stopped);
        assertTrue(stopped.contains(": stopped; no tab was opened."), stopped);
        assertEquals(1, ws.tabs.size(), "no tab opened");
        long deadline = System.currentTimeMillis() + 5_000;
        while (!engineProcesses().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(List.of(), engineProcesses(), "the engine process is killed");
        assertEquals(List.of(), unfoldFiles(), "the engine's files are removed");
        assertFalse(VerificationRunner.isRunningOn(tab));
    }
}
