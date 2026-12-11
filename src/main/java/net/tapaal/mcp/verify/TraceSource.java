package net.tapaal.mcp.verify;

import net.tapaal.mcp.tools.ToolException;

import java.util.Optional;

/** Where getTrace finds traces. Implemented by the verification runner; tests may supply their own. Call on the EDT. */
public interface TraceSource {
    /** The latest finished outcome for this query uid in the selected tab, across runs. */
    Optional<QueryOutcome> latestFor(String queryUid);

    /** The outcome of this query in this run; refused when the run verified the net of another tab. */
    Optional<QueryOutcome> find(String runId, String queryUid) throws ToolException;

    /** Whether {@code runId} is a workflow analysis (analyzeWorkflow), whose traces are named instead of being queries'. */
    default boolean isWorkflowAnalysis(String runId) {
        return false;
    }

    /** Whether run {@code runId} verified the one-off check {@code name} (check1, ...) of verifyQueries. */
    default boolean isCheck(String runId, String name) {
        return false;
    }
}
