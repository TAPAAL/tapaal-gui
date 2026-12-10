package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsExpression;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Keeps the SMC observations of the queries in step with a command that replaces a place:
 * {@link #replacePlace} makes the observations watch the replacement, and {@link #restore} gives each changed
 * observation back the expression it had before.
 */
final class ObservationsChange {
    private final Map<Observation, ObsExpression> before = new IdentityHashMap<>();

    /** Replaces {@code toReplace} in the query's observations; true if one of them watched it. */
    boolean replacePlace(TAPNQuery query, TimedPlace toReplace, TimedPlace replacement, TimedArcPetriNet tapn) {
        boolean changed = false;
        for (Observation obs : query.getSmcSettings().getObservations()) {
            ObsExpression watched = obs.getExpression() == null ? null : obs.getExpression().deepCopy(); // replacePlace may change it in place
            if (obs.replacePlace(toReplace, replacement, tapn)) {
                changed = true;
                before.putIfAbsent(obs, watched);
            }
        }
        return changed;
    }

    /** Gives the observations {@link #replacePlace} changed their expressions back. */
    void restore() {
        before.forEach(Observation::setExpression);
        before.clear();
    }
}
