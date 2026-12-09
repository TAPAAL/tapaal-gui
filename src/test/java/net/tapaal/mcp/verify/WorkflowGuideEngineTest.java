package net.tapaal.mcp.verify;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the workflow guide says about soundness, checked with analyzeWorkflow (verifydtapn): a sequence is sound but,
 * without invariants, not strongly sound; invariants on every place make it strongly sound with a maximum duration; a
 * fork without its join, or a resource not taken back, leaves tokens behind; resources made by the first transition
 * and taken by the last keep it sound; an untimed net is analysed too.
 */
@Tag("engine")
class WorkflowGuideEngineTest {
    private PetriNetTab tab;
    private final Map<String, Tool> verifying = new HashMap<>();

    @SuppressWarnings("unchecked")
    private String call(String tool, String json) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(json);
        return TestTabs.onEdt(() -> {
            var result = ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call(args);
            assertFalse(result.isError(), result.text());
            return result.text();
        });
    }

    /** analyzeWorkflow's answer once the run has finished. */
    @SuppressWarnings("unchecked")
    private String analyze() throws Exception {
        String text = verifying.get("analyzeWorkflow").handler().call((Map<String, Object>) Json.parse("{}")).text();
        var run = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(text);
        if (!run.find()) return text; // not a workflow net: no run
        String id = run.group(1);
        while (text.contains("still running")) {
            text = verifying.get("getVerificationResults").handler().call(Map.of("runId", id, "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS)).text();
        }
        return text;
    }

    /** {@code example} with its own components inactive and a component W built from {@code operations}. */
    private String workflow(String example, String own, String operations) throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load(example);
        var workspace = TestTabs.workspace(tab);
        verifying.clear();
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) verifying.put(t.name(), t);
        call("editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + own + "\", \"active\": false},"
            + "{\"op\": \"addComponent\", \"name\": \"W\"}," + operations + "]}");
        return analyze();
    }

    private static String place(String name, int tokens, String invariant) {
        return "{\"op\": \"addPlace\", \"component\": \"W\", \"name\": \"" + name + "\", \"tokens\": " + tokens
            + (invariant == null ? "" : ", \"invariant\": \"" + invariant + "\"") + "},";
    }

    private static String transition(String name) {
        return "{\"op\": \"addTransition\", \"component\": \"W\", \"name\": \"" + name + "\"},";
    }

    private static String arc(String from, String to, String interval) {
        boolean in = Character.isLowerCase(from.charAt(0)); // places are lower case, transitions capitalised
        return "{\"op\": \"addArc\", \"kind\": \"" + (in ? "input" : "output") + "\", \"from\": \"W." + from + "\", \"to\": \"W." + to + "\""
            + (interval == null ? "" : ", \"interval\": \"" + interval + "\"") + "},";
    }

    private static String ops(String s) {
        return s.substring(0, s.length() - 1);
    }

    /** in -> Do -> work -> Finish -> out, places lower case and transitions capitalised. */
    private static String sequence(String inInvariant, String workInvariant, String doInterval, String finishInterval) {
        return place("in", 1, inInvariant) + place("work", 0, workInvariant) + place("out", 0, null)
            + transition("Do") + transition("Finish")
            + arc("in", "Do", doInterval) + arc("Do", "work", null) + arc("work", "Finish", finishInterval) + arc("Finish", "out", null);
    }

    @Test
    void aSequenceIsSoundButWithoutInvariantsNotStronglySound() throws Exception {
        String a = workflow("intro-example.tapn", "IntroExample", ops(sequence(null, null, "[1,inf)", "[2,inf)")));
        assertTrue(a.contains("Workflow net: yes, a monotonic workflow net."), a);
        assertTrue(a.contains("Soundness: satisfied, the workflow net is sound."), a);
        assertTrue(a.contains("Minimum duration: 3 time units"), "the least time from in to out: 1 + 2: " + a);
        assertTrue(a.contains("Strong soundness: not satisfied") && a.contains("time divergent"), "a token can wait forever: " + a);
    }

    @Test
    void invariantsOnEveryPlaceMakeItStronglySoundWithAMaximumDuration() throws Exception {
        String a = workflow("intro-example.tapn", "IntroExample", ops(sequence("<= 4", "<= 5", "[1,4]", "[2,5]")));
        assertTrue(a.contains("Workflow net: yes, an extended workflow net."), "age invariants make it extended: " + a);
        assertTrue(a.contains("Soundness: satisfied"), a);
        assertTrue(a.contains("Strong soundness: satisfied, the workflow net is strongly sound."), a);
        assertTrue(a.contains("Maximum duration: 9 time units"), "the most time: 4 + 5: " + a);
    }

    @Test
    void aForkWithoutItsJoinLeavesATokenBehind() throws Exception {
        String a = workflow("intro-example.tapn", "IntroExample", ops(place("in", 1, null) + place("a", 0, null) + place("b", 0, null)
            + place("out", 0, null) + transition("Split") + transition("Finish") + transition("Drop")
            + arc("in", "Split", null) + arc("Split", "a", null) + arc("Split", "b", null) + arc("a", "Finish", null)
            + arc("Finish", "out", null) + arc("b", "Drop", null) + arc("Drop", "b", null)));
        assertTrue(a.contains("Soundness: not satisfied"), a);
        assertTrue(a.contains("A non-final marking with a token in the output place is reachable."), "b keeps its token when out is marked: " + a);
    }

    @Test
    void resourcesMadeByTheFirstTransitionAndTakenByTheLastKeepItSound() throws Exception {
        String ops = place("in", 1, null) + place("work", 0, null) + place("clerk", 0, null) + place("out", 0, null)
            + transition("Start") + transition("Finish")
            + arc("in", "Start", null) + arc("Start", "work", null) + arc("Start", "clerk", null)
            + arc("work", "Finish", null) + arc("clerk", "Finish", null) + arc("Finish", "out", null);
        assertTrue(workflow("intro-example.tapn", "IntroExample", ops(ops)).contains("Soundness: satisfied"), "the clerk is made and taken back");
        // a resource in the initial marking: not a workflow net
        String marked = workflow("intro-example.tapn", "IntroExample", ops(ops.replace("\"name\": \"clerk\", \"tokens\": 0", "\"name\": \"clerk\", \"tokens\": 1")));
        assertTrue(marked.contains("Workflow net: no.") && marked.contains("The current marking is not a valid initial marking."), marked);
        // nothing takes the resource back: it has no outgoing arc, a second output place, so not a workflow net
        String left = workflow("intro-example.tapn", "IntroExample", ops(ops.replace(arc("clerk", "Finish", null), "")));
        assertTrue(left.contains("Workflow net: no.") && left.contains("Multiple output places found (W.clerk, W.out)."), left);
    }

    @Test
    void anUntimedNetIsAnalysedToo() throws Exception {
        String a = workflow("two-phase-locking.tapn", "comp1", ops(sequence(null, null, null, null)));
        assertTrue(a.contains("Workflow net: yes, a monotonic workflow net.") && a.contains("Soundness: satisfied"), a);
    }

    /** A deadline inside the workflow: Start puts a Timer token with <= D that Finish takes; missing it is unsound. */
    @Test
    void aDeadlineInsideTheWorkflowMakesMissingItUnsound() throws Exception {
        String timed = sequence(null, null, "[0,inf)", "[3,inf)") + place("timer", 0, "<= 5")
            + arc("Do", "timer", null) + arc("timer", "Finish", null);
        assertTrue(workflow("intro-example.tapn", "IntroExample", ops(timed)).contains("Soundness: satisfied"), "work takes 3, the deadline is 5");
        String late = workflow("intro-example.tapn", "IntroExample", ops(timed.replace("[3,inf)", "[6,inf)")));
        assertTrue(late.contains("Soundness: not satisfied"), "work takes 6, past the deadline 5: " + late);
    }
}
