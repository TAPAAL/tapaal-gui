package net.tapaal.mcp.verify;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * verifyQueries' one-off checks against the real engines: query text verified without adding a query, so the net, its
 * queries, its undo history and its changed flag stay as they were; their traces are read by run; bad text or options
 * refuse the call before anything runs.
 */
@Tag("engine")
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class CheckQueriesEngineTest {
    private PetriNetTab tab;
    private net.tapaal.mcp.tools.ToolRegistry tools;

    @AfterEach
    void stopRuns() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    private void open() throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load("intro-example.tapn");
        tools = ToolCatalog.build(TestTabs.workspace(tab));
    }

    @SuppressWarnings("unchecked")
    private ToolResult call(String tool, String json) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(json);
        Tool t = tools.get(tool);
        try {
            // verifyQueries waits off the EDT; the other tools run on it
            return tool.equals("verifyQueries") || tool.equals("getVerificationResults") ? t.handler().call(args)
                : TestTabs.onEdt(() -> t.handler().call(args));
        } catch (net.tapaal.mcp.tools.ToolException e) {
            return ToolResult.error(e.getMessage()); // a refusal, as the agent sees it
        }
    }

    /** verifyQueries with {@code json}, then getVerificationResults until the run has finished. */
    private String verify(String json) throws Exception {
        ToolResult r = call("verifyQueries", json);
        assertFalse(r.isError(), r.text());
        String text = r.text();
        while (text.contains("Call getVerificationResults")) {
            text = call("getVerificationResults", "{\"runId\": \"" + runId(text) + "\", \"waitSeconds\": 55}").text();
        }
        return text;
    }

    private static String runId(String answer) {
        var m = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(answer);
        assertTrue(m.find(), answer);
        return m.group(1);
    }

    private String queryList() throws Exception {
        return TestTabs.onEdt(() -> {
            StringBuilder out = new StringBuilder();
            tab.queries().forEach(q -> out.append(q.getName()).append(": ").append(q.getQuery()).append('\n'));
            return out.toString();
        });
    }

    @Test
    void checksAreVerifiedWithoutChangingTheNet() throws Exception {
        open();
        String queries = queryList();
        int undo = TestTabs.onEdt(() -> tab.getUndoManager().undoableCount());
        boolean changed = TestTabs.onEdt(tab::getNetChanged);

        String text = verify("{\"checks\": [{\"text\": \"EF IntroExample.Target >= 1\"}, {\"text\": \"AG IntroExample.Target = 0\"}]}");
        assertTrue(text.contains("check1 EF IntroExample.Target >= 1: satisfied ("), text);
        assertTrue(text.contains("check2 AG IntroExample.Target = 0: not satisfied ("), text);
        assertTrue(text.contains("no query was added or changed"), text);
        assertFalse(text.contains("Target Reachable"), "without queries, checks verify no query of the net: " + text);

        assertEquals(queries, queryList());
        assertEquals(undo, (int) TestTabs.onEdt(() -> tab.getUndoManager().undoableCount()));
        assertEquals(changed, TestTabs.onEdt(tab::getNetChanged));
    }

    @Test
    void queriesRunFirstThenTheChecks() throws Exception {
        open();
        String text = verify("{\"queries\": [\"Target Reachable\"], \"checks\": [{\"text\": \"AG IntroExample.P1 <= 1\"}]}");
        int query = text.indexOf("\"Target Reachable\": satisfied");
        int check = text.indexOf("check1 AG IntroExample.P1 <= 1: ");
        assertTrue(query > 0 && check > query, text);
    }

    @Test
    void anEmptyQueryListWithChecksVerifiesOnlyTheChecks() throws Exception {
        open();
        String text = verify("{\"queries\": [], \"checks\": [{\"text\": \"EF IntroExample.Target >= 1\"}]}");
        assertTrue(text.contains("check1 EF IntroExample.Target >= 1: satisfied ("), text);
        assertFalse(text.contains("Target Reachable"), text);
    }

    @Test
    void aChecksTraceIsReadAndLoadedByItsRun() throws Exception {
        open();
        String text = verify("{\"checks\": [{\"text\": \"AG IntroExample.Target = 0\", \"options\": {\"trace\": \"some\"}}]}");
        String run = runId(text);
        assertTrue(text.contains("trace available (getTrace query check1 runId " + run + ")"), text);

        ToolResult trace = call("getTrace", "{\"query\": \"check1\", \"runId\": \"" + run + "\"}");
        assertFalse(trace.isError(), trace.text());
        assertTrue(trace.text().contains("Target"), trace.text());

        ToolResult noRun = call("getTrace", "{\"query\": \"check1\"}");
        assertTrue(noRun.isError(), noRun.text());
        assertTrue(noRun.text().contains("give its run as runId"), noRun.text());

        ToolResult sim = call("startSimulation", "{\"trace\": \"check1\", \"runId\": \"" + run + "\"}");
        assertFalse(sim.isError(), sim.text());
        TestTabs.runOnEdt(() -> {
            if (tab.isInAnimationMode()) tab.toggleAnimationMode();
        });
    }

    @Test
    void aCheckWithoutTraceOptionSaysHowToGetOne() throws Exception {
        open();
        String text = verify("{\"checks\": [{\"text\": \"AG IntroExample.Target = 0\"}]}");
        ToolResult trace = call("getTrace", "{\"query\": \"check1\", \"runId\": \"" + runId(text) + "\"}");
        assertTrue(trace.isError(), trace.text());
        assertTrue(trace.text().contains("{\"trace\": \"some\"}"), trace.text());
    }

    @Test
    void badTextOrOptionsRefuseTheCallBeforeAnythingRuns() throws Exception {
        open();
        String before = VerificationRunner.latest().map(VerificationRunner.Run::id).orElse("");

        ToolResult parse = call("verifyQueries", "{\"checks\": [{\"text\": \"EF Nowhere >= 1\"}]}");
        assertTrue(parse.isError(), parse.text());
        assertTrue(parse.text().contains("Check 1 (check1): "), parse.text());
        assertTrue(parse.text().contains("Nothing was verified."), parse.text());

        ToolResult option = call("verifyQueries", "{\"checks\": [{\"text\": \"EF IntroExample.Target >= 1\", \"options\": {\"colour\": \"red\"}}]}");
        assertTrue(option.isError(), option.text());
        assertTrue(option.text().contains("`colour` is not an option. The options check1 can change now are"), option.text());

        ToolResult field = call("verifyQueries", "{\"checks\": [{\"query\": \"EF IntroExample.Target >= 1\"}]}");
        assertTrue(field.isError(), field.text());
        assertTrue(field.text().contains("`query` is not a field of a check"), field.text());

        assertEquals(before, VerificationRunner.latest().map(VerificationRunner.Run::id).orElse(""), "no run was started");
        assertEquals(List.of(), List.copyOf(VerificationRunner.active().stream().toList()));
    }
}
