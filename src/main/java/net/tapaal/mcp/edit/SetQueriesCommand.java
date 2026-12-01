package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.SMCSettings;
import dk.aau.cs.verification.SMCTraceType;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsExpression;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
    /**
     * The query's verification options: those the query dialog adjusts when the query text changes, and the {@link More}
     * options setQueryOptions sets.
     */
    record Options(ReductionOption reduction, TAPNQuery.SearchOption search, TAPNQuery.TraceOption trace, boolean timeDarts,
                   boolean stubborn, boolean explicitSearch, boolean symmetry, boolean overApproximation, boolean tar, More more) {
        static Options of(TAPNQuery q) {
            return new Options(q.getReductionOption(), q.getSearchOption(), q.getTraceOption(), q.useTimeDarts(),
                q.isStubbornReductionEnabled(), q.useExplicitSearch(), q.useSymmetry(), q.useOverApproximation(),
                q.isTarOptionEnabled(), More.of(q));
        }

        /** These options with {@code observations} as the SMC observations. */
        Options withObservations(List<Obs> observations) {
            Smc s = more.smc;
            Smc smc = new Smc(s.type, s.parallel, s.traces, s.traceType, s.granularity, s.maxGranularity, s.timeBound, s.stepBound,
                s.confidence, s.precision, s.falsePositives, s.falseNegatives, s.indifference, s.probability, s.compareToFloat,
                s.numericPrecision, s.seed, List.copyOf(observations));
            More m = more;
            return new Options(reduction, search, trace, timeDarts, stubborn, explicitSearch, symmetry, overApproximation, tar,
                new More(m.capacity, m.oldCapacity, m.gcd, m.pTrie, m.discreteInclusion, m.inclusion, m.overApproximationEnabled,
                    m.underApproximationEnabled, m.denominator, m.reduction, m.coloredReduction, m.siphonTrap, m.queryReduction,
                    m.tarjan, m.partitioning, m.colorFixpoint, m.symmetricVars, m.traceInOriginalNet, m.raw, m.rawOptions, smc));
        }

        /** Sets these options on {@code q}; its observations only when {@code observations}, else it keeps its own list. */
        void applyTo(TAPNQuery q, boolean observations) {
            q.setReductionOption(reduction);
            q.setSearchOption(search);
            q.setTraceOption(trace);
            q.setUseTimeDarts(timeDarts);
            q.setUseStubbornReduction(stubborn);
            q.setUseExplicitSearch(explicitSearch);
            q.setUseSymmetry(symmetry);
            q.setUseOverApproximation(overApproximation);
            q.setUseTarOption(tar);
            more.applyTo(q, observations);
        }
    }

    /** The other options of the query dialog that setQueryOptions sets. */
    record More(int capacity, Integer oldCapacity, boolean gcd, boolean pTrie, boolean discreteInclusion, Inclusion inclusion,
                boolean overApproximationEnabled, boolean underApproximationEnabled, int denominator, boolean reduction,
                boolean coloredReduction, boolean siphonTrap, boolean queryReduction, boolean tarjan, boolean partitioning,
                boolean colorFixpoint, boolean symmetricVars, boolean traceInOriginalNet, boolean raw, String rawOptions, Smc smc) {
        static More of(TAPNQuery q) {
            return new More(q.getCapacity(), q.getOldCapacity(), q.gcdSetting(), q.usePTrie(), q.discreteInclusion(),
                Inclusion.of(q), q.isOverApproximationEnabled(), q.isUnderApproximationEnabled(), q.approximationDenominator(), q.useReduction(),
                q.useColoredReduction(), q.isSiphontrapEnabled(), q.isQueryReductionEnabled(), q.isTarjan(), q.usePartitioning(),
                q.useColorFixpoint(), q.useSymmetricVars(), q.traceInOriginalNet(), q.getRawVerification(),
                q.getRawVerificationPrompt(), Smc.of(q));
        }

        void applyTo(TAPNQuery q, boolean observations) {
            q.setCapacity(capacity);
            q.setOldCapacity(oldCapacity);
            q.setUseGCD(gcd);
            q.setUsePTrie(pTrie);
            q.setDiscreteInclusion(discreteInclusion);
            inclusion.applyTo(q);
            q.setUseOverApproximationEnabled(overApproximationEnabled);
            q.setUseUnderApproximationEnabled(underApproximationEnabled);
            q.setApproximationDenominator(denominator);
            q.setUseReduction(reduction);
            q.setUseColoredReduction(coloredReduction);
            q.setUseSiphontrap(siphonTrap);
            q.setUseQueryReduction(queryReduction);
            q.setUseTarjan(tarjan);
            q.setUsePartitioning(partitioning);
            q.setUseColorFixpoint(colorFixpoint);
            q.setUseSymmetricVars(symmetricVars);
            q.setTraceInOriginalNet(traceInOriginalNet);
            q.setRawVerification(raw);
            q.setRawVerificationPrompt(rawOptions);
            smc.applyTo(q, observations);
        }
    }

    /**
     * The places of discrete inclusion (the query dialog's Choose Inclusion Places): all places, or the chosen ones in
     * the dialog's order. TAPAAL changes the list in place (deleting a place or a component), so the snapshot keeps a
     * copy; setting it gives the query a new {@link InclusionPlaces}, only when its current one differs.
     */
    record Inclusion(boolean all, List<TimedPlace> places) {
        static Inclusion of(TAPNQuery q) {
            InclusionPlaces i = q.inclusionPlaces();
            if (i == null || i.inclusionOption() == InclusionPlaces.InclusionPlacesOption.AllPlaces) return new Inclusion(true, List.of());
            return new Inclusion(false, Collections.unmodifiableList(new ArrayList<>(i.inclusionPlaces()))); // a loaded list may hold null
        }

        void applyTo(TAPNQuery q) {
            if (equals(of(q))) return;
            q.setInclusionPlaces(all ? new InclusionPlaces()
                : new InclusionPlaces(InclusionPlaces.InclusionPlacesOption.UserSpecified, new ArrayList<>(places)));
        }
    }

    /**
     * One SMC observation as it was: the object and the values of its fields. TAPAAL changes observation objects in place
     * (the observation dialogs, sharing a place), so the snapshot keeps the values; putting it back puts back the same
     * object (other commands, e.g. DeleteTimedPlaceCommand, find it by identity) with these values. Two snapshots are
     * equal when they are of the same object with the same name, monitoring and expression (compared as saved).
     */
    record Obs(Observation observation, String name, boolean enabled, ObsExpression expression) {
        static Obs of(Observation o) {
            return new Obs(o, o.getName(), o.isEnabled(), o.getExpression().deepCopy());
        }

        void applyTo() {
            observation.setName(name);
            observation.setEnabled(enabled);
            observation.setExpression(expression.deepCopy());
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Obs o && o.observation == observation && o.name.equals(name) && o.enabled == enabled
                && o.expression.toXml().equals(expression.toXml());
        }

        @Override
        public int hashCode() {
            return Objects.hash(System.identityHashCode(observation), name, enabled, expression.toXml());
        }
    }

    /**
     * The statistical model checking options. Their settings object is copied, not shared, so that a later change of the
     * query's settings does not change this snapshot. The observations are kept as values ({@link Obs}).
     */
    record Smc(TAPNQuery.VerificationType type, boolean parallel, int traces, SMCTraceType traceType, int granularity,
               boolean maxGranularity, int timeBound, int stepBound, float confidence, float precision, float falsePositives,
               float falseNegatives, float indifference, float probability, boolean compareToFloat, long numericPrecision,
               Optional<Long> seed, List<Obs> observations) {
        static Smc of(TAPNQuery q) {
            SMCSettings s = q.getSmcSettings() == null ? SMCSettings.Default() : q.getSmcSettings();
            return new Smc(q.getVerificationType(), q.isParallel(), q.getNumberOfTraces(), q.getSmcTraceType(), q.getGranularity(),
                q.isMaxGranularity(), s.timeBound, s.stepBound, s.confidence, s.estimationIntervalWidth, s.falsePositives,
                s.falseNegatives, s.indifferenceWidth, s.geqThan, s.compareToFloat, s.getNumericPrecision(), s.getSmcSeed(),
                s.getObservations() == null ? List.of() : s.getObservations().stream().map(Obs::of).toList());
        }

        /**
         * Sets these options on {@code q}. Its observation list is the same list object afterwards; when {@code
         * observations}, it is set to this snapshot's observations, else it is left as it is (the user may have changed it
         * in TAPAAL since this snapshot).
         */
        void applyTo(TAPNQuery q, boolean observations) {
            List<Observation> live = q.getSmcSettings() == null ? null : q.getSmcSettings().getObservations();
            if (live == null) live = new ArrayList<>();
            if (observations) {
                live.clear();
                for (Obs o : this.observations) {
                    o.applyTo();
                    live.add(o.observation());
                }
            }
            q.setVerificationType(type);
            q.setParallel(parallel);
            q.setNumberOfTraces(traces);
            q.setSmcTraceType(traceType);
            q.setGranularity(granularity);
            q.setMaxGranularity(maxGranularity);
            SMCSettings s = new SMCSettings();
            s.timeBound = timeBound;
            s.stepBound = stepBound;
            s.confidence = confidence;
            s.estimationIntervalWidth = precision;
            s.falsePositives = falsePositives;
            s.falseNegatives = falseNegatives;
            s.indifferenceWidth = indifference;
            s.geqThan = probability;
            s.compareToFloat = compareToFloat;
            s.setNumericPrecision(numericPrecision);
            s.setSmcSeed(seed);
            s.setObservations(live);
            q.setSmcSettings(s);
        }
    }

    /** A query with the fields this command sets; {@code traces} is a HyperLTL query's trace list (else null). */
    record State(TAPNQuery query, String name, TCTLAbstractProperty property, boolean active, Options options, List<String> traces) {
        /** A state whose trace list is the query's current one. */
        State(TAPNQuery query, String name, TCTLAbstractProperty property, boolean active, Options options) {
            this(query, name, property, active, options, query.getTraceList() == null ? null : List.copyOf(query.getTraceList()));
        }

        static State of(TAPNQuery query) {
            return new State(query, query.getName(), query.getProperty(), query.isActive(), Options.of(query));
        }

        /** Sets the fields in which this state differs from {@code from} (a state of the same query). */
        void applyChangesFrom(State from) {
            if (from == null || !name.equals(from.name)) query.setName(name);
            if (from == null || property != from.property) query.setProperty(property);
            if (from == null || active != from.active) query.setActive(active);
            if (from == null || !options.equals(from.options)) {
                options.applyTo(query, from == null || !options.more().smc().observations().equals(from.options.more().smc().observations()));
            }
            if (from == null || !Objects.equals(traces, from.traces)) query.setTraceList(traces == null ? null : new ArrayList<>(traces));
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
