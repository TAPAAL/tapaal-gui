package net.tapaal.mcp.verify;

import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import net.tapaal.mcp.tools.ToolException;

/**
 * Turns a verification trace into one that TAPAAL's simulator can load on the user's open net. Agent runs verify
 * a copy of the net, so their traces refer to the copy's objects; this maps every step to the user's net by uid
 * (transitions, places, shared transitions), keeping delays, consumed tokens and colored bindings. Contract for
 * phase 4; implemented by the trace-mapping task. Call on the EDT.
 */
public final class TraceMapper {
    private TraceMapper() {}

    /**
     * The trace of {@code outcome} on {@code userNet}.
     *
     * @throws ToolException with a plain explanation when it cannot be mapped, e.g. "The trace of q30 (run r3) was
     *     made on the unfolded net; TAPAAL's simulator cannot replay it on the colored net." or "Transition t12 Send,
     *     used in step 4, is no longer in the net (it was deleted after run r3); verify q30 again."
     */
    public static TAPNNetworkTrace toUserNet(QueryOutcome outcome, TimedArcPetriNetNetwork userNet) throws ToolException {
        throw new UnsupportedOperationException("implemented by the trace-mapping task");
    }
}
