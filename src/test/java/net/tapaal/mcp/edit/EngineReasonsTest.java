package net.tapaal.mcp.edit;

import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static org.junit.jupiter.api.Assertions.*;

/** getQueryOptions and setQueryOptions say why TAPAAL's query dialog does not offer an engine. */
class EngineReasonsTest {
    private static final String WEIGHTS_AND_URGENT = "verifytapn does not support arc weights (a19 (P5 -> T4) weight 2, a25 (T2 -> P5) weight 3) "
        + "or urgent transitions (t14 T4)";

    private static String ok(PetriNetTab tab, String tool, String json) throws Exception {
        ToolResult result = call(tab, tool, json);
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String engineLine(String answer) {
        return answer.lines().filter(l -> l.startsWith("engine: ")).findFirst().orElseThrow(() -> new AssertionError(answer));
    }

    @Test
    void anEngineThatIsNotOfferedIsRefusedWithTheFeaturesItLacks() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String options = ok(tab, "getQueryOptions", "{\"query\": \"Target Reachable\"}");
            assertTrue(engineLine(options).endsWith("; not offered: " + WEIGHTS_AND_URGENT + ")"), options);

            String refused = assertRefused(tab, "setQueryOptions", "{\"query\": \"Target Reachable\", \"options\": {\"engine\": \"verifytapn\"}}");
            assertEquals("Nothing was changed: `engine` cannot be verifytapn: " + WEIGHTS_AND_URGENT
                + ". The engines for this query, net and trace are verifydtapn, combi.", refused.strip());

            // deadlock in EG leaves only verifydtapn; a strict interval then rules it out too
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Stuck\", \"text\": \"EG deadlock\"}]}");
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"a19\", \"interval\": \"(1,5]\"}]}");
            String none = engineLine(ok(tab, "getQueryOptions", "{\"query\": \"Stuck\"}"));
            assertTrue(none.contains("(fixed: no engine supports this query on this net: verifydtapn does not support strict intervals "
                + "or invariants (a19 (P5 -> T4) (1,5]); verifytapn does not support deadlock in EG or AF queries, arc weights ("), none);
            assertTrue(none.contains("urgent transitions (t14 T4) or EG or AF queries)"), none);

            // a new query that no engine supports is refused with the same reasons
            String added = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Also\", \"text\": \"EG deadlock\"}]}");
            assertTrue(added.contains("no verification engine supports this query on this net (verifydtapn does not support strict intervals "
                + "or invariants (a19 (P5 -> T4) (1,5]); verifytapn does not support deadlock in EG or AF queries"), added);
        });
    }

    @Test
    void verifytapnIsNotUsedForStochasticNets() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String query = tab.queries().iterator().next().getName();
            String refused = assertRefused(tab, "setQueryOptions", "{\"query\": \"" + query + "\", \"options\": {\"engine\": \"verifytapn\"}}");
            assertTrue(refused.contains("`engine` is verifydtapn and cannot be changed now: the only engine for stochastic nets; "
                + "TAPAAL does not use verifytapn for them."), refused);
        });
    }
}
