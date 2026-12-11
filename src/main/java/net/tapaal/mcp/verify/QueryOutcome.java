package net.tapaal.mcp.verify;

import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The outcome of verifying one query in an agent verification run. Contract for phase 3: produced by the
 * verification runner, read by verifyQueries/getVerificationResults and by getTrace.
 *
 * @param runId          the run this outcome belongs to, e.g. "r3"
 * @param queryUid       the query's uid, e.g. "q28"
 * @param queryName      the query's name when the run started
 * @param status         where the query is
 * @param result         one line for the agent when finished, e.g. "satisfied", "not satisfied", "probability 0.42 ± 0.01";
 *                       null while queued or running
 * @param millis         engine running time, or -1 when not finished
 * @param stats          compact statistics text (explored/discovered/stored states, bounds), or null
 * @param trace          the trace, mapped back to {@code traceNetwork}; null when there is none
 * @param traceNetwork   the network the trace's steps refer to (the user's net, or an unfolded copy for colored nets)
 * @param initialMarking the marking the trace starts from (copied when the run started)
 * @param traceOnUnfoldedNet true when the trace refers to an unfolded copy rather than the user's net
 * @param error          a plain explanation when status is ERROR, else null
 * @param traces         for a HyperLTL query, its traces by trace name in TAPAAL's order, as TAPAAL's simulator offers
 *                       them in its "Select a trace" box; null for a single trace. When set, {@code trace} is its first
 *                       value: the trace TAPAAL shows first
 * @param unfolded       for a trace on the unfolded net, the unfolded net the engine made, as TAPAAL opens it in a new
 *                       tab to show the trace there; null otherwise
 */
public record QueryOutcome(
    String runId,
    String queryUid,
    String queryName,
    Status status,
    String result,
    long millis,
    String stats,
    TAPNNetworkTrace trace,
    TimedArcPetriNetNetwork traceNetwork,
    NetworkMarking initialMarking,
    boolean traceOnUnfoldedNet,
    String error,
    Map<String, TAPNNetworkTrace> traces,
    UnfoldedNet unfolded
) {
    public enum Status { QUEUED, RUNNING, FINISHED, ERROR, STOPPED }

    /**
     * The unfolded net a trace on the unfolded net refers to, not opened yet: {@code tab} as the engine's result holds
     * it, and the engine's output, from which TAPAAL adds the bindings to it (RunVerification does the same).
     */
    public record UnfoldedNet(pipe.gui.petrinet.PetriNetTab tab, String rawOutput) {
    }

    /** An outcome without an unfolded net. */
    public QueryOutcome(String runId, String queryUid, String queryName, Status status, String result, long millis, String stats,
                        TAPNNetworkTrace trace, TimedArcPetriNetNetwork traceNetwork, NetworkMarking initialMarking,
                        boolean traceOnUnfoldedNet, String error, Map<String, TAPNNetworkTrace> traces) {
        this(runId, queryUid, queryName, status, result, millis, stats, trace, traceNetwork, initialMarking, traceOnUnfoldedNet, error,
            traces, null);
    }

    /** An outcome with a single trace (or none). */
    public QueryOutcome(String runId, String queryUid, String queryName, Status status, String result, long millis, String stats,
                        TAPNNetworkTrace trace, TimedArcPetriNetNetwork traceNetwork, NetworkMarking initialMarking,
                        boolean traceOnUnfoldedNet, String error) {
        this(runId, queryUid, queryName, status, result, millis, stats, trace, traceNetwork, initialMarking, traceOnUnfoldedNet, error,
            null, null);
    }

    public QueryOutcome {
        traces = traces == null || traces.isEmpty() ? null : Collections.unmodifiableMap(new LinkedHashMap<>(traces));
        if (traces != null && !(trace != null && traces.containsValue(trace))) trace = traces.values().iterator().next();
    }

    /** Whether the query has several traces (HyperLTL: one per trace name). */
    public boolean hasTraces() {
        return traces != null && traces.size() > 1;
    }

    /** This outcome with {@code t} as its trace (one of {@link #traces}), for code that reads one trace. */
    public QueryOutcome withTrace(TAPNNetworkTrace t) {
        return new QueryOutcome(runId, queryUid, queryName, status, result, millis, stats, t, traceNetwork, initialMarking,
            traceOnUnfoldedNet, error, traces, unfolded);
    }
}
