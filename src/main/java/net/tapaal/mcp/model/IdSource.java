package net.tapaal.mcp.model;

import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

/**
 * Gives the uid of a model element. The building blocks (summary, problems, resolver) depend on this
 * interface instead of {@link Ids} so they can run headless with any uid scheme.
 */
public interface IdSource {
    /** The uid of a place, transition, shared transition, arc, component (TimedArcPetriNet) or annotation note. */
    String of(Object element);

    /** The uid of a query. */
    String ofQuery(TAPNQuery query);

    /** The production source: the stable uids of {@link Ids} for the document whose network is {@code network}. */
    static IdSource forNetwork(TimedArcPetriNetNetwork network) {
        return new IdSource() {
            @Override
            public String of(Object element) {
                return Ids.of(network, element);
            }

            @Override
            public String ofQuery(TAPNQuery query) {
                return Ids.of(network, query);
            }
        };
    }
}
