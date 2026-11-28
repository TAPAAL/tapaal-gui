package net.tapaal.mcp.verify;

import java.util.Optional;

/** Where getTrace finds traces. Implemented by the verification runner; tests may supply their own. Call on the EDT. */
public interface TraceSource {
    /** The latest finished outcome for this query uid in the selected tab, across runs. */
    Optional<QueryOutcome> latestFor(String queryUid);

    /** The outcome of this query in this run. */
    Optional<QueryOutcome> find(String runId, String queryUid);
}
