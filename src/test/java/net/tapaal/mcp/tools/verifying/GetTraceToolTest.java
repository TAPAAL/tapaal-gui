package net.tapaal.mcp.tools.verifying;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.TestNets;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.verify.QueryOutcome;
import net.tapaal.mcp.verify.TraceSource;
import net.tapaal.mcp.verify.TraceTextTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Headless: getTrace over intro-example with outcomes from a fake trace source. */
class GetTraceToolTest {

    /** Outcomes by "runId/queryUid"; the latest is the last one added for a query. */
    static final class FakeTraces implements TraceSource {
        final Map<String, QueryOutcome> byRun = new HashMap<>();
        final Map<String, QueryOutcome> latest = new HashMap<>();
        /** The runs that are workflow analyses. */
        final java.util.Set<String> workflowRuns = new java.util.HashSet<>();

        void add(QueryOutcome o) {
            byRun.put(o.runId() + "/" + o.queryUid(), o);
            latest.put(o.queryUid(), o);
        }

        @Override
        public Optional<QueryOutcome> latestFor(String queryUid) {
            return Optional.ofNullable(latest.get(queryUid));
        }

        @Override
        public boolean isWorkflowAnalysis(String runId) {
            return workflowRuns.contains(runId);
        }

        @Override
        public Optional<QueryOutcome> find(String runId, String queryUid) {
            return Optional.ofNullable(byRun.get(runId + "/" + queryUid));
        }
    }

    final NetDocument doc;
    final IdSource ids;
    final String queryUid;
    final FakeTraces traces = new FakeTraces();
    final Tool tool;

    GetTraceToolTest() throws Exception {
        doc = TestNets.load("intro-example.tapn");
        ids = new TestNets.SequentialIds(doc);
        queryUid = ids.ofQuery(doc.queries().get(0));
        Workspace ws = new Workspace() {
            @Override
            public NetDocument selected() {
                return doc;
            }

            @Override
            public IdSource ids(NetDocument d) {
                return ids;
            }

            @Override
            public EditorContext context() {
                return new EditorContext(List.of(doc.name()), 0, doc, null, List.of());
            }
        };
        tool = GetTraceTool.tool(ws, () -> traces);
    }

    QueryOutcome outcome(String runId, QueryOutcome.Status status, String result, boolean withTrace, String error) {
        TimedArcPetriNet net = doc.components().get(0);
        return new QueryOutcome(runId, queryUid, "Target Reachable", status, result, 12, null,
            withTrace ? TraceTextTest.introTrace(net) : null, doc.network(), doc.network().marking(), false, error);
    }

    ToolResult call(Object... keyValues) throws ToolException {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) args.put((String) keyValues[i], keyValues[i + 1]);
        return tool.handler().call(args);
    }

    /** The refusal after its "Net:" line, which every refusal starts with. */
    String error(Object... keyValues) {
        String message = assertThrows(ToolException.class, () -> call(keyValues)).getMessage();
        assertTrue(message.startsWith("Net: intro-example\n"), message);
        return message.substring("Net: intro-example\n".length());
    }

    @Test
    void showsAPageOfTheLatestTraceByIdOrName() throws Exception {
        traces.add(outcome("r1", QueryOutcome.Status.FINISHED, "satisfied", true, null));
        ToolResult byId = call("query", queryUid, "pageSize", 2L);
        assertFalse(byId.isError());
        assertTrue(byId.text().startsWith("Net: intro-example\nTrace for " + queryUid + " \"Target Reachable\" (run r1, satisfied): 8 steps.\n"), byId.text());
        assertTrue(byId.text().contains("\n2. fire t10 T0 (consumes p2 Start (age 2)) → p2 Start: 0, p3 P1: 1 (age 0), p4 P2: 1 (age 0)\n"), byId.text());
        assertTrue(byId.text().endsWith("Steps 1-2 of 8 (page 0 of pages 0-3); next: getTrace with page=1.\n"), byId.text());

        ToolResult byName = call("query", "Target Reachable", "page", 3L, "pageSize", 2L, "full", true);
        assertTrue(byName.text().contains("\n8. fire t14 T4 (consumes p7 P5 ×2 (age 0), p8 P6 (age 4.5)) → marking: p7 P5: 1 (age 0), p9 Target: 1 (age 0)\n"), byName.text());

        assertEquals("There is no page 4: the trace has 8 steps, 4 pages (0-3) of 2 steps.", error("query", queryUid, "page", 4L, "pageSize", 2L));
    }

    @Test
    void choosesTheRunWhenGiven() throws Exception {
        traces.add(outcome("r1", QueryOutcome.Status.FINISHED, "satisfied", true, null));
        traces.add(outcome("r2", QueryOutcome.Status.FINISHED, "satisfied", false, null));
        assertTrue(call("query", queryUid, "runId", "r1").text().contains("(run r1, satisfied): 8 steps"));
        assertEquals(queryUid + " was not part of run r9; call getTrace without runId for its latest run, or run verifyQueries.",
            error("query", queryUid, "runId", "r9"));
    }

    @Test
    void explainsWhyThereIsNoTrace() throws Exception {
        assertEquals(queryUid + " has not been verified by an agent in this session; run verifyQueries first.", error("query", queryUid));

        traces.add(outcome("r1", QueryOutcome.Status.RUNNING, null, false, null));
        assertEquals(queryUid + " is still being verified in run r1; wait for it with getVerificationResults, then call getTrace again.",
            error("query", queryUid));

        traces.add(outcome("r2", QueryOutcome.Status.ERROR, null, false, "verifydtapn is not configured."));
        assertEquals("The verification of " + queryUid + " in run r2 failed, so there is no trace: verifydtapn is not configured.",
            error("query", queryUid));

        traces.add(outcome("r3", QueryOutcome.Status.STOPPED, null, false, null));
        assertTrue(error("query", queryUid).contains("was stopped before it finished"));

        traces.add(outcome("r4", QueryOutcome.Status.FINISHED, "not satisfied", false, null));
        String why = error("query", queryUid);
        assertTrue(why.startsWith(queryUid + " is not satisfied (run r4) and has no trace. TAPAAL gives a trace only when"), why);
        assertTrue(why.contains("a satisfied EF or EG query"), why);

        TAPNQuery query = doc.queries().get(0);
        query.setTraceOption(TAPNQuery.TraceOption.NONE);
        assertEquals(queryUid + " is not satisfied (run r4) and has no trace: its trace option is none. Set the trace option to some "
            + "with setQueryOptions and verify again.", error("query", queryUid));
    }

    @Test
    void aQueryNamedLikeAWorkflowTraceIsTheQueryInAVerificationRun() throws Exception {
        doc.queries().get(0).setName("soundness");
        traces.add(outcome("r3", QueryOutcome.Status.FINISHED, "satisfied", true, null));
        String text = call("query", "soundness", "runId", "r3").text();
        assertTrue(text.startsWith("Net: intro-example\nTrace for " + queryUid + " \"Target Reachable\" (run r3, satisfied): 8 steps.\n"), text);

        // in a workflow analysis run the name is the analysis's trace
        traces.workflowRuns.add("r4");
        traces.add(new QueryOutcome("r4", "soundness", "Workflow soundness: counterexample", QueryOutcome.Status.FINISHED, "not sound",
            -1, null, TraceTextTest.introTrace(doc.components().get(0)), doc.network(), doc.network().marking(), false, null));
        String workflow = call("query", "soundness", "runId", "r4").text();
        assertTrue(workflow.startsWith("Net: intro-example\nTrace for soundness \"Workflow soundness: counterexample\" (run r4, not sound): 8 steps.\n"), workflow);
        assertEquals("Run r4 has no maximumDuration trace. Only a workflow analysis (analyzeWorkflow) has traces by name, and only "
            + "those its answer says are available.", error("query", "maximumDuration", "runId", "r4"));
    }

    @Test
    void unknownQueriesListTheChoicesButADeletedQueryKeepsItsTrace() throws Exception {
        assertTrue(error("query", "Nope").contains("Target Reachable"));
        assertEquals("q99 has not been verified by an agent in this session; run verifyQueries first.", error("query", "q99"));
    }

    @Test
    void isRegisteredInTheCatalog() {
        List<String> names = new ArrayList<>();
        for (Tool t : ToolCatalog.build(new Workspace() {
            @Override
            public NetDocument selected() {
                return doc;
            }

            @Override
            public IdSource ids(NetDocument d) {
                return ids;
            }

            @Override
            public EditorContext context() {
                return null;
            }
        }).all()) {
            names.add(t.name());
            if (t.name().equals("getTrace")) assertEquals("verifying", t.group());
        }
        assertTrue(names.contains("getTrace"), names.toString());
    }
}
