package net.tapaal.mcp.model;

import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.util.Optional;

/**
 * Stable, document-unique ids ("uids") for agent tools. Contract for phase 1; implemented by the ids task.
 * A uid is a kind prefix plus a number from one counter per document: p (place, incl. shared places),
 * t (transition), s (shared transition), a (arc: input, output, inhibitor, or a whole transport arc),
 * c (component), q (query). Example: "p12". Uids are saved in the file, never change and are never reused.
 * Call on the EDT.
 */
public final class Ids {
    private Ids() {}

    /** The uid of a place, transition, shared transition, arc or component of {@code net}, assigning one if it has none yet. */
    public static String of(TimedArcPetriNetNetwork net, Object element) {
        throw new UnsupportedOperationException("implemented by the ids task");
    }

    /** The uid of a query of the document whose network is {@code net}, assigning one if it has none yet. */
    public static String of(TimedArcPetriNetNetwork net, TAPNQuery query) {
        throw new UnsupportedOperationException("implemented by the ids task");
    }

    /** The element with this uid (a model object, or a TAPNQuery from {@code queries}), if it exists. */
    public static Optional<Object> find(TimedArcPetriNetNetwork net, Iterable<TAPNQuery> queries, String uid) {
        throw new UnsupportedOperationException("implemented by the ids task");
    }
}
