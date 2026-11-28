package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.translations.ReductionOption;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Changes a tab's query list from {@code before} to {@code after}: adds, deletes and moves queries and sets each
 * query's name, property, active flag and the verification options the query dialog derives from the property. TAPAAL
 * has no undoable command for editing a query, so editQueries and replaceText record their whole change with this one.
 *
 * <p>Undo and redo apply only this command's own changes to the list as it is then, because the user may have changed
 * queries since without an undo step (adding one, editing one in the dialog, which replaces the query object, or
 * (de)activating components). Queries this command added are removed by identity; deleted ones go back after the
 * query that preceded them (or at their old position); fields are set only on queries still in the list, and only
 * those this command changed; a moved query goes back after its old neighbour only while both are still there. Every
 * other query stays as it is.
 *
 * <p>A query this command adds or deletes is the query with its uid: the dialog replaces the object when the user edits
 * it but keeps the uid. Taking such a query out (undoing its add, redoing its delete) takes out whichever object has
 * its uid, the user's replacement too, since the query is the one this command created or deleted; putting it back puts
 * back exactly the object taken out, with the fields it had then, so a later command that recorded the replacement
 * still finds it. Nothing is put in while a query with the same uid is in the list, so uids never repeat.
 */
final class SetQueriesCommand implements Command {
    /** The verification options the query dialog adjusts when the query text changes. */
    record Options(ReductionOption reduction, TAPNQuery.SearchOption search, TAPNQuery.TraceOption trace, boolean timeDarts,
                   boolean stubborn, boolean explicitSearch, boolean symmetry, boolean overApproximation, boolean tar) {
        static Options of(TAPNQuery q) {
            return new Options(q.getReductionOption(), q.getSearchOption(), q.getTraceOption(), q.useTimeDarts(),
                q.isStubbornReductionEnabled(), q.useExplicitSearch(), q.useSymmetry(), q.useOverApproximation(),
                q.isTarOptionEnabled());
        }

        void applyTo(TAPNQuery q) {
            q.setReductionOption(reduction);
            q.setSearchOption(search);
            q.setTraceOption(trace);
            q.setUseTimeDarts(timeDarts);
            q.setUseStubbornReduction(stubborn);
            q.setUseExplicitSearch(explicitSearch);
            q.setUseSymmetry(symmetry);
            q.setUseOverApproximation(overApproximation);
            q.setUseTarOption(tar);
        }
    }

    /** A query with the fields this command sets. */
    record State(TAPNQuery query, String name, TCTLAbstractProperty property, boolean active, Options options) {
        static State of(TAPNQuery query) {
            return new State(query, query.getName(), query.getProperty(), query.isActive(), Options.of(query));
        }

        /** Sets the fields in which this state differs from {@code from} (a state of the same query). */
        void applyChangesFrom(State from) {
            if (from == null || !name.equals(from.name)) query.setName(name);
            if (from == null || property != from.property) query.setProperty(property);
            if (from == null || active != from.active) query.setActive(active);
            if (from == null || !options.equals(from.options)) options.applyTo(query);
        }
    }

    private final PetriNetTab tab;
    private final List<State> before;
    private final List<State> after;
    /** For each of this command's queries that undo or redo took out, the object taken out (the user's replacement, if any). */
    private final Map<TAPNQuery, TAPNQuery> takenOut = new IdentityHashMap<>();

    SetQueriesCommand(PetriNetTab tab, List<State> before, List<State> after) {
        this.tab = tab;
        this.before = List.copyOf(before);
        this.after = List.copyOf(after);
    }

    @Override
    public void redo() {
        change(before, after);
    }

    @Override
    public void undo() {
        change(after, before);
    }

    /** Applies the change from {@code from} to {@code to} to the tab's current query list. */
    private void change(List<State> from, List<State> to) {
        Map<TAPNQuery, State> fromStates = new IdentityHashMap<>();
        for (State s : from) fromStates.put(s.query(), s);
        Set<TAPNQuery> inTo = Collections.newSetFromMap(new IdentityHashMap<>());
        for (State s : to) inTo.add(s.query());
        Map<TAPNQuery, TAPNQuery> fromNeighbour = keptPredecessors(from, inTo);
        Map<TAPNQuery, TAPNQuery> toNeighbour = keptPredecessors(to, fromStates.keySet());

        List<TAPNQuery> list = new ArrayList<>();
        tab.queries().forEach(list::add);
        for (State s : from) {
            if (inTo.contains(s.query())) continue;
            int at = find(list, s.query());
            if (at >= 0) takenOut.put(s.query(), list.remove(at));
        }
        for (int i = 0; i < to.size(); i++) {
            State s = to.get(i);
            TAPNQuery q = s.query();
            TAPNQuery previous = i == 0 ? null : to.get(i - 1).query();
            State old = fromStates.get(q);
            if (old == null) {
                // added (or, on undo, deleted by this command): after the query before it, else at its position
                if (find(list, q) >= 0) { // a query with its uid is there already
                    takenOut.remove(q);
                    continue;
                }
                TAPNQuery back = takenOut.containsKey(q) ? takenOut.remove(q) : q;
                int at = previous == null ? 0 : find(list, previous) + 1;
                if (previous != null && at == 0) at = Math.min(i, list.size());
                list.add(at, back);
                if (back == q) s.applyChangesFrom(null);
                continue;
            }
            if (indexOf(list, q) < 0) continue; // the user removed or replaced it since
            s.applyChangesFrom(old);
            if (fromNeighbour.get(q) == toNeighbour.get(q)) continue; // not moved by this command
            if (previous == null) {
                remove(list, q);
                list.add(0, q);
            } else if (indexOf(list, previous) >= 0) {
                remove(list, q);
                list.add(indexOf(list, previous) + 1, q);
            }
        }
        tab.getQueryPane().setQueries(list);
        tab.updateQueryList();
    }

    /** For each query of {@code states} that is in {@code kept}, the kept query just before it (null for the first). */
    private static Map<TAPNQuery, TAPNQuery> keptPredecessors(List<State> states, Set<TAPNQuery> kept) {
        Map<TAPNQuery, TAPNQuery> result = new IdentityHashMap<>();
        TAPNQuery previous = null;
        for (State s : states) {
            if (!kept.contains(s.query())) continue;
            result.put(s.query(), previous);
            previous = s.query();
        }
        return result;
    }

    private static int indexOf(List<TAPNQuery> list, TAPNQuery q) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == q) return i;
        }
        return -1;
    }

    /** The index of {@code q} in {@code list}, else of the query with its uid (which replaced it), else -1. */
    private static int find(List<TAPNQuery> list, TAPNQuery q) {
        int i = indexOf(list, q);
        if (i >= 0 || q.getUid() == null) return i;
        for (int j = 0; j < list.size(); j++) {
            if (q.getUid().equals(list.get(j).getUid())) return j;
        }
        return -1;
    }

    private static void remove(List<TAPNQuery> list, TAPNQuery q) {
        int i = indexOf(list, q);
        if (i >= 0) list.remove(i);
    }
}
