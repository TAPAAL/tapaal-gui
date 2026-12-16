package net.tapaal.mcp.verify;

import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The check of raw engine options every agent-started engine run makes: nothing that can make an engine write a file. */
class RawOptionsTest {
    @Test
    void optionsThatWriteFilesAreFoundInEveryForm() {
        for (String writing : List.of("--write-reduced out.pnml", "--write-simplified=q.xml", "-s DFS --strategy-output s.txt",
            "--write-unfolded-net x", "--write-unfolded-queries x", "--write-col-reduced x", "--write-buchi b.dot hoa",
            "--writ x", "--strat x", "--write x", "-write-reduced x", "--write-reduced-more x", "\"--write-reduced\" x",
            "--w x", "--strategy-output=-")) {
            assertNotNull(RawOptions.fileWritingOption(writing), writing);
            assertTrue(RawOptions.refusal(writing).contains("can make the engine write a file"), writing);
        }
        for (String fine : List.of("-s DFS -r 1", "-k 3", "--k-bound 3", "-ltl tarjan", "-ctl czero", "--search-strategy BFS",
            "-x 1", "--smc-seed 4", "-tar", "-q 0", "--strong-workflow-bound 5", "--keep-dead-tokens", "-w 1", "--trace 1",
            "--interval-timeout 10", "", "default")) {
            assertNull(RawOptions.fileWritingOption(fine), fine);
        }
        assertNull(RawOptions.refusal(null));
    }

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String json) throws Exception {
        Tool t = ToolCatalog.build(TestTabs.workspace(tab)).get(tool);
        return t.handler().call((Map<String, Object>) Json.parse(json));
    }

    @Test
    void setQueryOptionsRefusesThemAndVerifyQueriesDoesNotRunAQueryThatHasThem() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult refused = call(tab, "setQueryOptions", "{\"query\": \"Target Reachable\", \"options\": {\"raw\": \"on\", "
                + "\"rawOptions\": \"--k-bound 10 --writ /tmp/x\"}}");
            assertTrue(refused.isError(), refused.text());
            assertTrue(refused.text().contains("--writ") && refused.text().contains("can make the engine write a file"), refused.text());
        });
        // a query whose saved raw options write a file (as an older file or the user could give it) is not run
        TAPNQuery q = TestTabs.onEdt(() -> tab.queries().iterator().next());
        TestTabs.runOnEdt(() -> {
            q.setRawVerification(true);
            q.setRawVerificationPrompt("--k-bound 10 --write-reduced /tmp/reduced.pnml");
        });
        ToolResult run = call(tab, "verifyQueries", "{\"waitSeconds\": 30}");
        assertTrue(run.text().contains("The raw verification options contain --write-reduced"), run.text());
    }
}
