package net.tapaal.mcp.verify;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the debugging guide says deadlock means in a timed net, checked with verifydtapn: no transition can fire now or
 * after any delay. A time-lock (an invariant stops time before the interval opens) and a dead token (older than the
 * interval) are deadlocks; a transition enabled after a delay, kept in time by an invariant, is not.
 */
@Tag("engine")
class TimedDeadlockEngineTest {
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

    /** The results of verifying {@code query}, once the run has finished. */
    @SuppressWarnings("unchecked")
    private String verify(String query) throws Exception {
        String text = verifying.get("verifyQueries").handler().call((Map<String, Object>) Json.parse("{\"queries\": [\"" + query + "\"]}")).text();
        var run = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(text);
        assertTrue(run.find(), text);
        String id = run.group(1);
        while (text.contains("still running")) {
            text = verifying.get("getVerificationResults").handler().call(Map.of("runId", id, "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS)).text();
        }
        return text;
    }

    /**
     * One token in Wait (with {@code invariant}), whose only way on is a transition taking it in [5,10] and putting it
     * back, so it never runs out of tokens; the example's own component is made inactive.
     */
    @ParameterizedTest
    @CsvSource({
        "'<= 3', satisfied, a time-lock: time stops at 3 before the interval opens at 5; the initial marking is a deadlock",
        "'< inf', satisfied, a dead token: after a delay past 10 the token can never be taken",
        "'<= 10', not satisfied, nothing is enabled at first but the transition always becomes enabled in time"})
    void deadlockInATimedNetIncludesTimeLocksAndDeadTokens(String invariant, String expected, String why) throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load("intro-example.tapn");
        var workspace = TestTabs.workspace(tab);
        verifying.clear();
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) verifying.put(t.name(), t);
        call("editNet", "{\"operations\": ["
            + "{\"op\": \"update\", \"target\": \"IntroExample\", \"active\": false},"
            + "{\"op\": \"addComponent\", \"name\": \"D\"},"
            + "{\"op\": \"addPlace\", \"component\": \"D\", \"name\": \"Wait\", \"tokens\": 1, \"invariant\": \"" + invariant + "\"},"
            + "{\"op\": \"addTransition\", \"component\": \"D\", \"name\": \"Go\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Wait\", \"to\": \"Go\", \"interval\": \"[5,10]\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Go\", \"to\": \"Wait\"}]}");
        call("editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"stuck\", \"text\": \"EF (deadlock and D.Wait = 1)\"}]}");
        call("setQueryOptions", "{\"query\": \"stuck\", \"options\": {\"trace\": \"some\"}}");
        String results = verify("stuck");
        assertTrue(results.contains("\"stuck\": " + expected), why + ": " + results);
        if (invariant.equals("< inf")) {
            String trace = call("getTrace", "{\"query\": \"stuck\"}");
            assertTrue(trace.contains(". delay "), "the dead token's trace ends with a delay: " + trace);
        }
    }
}
