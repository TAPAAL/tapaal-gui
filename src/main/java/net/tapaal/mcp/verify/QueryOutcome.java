package net.tapaal.mcp.verify;

import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;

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
    String error
) {
    public enum Status { QUEUED, RUNNING, FINISHED, ERROR, STOPPED }
}
