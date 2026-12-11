package net.tapaal.mcp.verify;

import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.simulate.SimulatingTools;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.verifying.GetTraceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * analyzeWorkflow on real tabs, headless: answers and refusals that need no engine, and (tag "engine") analyses of the
 * shipped workflow examples with the real engines, found as in {@link VerifyingToolsTest}. Every test checks that no
 * dialog was shown and no exception escaped, and that the net, its queries and its extra-tokens setting are as they were.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class AnalyzeWorkflowToolTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    private PetriNetTab tab;
    private String savedBefore;
    private final Map<String, Tool> tools = new HashMap<>();

    @BeforeEach
    void catchUncaught() throws Exception {
        stopActiveRun(); // a run of another test class must not block these tests
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogsAndTheNetUnchanged() throws Exception {
        stopActiveRun();
        TestTabs.runOnEdt(() -> { }); // let queued EDT work (indicator) run
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
        if (tab != null) {
            assertEquals(savedBefore, saved(tab), "the net and its queries are unchanged");
            assertFalse(tab.getNetChanged());
        }
    }

    private static void stopActiveRun() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    /** The snapshot and the saved form (with the queries), and the net's own number of extra tokens. */
    private static String saved(PetriNetTab tab) throws Exception {
        return TestTabs.onEdt(() -> TestTabs.snapshot(tab) + NetDocument.fromTab(tab).toXml() + " bound=" + tab.network().getDefaultBound());
    }

    private void open(String example) throws Exception {
        tab = TestTabs.load(example);
        useTab();
    }

    /** A tab with a net that is not in the examples, from its saved form. */
    private void openNet(String name, String places, String transitions, String arcs) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n"
            + "<pnml xmlns=\"http://www.informatik.hu-berlin.de/top/pnml/ptNetb\">\n<net active=\"true\" id=\"W\" type=\"P/T net\">\n"
            + places + transitions + arcs + "</net>\n<k-bound bound=\"3\"/>\n<feature isGame=\"false\" isTimed=\"true\" isColored=\"false\"/>\n</pnml>\n";
        tab = TestTabs.onEdt(() -> PetriNetTab.createNewTabQuietly(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
            name, true, new ArrayList<>()));
        useTab();
    }

    private static String place(String name, int tokens, int x) {
        return "<place displayName=\"true\" id=\"" + name + "\" initialMarking=\"" + tokens + "\" invariant=\"&lt; inf\" name=\"" + name
            + "\" nameOffsetX=\"0\" nameOffsetY=\"0\" positionX=\"" + x + "\" positionY=\"100\"/>\n";
    }

    private static String transition(String name, int x) {
        return "<transition angle=\"0\" displayName=\"true\" id=\"" + name + "\" infiniteServer=\"false\" name=\"" + name
            + "\" nameOffsetX=\"0\" nameOffsetY=\"0\" player=\"0\" positionX=\"" + x + "\" positionY=\"200\" priority=\"0\" urgent=\"false\"/>\n";
    }

    private static String arc(String source, String target, boolean in) {
        return "<arc id=\"" + source + " to " + target + "\" inscription=\"" + (in ? "[0,inf)" : "1") + "\" nameOffsetX=\"0\" nameOffsetY=\"0\" source=\""
            + source + "\" target=\"" + target + "\" type=\"" + (in ? "timed" : "normal") + "\" weight=\"1\"/>\n";
    }

    private void useTab() throws Exception {
        savedBefore = saved(tab);
        var workspace = TestTabs.workspace(tab);
        VerificationRunner runner = new VerificationRunner(workspace);
        for (Tool t : VerifyingTools.all(workspace, runner)) tools.put(t.name(), t);
        Tool getTrace = GetTraceTool.tool(workspace, () -> runner);
        tools.put(getTrace.name(), getTrace);
        for (Tool t : SimulatingTools.all(workspace, () -> runner)) tools.put(t.name(), t);
    }

    private String call(String tool, Object... keyValues) throws ToolException {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) args.put((String) keyValues[i], keyValues[i + 1]);
        Tool t = tools.get(tool);
        String text;
        if (t.mark() == ThreadMark.EDT) { // as the server calls it
            try {
                text = TestTabs.onEdt(() -> t.handler().call(args).text());
            } catch (ToolException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        } else {
            text = t.handler().call(args).text();
        }
        assertFalse(text.contains("HeadlessException"), text);
        return text;
    }

    private String refusal(String tool, Object... keyValues) {
        return assertThrows(ToolException.class, () -> call(tool, keyValues)).getMessage();
    }

    private static String runId(String answer) {
        var m = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(answer);
        assertTrue(m.find(), answer);
        return m.group(1);
    }

    /** The analysis's answer once it has finished. */
    private String toTheEnd(String answer) throws ToolException {
        while (answer.contains(": still running (")) {
            answer = call("getVerificationResults", "runId", runId(answer), "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS);
        }
        return answer;
    }

    // ---- without an engine ----

    @Test
    void analyzeWorkflowIsAVerifyingToolOnTheEngineThread() throws Exception {
        open("workflow-payment.tapn");
        var tool = tools.get("analyzeWorkflow");
        assertEquals(VerifyingTools.GROUP, tool.group());
        assertEquals(ThreadMark.ENGINE, tool.mark());
        for (String option : List.of("extraTokens", "minimumDuration", "strongSoundness", "maximumDuration", "waitSeconds")) {
            assertTrue(tool.inputSchemaJson().contains("\"" + option + "\""), option);
        }
        assertTrue(tool.description().contains("getTrace"));
        assertTrue(ToolCatalog.instructions().contains("analyzeWorkflow"));
        assertTrue(tools.get("getTrace").description().contains("analyzeWorkflow"));
    }

    @Test
    void netsThatAreNotWorkflowNetsAreAnsweredWithTheDialogsReasons() throws Exception {
        open("workflow-complaint.tapn");
        String complaint = call("analyzeWorkflow");
        assertEquals("Net: workflow-complaint.tapn\nWorkflow net: no. This net is not a workflow net for the following reasons:\n"
            + "- Multiple input places found (Monitor.Timer, in).\n"
            + "- The current marking is not a valid initial marking.\n"
            + "A workflow net has exactly one input place with no incoming arcs and exactly one output place with no outgoing "
            + "arcs; every other place has at least one incoming and one outgoing arc, every transition has at least one "
            + "incoming arc (inhibitor arcs do not count), and strict time intervals are not allowed. Its marking must be the "
            + "initial one: just one token, in the input place. No analysis was run, and nothing was changed.\n", complaint);
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
        assertFalse(complaint.contains("Run r"), complaint);

        open("workflow-medical.tapn");
        String medical = call("analyzeWorkflow");
        assertTrue(medical.startsWith("Net: workflow-medical.tapn\nWorkflow net: no. This net is not a workflow net for the "
            + "following reasons:\n- Multiple output places found (Patient.PatientFinished, Monitor.MissedDeadline).\n"), medical);
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void coloredNetsAndGamesAreRefused() throws Exception {
        open("referendum-colored.tapn");
        assertEquals("Net: referendum-colored.tapn\nTAPAAL has no workflow analysis for colored nets (Tools > Workflow analysis "
            + "is disabled for them).", refusal("analyzeWorkflow"));
        open("game-harddisk.tapn");
        assertEquals("Net: game-harddisk.tapn\nTAPAAL has no workflow analysis for games (Tools > Workflow analysis is disabled "
            + "for them).", refusal("analyzeWorkflow"));
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void badOptionsAreRefused() throws Exception {
        open("workflow-payment.tapn");
        assertEquals("maximumDuration needs strongSoundness: TAPAAL computes the maximum duration only for strongly sound "
            + "nets. Leave out maximumDuration, or give strongSoundness: true.",
            refusal("analyzeWorkflow", "strongSoundness", false, "maximumDuration", true));
        assertEquals("extraTokens must be an integer ≥ 0, not -1.", refusal("analyzeWorkflow", "extraTokens", -1L));
        assertEquals("extraTokens must be at most 100000, as in TAPAAL's workflow dialog.",
            refusal("analyzeWorkflow", "extraTokens", 100_001L));
        assertEquals("minimumDuration must be true or false.", refusal("analyzeWorkflow", "minimumDuration", "yes"));
        assertTrue(VerificationRunner.active().isEmpty(), "no run started");
    }

    @Test
    void getTraceNeedsTheRunForAWorkflowTrace() throws Exception {
        open("workflow-payment.tapn");
        String refused = refusal("getTrace", "query", "minimumDuration");
        assertEquals("Net: workflow-payment.tapn\nFor a trace of a workflow analysis, give the run as runId too, e.g. getTrace "
            + "query minimumDuration runId r5 (the run analyzeWorkflow named).", refused);
    }

    @Test
    void aStoppedOrFailedAnalysisKeepsTheResultsItFound() {
        String workflow = "a monotonic workflow net. Input place: p0 start; output place: p1 done; inhibitor arcs: no, urgent "
            + "transitions: no, age invariants: no.";
        AgentWorkflow w = new AgentWorkflow(3, true, true, true, workflow, false, false);
        w.status = AgentWorkflow.Status.STOPPED;
        assertEquals("Run r9: workflow analysis of x.tapn with 3 extra tokens (verifydtapn): stopped.\n",
            VerifyingTools.workflowRun(w, "r9", "x.tapn"), "nothing found before the stop");

        w.soundness = AgentWorkflow.Verdict.SATISFIED;
        w.minimum = 5;
        assertEquals("Run r9: workflow analysis of x.tapn with 3 extra tokens (verifydtapn): stopped.\n"
            + "Workflow net: yes, " + workflow + "\n"
            + "Soundness: satisfied, the workflow net is sound.\n"
            + "Minimum duration: 5 time units.\n"
            + "The run stopped before the rest was analysed.\n", VerifyingTools.workflowRun(w, "r9", "x.tapn"));

        w.status = AgentWorkflow.Status.ERROR;
        w.error = "The engine verifydtapn reported an error: boom";
        assertEquals("Run r9: workflow analysis of x.tapn with 3 extra tokens (verifydtapn): error: The engine verifydtapn reported "
            + "an error: boom\n"
            + "Workflow net: yes, " + workflow + "\n"
            + "Soundness: satisfied, the workflow net is sound.\n"
            + "Minimum duration: 5 time units.\n"
            + "The error came before the rest was analysed.\n", VerifyingTools.workflowRun(w, "r9", "x.tapn"));
    }

    // ---- with the engines ----

    /**
     * A monotonic workflow net where grow puts tokens in b for ever and finish marks the output place, while tokens are
     * left in b; with an inhibitor arc from b, finish waits until clean has emptied b (an extended workflow net).
     */
    private void openGrowingNet(boolean inhibitor) throws Exception {
        openNet("growing.tapn", place("in", 1, 0) + place("a", 0, 100) + place("b", 0, 200) + place("out", 0, 300),
            transition("start", 50) + transition("grow", 150) + transition("finish", 250) + transition("clean", 350),
            arc("in", "start", true) + arc("start", "a", false) + arc("a", "grow", true) + arc("grow", "a", false) + arc("grow", "b", false)
                + arc("a", "finish", true) + arc("finish", "out", false) + arc("b", "clean", true)
                + (inhibitor ? "<arc id=\"b inhibits finish\" inscription=\"[0,inf)\" nameOffsetX=\"0\" nameOffsetY=\"0\" source=\"b\" "
                + "target=\"finish\" type=\"tapnInhibitor\" weight=\"1\"/>\n" : ""));
    }

    @Test
    @Tag("engine")
    void aTokenInTheOutputPlaceWithTokensLeftIsNotSound() throws Exception {
        VerifyingToolsTest.useEngines();
        openGrowingNet(false);
        String answer = toTheEnd(call("analyzeWorkflow", "waitSeconds", 55L));
        String id = runId(answer);
        assertTrue(answer.contains("\nWorkflow net: yes, a monotonic workflow net. Input place: p2 W.in; output place: p5 W.out; "
            + "inhibitor arcs: no, urgent transitions: no, age invariants: no.\n"), answer);
        assertTrue(answer.contains("\nSoundness: not satisfied, the workflow net is not sound. A non-final marking with a token in "
            + "the output place is reachable. Counterexample trace available (read it with getTrace query soundness runId " + id + ", or load it into the simulator with startSimulation trace soundness runId " + id + ").\n"), answer);
        String trace = call("getTrace", "query", "soundness", "runId", id);
        assertTrue(trace.contains("fire t7 grow") && trace.contains("fire t8 finish"), trace);
        assertTrue(trace.contains("Final marking: p4 b: 1, p5 out: 1"), trace);

        // once the net has changed, the trace no longer fits and is not loaded
        TestTabs.runOnEdt(() -> {
            var a = tab.network().activeTemplates().get(0).getPlaceByName("a");
            a.addToken(new dk.aau.cs.model.tapn.TimedToken(a, java.math.BigDecimal.ZERO, dk.aau.cs.model.CPN.ColorType.COLORTYPE_DOT.getFirstColor()));
        });
        savedBefore = saved(tab);
        String refused = refusal("startSimulation", "trace", "soundness", "runId", id);
        assertTrue(refused.contains("The marking of the net is not the one run " + id + " started from"), refused);
        assertTrue(refused.endsWith("; run analyzeWorkflow again."), refused);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode), "a refused start leaves the editor");
    }

    @Test
    @Tag("engine")
    void anUnboundedExtendedWorkflowIsInconclusive() throws Exception {
        VerifyingToolsTest.useEngines();
        openGrowingNet(true);
        String answer = toTheEnd(call("analyzeWorkflow", "extraTokens", 2L, "waitSeconds", 55L));
        assertTrue(answer.contains(" with 2 extra tokens (verifydtapn): finished in "), answer);
        assertTrue(answer.contains("\nWorkflow net: yes, an extended workflow net. "), answer);
        assertTrue(answer.contains("\nSoundness: inconclusive. Try to increase the number of extra tokens. checkBoundedness tells how "
            + "many extra tokens the net needs.\n"), answer);
        assertTrue(answer.contains("\nMinimum duration: undefined (soundness is inconclusive).\n"), answer);
        assertTrue(answer.contains("\nStrong soundness: inconclusive. The soundness check was inconclusive.\n"), answer);
        assertTrue(answer.contains("\nMaximum duration: undefined (strong soundness is inconclusive).\n"), answer);
        assertFalse(answer.contains("getTrace"), answer);
    }

    @Test
    @Tag("engine")
    void aSoundWorkflowWhereTimeCanPassForEverIsNotStronglySound() throws Exception {
        VerifyingToolsTest.useEngines();
        // nothing makes the token in a leave in time
        openNet("waiting.tapn", place("in", 1, 0) + place("a", 0, 100) + place("out", 0, 200),
            transition("start", 50) + transition("finish", 150),
            arc("in", "start", true) + arc("start", "a", false) + arc("a", "finish", true) + arc("finish", "out", false));
        String answer = toTheEnd(call("analyzeWorkflow", "waitSeconds", 55L));
        String id = runId(answer);
        assertTrue(answer.contains("\nSoundness: satisfied, the workflow net is sound.\n"), answer);
        assertTrue(answer.contains("\nMinimum duration: 0 time units; trace available (read it with getTrace query minimumDuration runId " + id + ", or load it into the simulator with startSimulation trace minimumDuration runId " + id + ").\n"), answer);
        assertTrue(answer.contains("\nStrong soundness: not satisfied, the workflow net is not strongly sound. A time divergent marking "
            + "is reachable. Counterexample trace available (read it with getTrace query strongSoundness runId " + id + ", or load it into the simulator with startSimulation trace strongSoundness runId " + id + ").\n"), answer);
        assertTrue(answer.contains("\nMaximum duration: undefined (the workflow net is not strongly sound).\n"), answer);
        String trace = call("getTrace", "query", "strongSoundness", "runId", id);
        assertTrue(trace.startsWith("Net: waiting.tapn\nTrace for strongSoundness \"Workflow strong soundness: counterexample\" (run " + id
            + ", not strongly sound): "), trace);
    }

    @Test
    @Tag("engine")
    void aSoundAndStronglySoundWorkflowWithItsDurationsAndTraces() throws Exception {
        VerifyingToolsTest.useEngines();
        open("workflow-payment.tapn"); // an extended workflow net; its own number of extra tokens is 3

        String answer = toTheEnd(call("analyzeWorkflow", "waitSeconds", 55L));
        String id = runId(answer);
        assertTrue(answer.startsWith("Net: workflow-payment.tapn\nRun " + id + ": workflow analysis of workflow-payment.tapn with "
            + "3 extra tokens (verifydtapn): finished in "), answer);
        assertTrue(answer.contains("\nWorkflow net: yes, an extended workflow net. Input place: p1 in; output place: p2 out; "
            + "inhibitor arcs: yes, urgent transitions: yes, age invariants: yes.\n"), answer);
        assertTrue(answer.contains("\nSoundness: satisfied, the workflow net is sound. Because the workflow contains age invariants "
            + "and/or urgent transitions, this result is only valid for the discrete semantics (integer delays).\n"), answer);
        assertTrue(answer.contains("\nMinimum duration: 3 time units; trace available (read it with getTrace query minimumDuration runId " + id + ", or load it into the simulator with startSimulation trace minimumDuration runId " + id + ").\n"), answer);
        assertTrue(answer.contains("\nStrong soundness: satisfied, the workflow net is strongly sound.\n"), answer);
        assertTrue(answer.contains("\nMaximum duration: 40 time units; trace available (read it with getTrace query maximumDuration runId " + id + ", or load it into the simulator with startSimulation trace maximumDuration runId " + id + ").\n"), answer);
        assertTrue(answer.endsWith("\nThe net and its queries are unchanged; no query was added.\n"), answer);
        assertFalse(VerificationRunner.isRunningOn(tab));

        // getVerificationResults answers the same
        assertEquals(answer, call("getVerificationResults", "runId", id, "waitSeconds", 0L));

        String minimum = call("getTrace", "query", "minimumDuration", "runId", id);
        assertTrue(minimum.startsWith("Net: workflow-payment.tapn\nTrace for minimumDuration \"Workflow minimum duration\" (run " + id
            + ", minimum duration 3 time units): "), minimum);
        assertTrue(minimum.contains("success"), minimum);
        String maximum = call("getTrace", "query", "maximumDuration", "runId", id);
        assertTrue(maximum.startsWith("Net: workflow-payment.tapn\nTrace for maximumDuration \"Workflow maximum duration\" (run " + id
            + ", maximum duration 40 time units): "), maximum);
        String none = refusal("getTrace", "query", "soundness", "runId", id);
        assertTrue(none.endsWith("Run " + id + " has no soundness trace. Only a workflow analysis (analyzeWorkflow) has traces by "
            + "name, and only those its answer says are available."), none);

        // only what is chosen; the extra tokens given
        String some = toTheEnd(call("analyzeWorkflow", "extraTokens", 5L, "minimumDuration", false, "strongSoundness", false, "waitSeconds", 55L));
        assertTrue(some.contains(" with 5 extra tokens (verifydtapn): finished in "), some);
        assertTrue(some.contains("\nSoundness: satisfied"), some);
        assertFalse(some.contains("Minimum duration"), some);
        assertFalse(some.contains("Strong soundness"), some);
        assertFalse(some.contains("Maximum duration"), some);
    }

    @Test
    @Tag("engine")
    void aWorkflowThatIsNotSoundHasACounterexample() throws Exception {
        VerifyingToolsTest.useEngines();
        open("workflow-simple.tapn"); // its first transition must fire at once, but the token may wait

        String answer = toTheEnd(call("analyzeWorkflow", "waitSeconds", 55L));
        String id = runId(answer);
        assertTrue(answer.contains("\nWorkflow net: yes, a monotonic workflow net. Input place: p16 Workflow.start; output place: "
            + "p11 Workflow.Work_Done; inhibitor arcs: no, urgent transitions: no, age invariants: no.\n"), answer);
        assertTrue(answer.contains("\nSoundness: not satisfied, the workflow net is not sound. A deadlock marking is reachable. "
            + "Counterexample trace available (read it with getTrace query soundness runId " + id + ", or load it into the simulator with startSimulation trace soundness runId " + id + ").\n"), answer);
        assertTrue(answer.contains("\nMinimum duration: undefined (the workflow net is not sound).\n"), answer);
        assertTrue(answer.contains("\nStrong soundness: not satisfied, the workflow net is not strongly sound. The workflow is not sound.\n"), answer);
        assertTrue(answer.contains("\nMaximum duration: undefined (the workflow net is not strongly sound).\n"), answer);

        String trace = call("getTrace", "query", "soundness", "runId", id);
        assertTrue(trace.startsWith("Net: workflow-simple.tapn\nTrace for soundness \"Workflow soundness: counterexample\" (run " + id
            + ", not sound): 1 step."), trace);
        assertTrue(trace.contains("delay"), trace);

        // as the dialog's Show trace: the counterexample in the simulator, then followed to its end
        String loaded = call("startSimulation", "trace", "soundness", "runId", id);
        assertTrue(loaded.contains("Entered simulation mode."), loaded);
        assertTrue(loaded.contains("Loaded the trace of soundness \"Workflow soundness: counterexample\" (run " + id + ", not sound): 1 step; "
            + "goToStep follows it."), loaded);
        assertEquals(1, (int) TestTabs.onEdt(() -> tab.getAnimator().getActionHistory().size()), "the trace's one step");
        assertEquals(0, (int) TestTabs.onEdt(() -> tab.getAnimator().getCurrentMarkingIndex()));
        String end = call("goToStep", "step", 1L);
        assertTrue(end.contains("step 1 of 1, time 1."), end);
        assertTrue(end.contains("Enabled now: none"), end); // the deadlock: start had to fire at once
        call("stopSimulation");
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));
    }

    @Test
    @Tag("engine")
    void aRunningAnalysisBlocksEditsAndOtherRunsAndStops() throws Exception {
        VerifyingToolsTest.useEngines();
        open("workflow-advanced.tapn"); // takes many seconds
        String first = call("analyzeWorkflow", "waitSeconds", 0L);
        String id = runId(first);
        if (first.contains(": still running (")) {
            assertTrue(first.contains("\nWorkflow net: yes, a monotonic workflow net. Input place: "), first);
            assertTrue(first.contains("Call getVerificationResults " + id + " to wait for it, or stopVerification " + id + " to stop it."), first);
            if (VerificationRunner.isRunningOn(tab)) {
                ToolException edit = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> EditTransaction.run(tab, tx -> tx.changed("nothing"))));
                assertTrue(edit.getMessage().endsWith(EditTransaction.VERIFYING), edit.getMessage());
                String busy = refusal("checkBoundedness");
                assertTrue(busy.contains("Run " + id + " is still analysing the workflow workflow-advanced.tapn; only one agent run goes at a time."), busy);
            }
        }
        String stopped = call("stopVerification", "runId", id);
        // stopped, or it had finished before the stop came
        assertTrue(stopped.contains("Stopped run " + id + ".") && stopped.contains(": stopped.")
            || stopped.contains("Run " + id + " had already finished; nothing was stopped."), stopped);
        assertFalse(VerificationRunner.isRunningOn(tab));
        long deadline = System.currentTimeMillis() + 10_000;
        while (VerificationRunner.active().isPresent() && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertTrue(VerificationRunner.active().isEmpty());
    }
}
