package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Keeps the queries' lists of discrete inclusion places in step with a command that replaces or removes a place:
 * {@link #apply} replaces the place (or removes it, when there is no replacement) in every list that has it, and
 * {@link #restore} puts back exactly the lists as they were before.
 */
final class InclusionPlacesChange {
    private final Map<TAPNQuery, List<TimedPlace>> before = new IdentityHashMap<>();

    /** @param replacement the place that takes the place of {@code place} in the lists, or null to remove it */
    void apply(Iterable<TAPNQuery> queries, TimedPlace place, TimedPlace replacement) {
        change(queries, place, replacement, true);
    }

    /**
     * Adds {@code added} just before {@code place} in every list that has {@code place}, which stays; places added so one
     * after the other keep their order.
     */
    void addBefore(Iterable<TAPNQuery> queries, TimedPlace place, TimedPlace added) {
        change(queries, place, added, false);
    }

    private void change(Iterable<TAPNQuery> queries, TimedPlace place, TimedPlace replacement, boolean remove) {
        before.clear();
        if (queries == null) return;
        for (TAPNQuery query : queries) {
            if (query.inclusionPlaces() == null) continue;
            List<TimedPlace> list = query.inclusionPlaces().inclusionPlaces();
            if (!list.contains(place)) continue;
            before.put(query, new ArrayList<>(list));
            int at = list.indexOf(place);
            if (remove) list.removeIf(p -> p == place || p.equals(place));
            if (replacement != null && !list.contains(replacement)) list.add(Math.min(at, list.size()), replacement);
        }
    }

    /** The queries of the tab, as they are when the command runs (the tab hands out a copy of its list each time). */
    static Iterable<TAPNQuery> current(Supplier<Iterable<TAPNQuery>> queries) {
        return queries == null ? null : queries.get();
    }

    /** Puts back the lists {@link #apply} changed. Call after the query fields have been restored. */
    void restore() {
        for (Map.Entry<TAPNQuery, List<TimedPlace>> e : before.entrySet()) {
            if (e.getKey().inclusionPlaces() == null) continue;
            List<TimedPlace> list = e.getKey().inclusionPlaces().inclusionPlaces();
            list.clear();
            list.addAll(e.getValue());
        }
        before.clear();
    }
}
