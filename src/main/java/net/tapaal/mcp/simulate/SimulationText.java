package net.tapaal.mcp.simulate;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.util.IntervalOperations;
import net.tapaal.mcp.model.IdSource;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.animation.Animator;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The simulator's live state as text, in the style of TraceText: places and transitions as "uid name"
 * ("Component.name" when several components are active), tokens as "2 (ages 0, 1.5 ×2)" or, colored, "2'red + 1'blue"
 * ("1'red@0" when timed). Reads the Animator and the net every time; call on the EDT.
 */
final class SimulationText {
    static final int HISTORY_SHOWN = 10;
    static final int BINDINGS_SHOWN = 3;

    private final PetriNetTab tab;
    private final Animator animator;
    private final IdSource ids;
    private final boolean timed;
    private final boolean colored;
    private final boolean qualify;
    private final List<TimedPlace> places = new ArrayList<>();
    private final List<TimedTransition> transitions = new ArrayList<>();

    SimulationText(PetriNetTab tab) {
        this.tab = tab;
        this.animator = tab.getAnimator();
        this.ids = IdSource.forNetwork(tab.network());
        this.timed = tab.getLens().isTimed();
        this.colored = tab.getLens().isColored();
        List<TimedArcPetriNet> active = tab.network().activeTemplates();
        qualify = active.size() > 1;
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TimedArcPetriNet c : active) {
            for (TimedPlace p : c.places()) {
                if (seen.add(p)) places.add(p);
            }
            for (TimedTransition t : c.transitions()) {
                // one member stands for a shared transition
                if (seen.add(t.isShared() ? t.sharedTransition() : t)) transitions.add(t);
            }
        }
        for (TimedPlace p : tab.network().sharedPlaces()) {
            if (seen.add(p) && tab.network().isSharedPlaceUsedInTemplates((dk.aau.cs.model.tapn.SharedPlace) p)) places.add(p);
        }
    }

    /** The active transitions, a shared transition once (by one of its members). */
    List<TimedTransition> transitions() {
        return transitions;
    }

    /** The full state for getSimulationState and the end of every simulating answer. */
    String state() {
        StringBuilder out = new StringBuilder();
        List<TAPNNetworkTraceStep> history = animator.getActionHistory();
        int now = animator.getCurrentMarkingIndex();
        out.append("Simulation mode: step ").append(now).append(" of ").append(history.size());
        if (timed) out.append(", time ").append(number(timeAt(now)));
        out.append('.');
        if (!colored) out.append(" Token choice: ").append(tokenChoice()).append('.');
        out.append('\n');
        if (animator.getTrace() != null) {
            out.append(now < history.size()
                ? "A trace is loaded: steps " + (now + 1) + "-" + history.size() + " are its steps ahead; goToStep follows it. "
                : "A trace is loaded and you are at its end" + (SimulatingTools.continuesForever(animator.getTrace())
                    ? " of its listed steps; it goes on (" + (SimulatingTools.loops(animator.getTrace()) ? "repeating its loop" : "delaying forever")
                        + "), and goToStep or fire and delay along it continue it. " : ". "));
            out.append("fire and delay only follow its next step; randomSteps is refused while it is loaded; to simulate freely call "
                + "stopSimulation, then startSimulation without trace.\n");
            String shown = SimulatingTools.shownTraceName(tab);
            if (shown != null) {
                out.append("Loaded traces (one per trace of the HyperLTL query): ")
                    .append(SimulatingTools.tracesText(animator.getTraceMap(), shown))
                    .append("; goToStep traceName shows another, as the simulator's \"Select a trace\" box does.\n");
            }
        } else if (animator.isDisplayingUntimedTrace()) {
            out.append("An untimed trace is loaded (the user loaded it); fire follows it, and a firing that does not is refused.\n");
        } else if (now < history.size()) {
            out.append("Steps ").append(now + 1).append('-').append(history.size())
                .append(" are ahead (the simulation went back); goToStep returns to them, and the next fire or delay replaces them.\n");
        }
        out.append("Marking: ").append(marking(tab.network().marking())).append('\n');
        appendEnabled(out);
        out.append(history(history, now));
        return out.toString();
    }

    String tokenChoice() {
        var mode = animator.getFiringmode();
        return mode == null ? "manual (the user chose it)" : mode.toString().toLowerCase();
    }

    private void appendEnabled(StringBuilder out) {
        List<String> enabled = new ArrayList<>();
        List<String> later = new ArrayList<>();
        List<String> urgent = new ArrayList<>();
        if (colored && !animator.isUsingInteractiveEngine()) {
            out.append(SimulatingTools.ENGINE_STOPPED).append('\n');
        } else if (colored) {
            Map<String, List<Map<Variable, Color>>> now = byLabel(animator.getValidBindings());
            Map<String, List<Map<Variable, Color>>> after = byLabel(animator.getDelayEnabledBindings());
            for (TimedTransition t : transitions) {
                String label = transitionLabel(t);
                if (now.containsKey(label)) {
                    enabled.add(label + " (" + bindings(now.get(label)) + ")");
                    if (t.isUrgent()) urgent.add(label);
                } else if (timed && after.containsKey(label)) {
                    later.add(label + " " + bindingDelays(t, after.get(label)));
                }
            }
        } else {
            for (TimedTransition t : transitions) {
                if (t.isEnabled()) {
                    enabled.add(transitionLabel(t));
                    if (t.isUrgent()) urgent.add(transitionLabel(t));
                } else if (timed) {
                    TimeInterval d = t.getdInterval();
                    if (d != null) later.add(transitionLabel(t) + " after a delay in " + interval(d));
                }
            }
        }
        out.append("Enabled now: ").append(enabled.isEmpty() ? "none" : String.join(", ", enabled)).append('\n');
        if (timed) {
            if (!later.isEmpty()) out.append("Enabled after a delay: ").append(String.join(", ", later)).append('\n');
            if (!urgent.isEmpty()) {
                out.append("Time cannot pass: urgent ").append(String.join(", ", urgent)).append(urgent.size() == 1 ? " is" : " are")
                    .append(" enabled.\n");
            } else {
                String max = maxDelay();
                out.append(max == null ? "Time can pass without limit.\n" : "Time can pass by " + max + ".\n");
            }
        }
        if (enabled.isEmpty() && later.isEmpty() && animator.isUsingInteractiveEngine() == colored) {
            out.append(timed ? "Deadlock: no transition is enabled now or after any delay.\n" : "Deadlock: no transition is enabled.\n");
        }
    }

    /** "at most 2 (invariant of p2 P2: <= 5)", "less than 1.5 (...)", or null when no invariant limits delays. */
    String maxDelay() {
        NetworkMarking marking = tab.network().marking();
        BigDecimal best = null;
        boolean strict = false;
        TimedPlace limiting = null;
        TimeInvariant limit = null;
        for (TimedPlace p : places) {
            for (TimedToken token : tokensIn(marking, p)) {
                TimeInvariant inv = p.invariantFor(token.color());
                if (inv.upperBound() instanceof Bound.InfBound) continue;
                BigDecimal left = IntervalOperations.getRatBound(inv.upperBound()).getBound().subtract(token.age());
                boolean s = !inv.isUpperNonstrict();
                if (best == null || left.compareTo(best) < 0 || left.compareTo(best) == 0 && s && !strict) {
                    best = left;
                    strict = s;
                    limiting = p;
                    limit = inv;
                }
            }
        }
        if (best == null) return null;
        return (strict ? "less than " : "at most ") + number(best.max(BigDecimal.ZERO)) + " (invariant of " + placeLabel(limiting) + ": "
            + limit + ")";
    }

    /** Places with tokens, or "no tokens". */
    String marking(NetworkMarking marking) {
        List<String> parts = new ArrayList<>();
        for (TimedPlace p : places) {
            List<TimedToken> tokens = tokensIn(marking, p);
            if (!tokens.isEmpty()) parts.add(placeLabel(p) + ": " + tokens(p, tokens));
        }
        return parts.isEmpty() ? "no tokens" : String.join(", ", parts);
    }

    private String history(List<TAPNNetworkTraceStep> history, int now) {
        if (history.isEmpty()) return "History: no steps yet.\n";
        int first = Math.max(0, history.size() - HISTORY_SHOWN);
        if (now < first + 1) first = Math.max(0, now - 1); // keep the current step in view
        int end = Math.min(history.size(), first + HISTORY_SHOWN);
        StringBuilder out = new StringBuilder("History (steps ").append(first + 1).append('-').append(end).append(" of ")
            .append(history.size()).append("; step 0 is the initial marking):\n");
        BigDecimal time = timeAt(first);
        for (int i = first; i < end; i++) {
            TAPNNetworkTraceStep step = history.get(i);
            if (step instanceof TAPNNetworkTimeDelayStep delay) time = time.add(delay.getDelay());
            out.append("  ").append(i + 1).append(". ").append(stepText(step, time));
            if (i + 1 == now) out.append("  <- now");
            out.append('\n');
        }
        return out.toString();
    }

    /** "delay 2 (time 2)", "fire t1 T0 (consumes p1 Start (age 2))", "fire t3 Send with x = red". */
    String stepText(TAPNNetworkTraceStep step, BigDecimal timeAfter) {
        if (step instanceof TAPNNetworkTimeDelayStep delay) {
            return "delay " + number(delay.getDelay()) + (timeAfter == null ? "" : " (time " + number(timeAfter) + ")");
        }
        if (step instanceof TAPNNetworkColoredTransitionStep c) {
            String b = binding(c.getBindings());
            return "fire " + transitionLabel(c.getTransition()) + (b.isEmpty() ? "" : " with " + b);
        }
        if (step instanceof TAPNNetworkTimedTransitionStep f) {
            StringBuilder s = new StringBuilder("fire ").append(transitionLabel(f.getTransition()));
            List<TimedToken> consumed = f.getConsumedTokens();
            if (consumed != null && !consumed.isEmpty()) {
                Map<TimedPlace, List<TimedToken>> byPlace = new LinkedHashMap<>();
                for (TimedToken t : consumed) byPlace.computeIfAbsent(t.place(), k -> new ArrayList<>()).add(t);
                List<String> parts = new ArrayList<>();
                byPlace.forEach((place, tokens) -> parts.add(placeLabel(place) + (tokens.size() > 1 ? " ×" + tokens.size() : "")
                    + (timed ? " (" + ages(tokens) + ")" : "")));
                s.append(" (consumes ").append(String.join(", ", parts)).append(')');
            }
            return s.toString();
        }
        return step.toString();
    }

    /** The global time after {@code steps} steps of the history. */
    BigDecimal timeAt(int steps) {
        BigDecimal time = BigDecimal.ZERO;
        List<TAPNNetworkTraceStep> history = animator.getActionHistory();
        for (int i = 0; i < steps && i < history.size(); i++) {
            if (history.get(i) instanceof TAPNNetworkTimeDelayStep delay) time = time.add(delay.getDelay());
        }
        return time;
    }

    /** Bindings grouped by the label of their transition (members of a shared transition together). */
    Map<String, List<Map<Variable, Color>>> byLabel(Map<TimedTransition, List<Map<Variable, Color>>> map) {
        Map<String, List<Map<Variable, Color>>> result = new LinkedHashMap<>();
        if (map == null) return result;
        for (var e : map.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            result.computeIfAbsent(transitionLabel(e.getKey()), k -> new ArrayList<>()).addAll(e.getValue());
        }
        return result;
    }

    /** "x = red, y = 2; x = blue, y = 1; +4 more" */
    static String bindings(List<Map<Variable, Color>> list) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < list.size() && i < BINDINGS_SHOWN; i++) {
            String b = binding(list.get(i));
            parts.add(b.isEmpty() ? "no variables" : b);
        }
        if (list.size() > BINDINGS_SHOWN) parts.add("+" + (list.size() - BINDINGS_SHOWN) + " more");
        return String.join("; ", parts);
    }

    /** "x = red, y = 2", sorted by variable name. */
    static String binding(Map<Variable, Color> binding) {
        List<Map.Entry<Variable, Color>> entries = new ArrayList<>(binding.entrySet());
        entries.sort(Comparator.comparing(e -> e.getKey().getName()));
        List<String> parts = new ArrayList<>();
        for (var e : entries) parts.add(e.getKey().getName() + " = " + e.getValue());
        return String.join(", ", parts);
    }

    private String bindingDelays(TimedTransition t, List<Map<Variable, Color>> list) {
        Map<Map<Variable, Color>, BigDecimal> delays = new LinkedHashMap<>();
        var all = animator.getBindingDelays();
        if (all != null) {
            for (var e : all.entrySet()) {
                if (transitionLabel(e.getKey()).equals(transitionLabel(t)) && e.getValue() != null) delays.putAll(e.getValue());
            }
        }
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < list.size() && i < BINDINGS_SHOWN; i++) {
            BigDecimal d = delays.get(list.get(i));
            String b = binding(list.get(i));
            parts.add((d == null ? "after a delay" : "after " + number(d)) + (b.isEmpty() ? "" : " with " + b));
        }
        if (list.size() > BINDINGS_SHOWN) parts.add("+" + (list.size() - BINDINGS_SHOWN) + " more");
        return "(" + String.join("; ", parts) + ")";
    }

    /** "[1.5, 3]", "(0, inf)". */
    static String interval(TimeInterval i) {
        String lower = number(IntervalOperations.getRatBound(i.lowerBound()).getBound());
        String upper = i.upperBound() instanceof Bound.InfBound ? "inf" : number(IntervalOperations.getRatBound(i.upperBound()).getBound());
        return (i.isLowerBoundNonStrict() ? "[" : "(") + lower + ", " + upper + (i.isUpperBoundNonStrict() ? "]" : ")");
    }

    private static List<TimedToken> tokensIn(NetworkMarking marking, TimedPlace p) {
        if (p instanceof LocalTimedPlace local && marking.getMarkingFor(local.model()) == null) return List.of();
        return marking.getTokensFor(p);
    }

    private String tokens(TimedPlace place, List<TimedToken> tokens) {
        if (isColored(place)) {
            Map<String, Integer> groups = new LinkedHashMap<>();
            for (TimedToken t : tokens) groups.merge(t.color() + (timed ? "@" + number(t.age()) : ""), 1, Integer::sum);
            List<String> parts = new ArrayList<>();
            groups.forEach((key, count) -> parts.add(count + "'" + key));
            return String.join(" + ", parts);
        }
        if (!timed) return Integer.toString(tokens.size());
        return tokens.size() + " (" + ages(tokens) + ")";
    }

    static String ages(List<TimedToken> tokens) {
        List<TimedToken> sorted = new ArrayList<>(tokens);
        sorted.sort(Comparator.comparing(TimedToken::age));
        Map<String, Integer> byAge = new LinkedHashMap<>();
        for (TimedToken t : sorted) byAge.merge(number(t.age()), 1, Integer::sum);
        List<String> parts = new ArrayList<>();
        byAge.forEach((age, count) -> parts.add(count == 1 || byAge.size() == 1 ? age : age + " ×" + count));
        return (byAge.size() == 1 ? "age " : "ages ") + String.join(", ", parts);
    }

    private static boolean isColored(TimedPlace place) {
        return place.getColorType() != null && !ColorType.COLORTYPE_DOT.getName().equals(place.getColorType().getName());
    }

    static String number(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    String placeLabel(TimedPlace p) {
        String name = qualify && p instanceof LocalTimedPlace local && local.model() != null ? local.model().name() + "." + p.name() : p.name();
        String uid = uid(p);
        return uid == null ? name : uid + " " + name;
    }

    String transitionLabel(TimedTransition t) {
        if (t.isShared()) {
            String uid = uid(t.sharedTransition());
            return (uid == null ? "" : uid + " ") + t.sharedTransition().name();
        }
        String name = qualify && t.model() != null ? t.model().name() + "." + t.name() : t.name();
        String uid = uid(t);
        return uid == null ? name : uid + " " + name;
    }

    private String uid(Object element) {
        try {
            return ids.of(element);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
