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

    /**
     * The production source: the stable uids of {@link Ids} for the document whose network is {@code network}. It knows
     * the network's elements as they were at its first use, so a whole-net loop asks in constant time per element
     * rather than searching the net for each; an element added since is checked as {@link Ids#of} does. Use one for
     * one answer, not across edits that delete elements.
     */
    static IdSource forNetwork(TimedArcPetriNetNetwork network) {
        return new IdSource() {
            private java.util.Set<Object> members;

            @Override
            public String of(Object element) {
                if (members == null) members = Ids.members(network);
                if (members.contains(element)) return Ids.ofMember(network, element);
                return Ids.of(network, element);
            }

            @Override
            public String ofQuery(TAPNQuery query) {
                return Ids.of(network, query);
            }
        };
    }
}
