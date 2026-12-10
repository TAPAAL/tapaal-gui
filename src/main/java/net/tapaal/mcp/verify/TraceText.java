package net.tapaal.mcp.verify;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.NTA.trace.TraceToken;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.simulation.ColoredTAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.tools.ToolException;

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
 * A verification trace as text for an LLM reader, one page of steps at a time. Markings are computed by replaying the
 * steps from the outcome's initial marking, the way the Animator does ({@link TAPNNetworkTraceStep#performStepFrom};
 * colored steps carry their own marking).
 * <p>
 * Format choices, to keep pages small and readable: a full marking (only places with tokens) at the start of each page
 * and at the end of the trace; after a firing only the places it changed ("0" when it emptied one); after a delay
 * only the new time, as a delay ages every token by the same amount. {@code full} adds the full marking after every step.
 * Places and transitions are named "uid name" ("Component.name" when the net has several components).
 */
public final class TraceText {
    public static final int DEFAULT_PAGE_SIZE = 25;
    public static final int MAX_PAGE_SIZE = 100;

    private final QueryOutcome outcome;
    private final IdSource ids;
    private final List<TAPNNetworkTraceStep> steps = new ArrayList<>();
    /** Real-valued time and token ages: a concrete trace of a timed net. */
    private final boolean timed;
    private final boolean concrete;
    private final boolean qualify;
    private final List<TimedPlace> places = new ArrayList<>();
    /** A colored firing without its marking: the engine gave only the binding, and TAPAAL could not compute the marking. */
    private final boolean coloredMarkingsMissing;

    private TraceText(QueryOutcome outcome, IdSource ids) {
        this.outcome = outcome;
        this.ids = ids;
        TAPNNetworkTrace trace = outcome.trace();
        trace.forEach(steps::add);
        TimedArcPetriNetNetwork network = outcome.traceNetwork();
        concrete = trace.isConcreteTrace();
        timed = concrete && network.isTimed();
        List<TimedArcPetriNet> active = network.activeTemplates();
        qualify = active.size() > 1;
        Set<TimedPlace> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TimedArcPetriNet c : active) {
            for (TimedPlace p : c.places()) {
                if (seen.add(p)) places.add(p);
            }
        }
        for (TimedPlace p : network.sharedPlaces()) {
            if (seen.add(p)) places.add(p);
        }
        coloredMarkingsMissing = steps.stream().anyMatch(s -> s instanceof TAPNNetworkColoredTransitionStep c && c.getMarking() == null);
    }

    /**
     * One page of the trace of {@code outcome}, which must have one.
     *
     * @param ids      the uids of the trace network's elements, or null to name them by name only (an unfolded net)
     * @param page     0-based page
     * @param pageSize steps per page, 1 to {@link #MAX_PAGE_SIZE}
     * @param full     show the full marking after every step
     * @throws ToolException when the page does not exist
     */
    public static String render(QueryOutcome outcome, IdSource ids, int page, int pageSize, boolean full) throws ToolException {
        return new TraceText(outcome, ids).render(page, pageSize, full);
    }

    private String render(int page, int pageSize, boolean full) throws ToolException {
        int n = steps.size();
        int pages = Math.max(1, (n + pageSize - 1) / pageSize);
        if (page < 0 || page >= pages) {
            throw new ToolException("There is no page " + page + ": the trace has " + n + (n == 1 ? " step" : " steps") + ", "
                + (pages == 1 ? "1 page (page 0)" : pages + " pages (0-" + (pages - 1) + ")") + " of " + pageSize + " steps.");
        }
        int first = page * pageSize;
        int end = Math.min(n, first + pageSize);
        int loopTo = loopToIndex();
        boolean delayForever = traceType() == TraceType.EG_DELAY_FOREVER;

        StringBuilder out = new StringBuilder();
        out.append("Trace for ").append(outcome.queryUid()).append(" \"").append(outcome.queryName()).append("\" (run ")
            .append(outcome.runId());
        if (outcome.result() != null) out.append(", ").append(outcome.result());
        out.append("): ").append(n).append(n == 1 ? " step" : " steps");
        if (loopTo >= 0) out.append(", then loops back to step ").append(loopTo + 1).append(" (infinite trace)");
        if (delayForever) out.append(", then time passes forever (infinite trace)");
        if (outcome.traceOnUnfoldedNet()) out.append(", on the unfolded net");
        out.append(".\n");
        if (outcome.traceOnUnfoldedNet()) {
            out.append("The engine unfolded the colored net, so places and transitions are those of the unfolded net, "
                + "named after your places and transitions and their colors. startSimulation trace ")
                .append(net.tapaal.mcp.edit.CheckQueries.isCheckName(outcome.queryUid()) ? outcome.queryUid() + " runId " + outcome.runId() : outcome.queryUid())
                .append(" opens the unfolded net with this trace in a new tab; with traceNet original in setQueryOptions the engine "
                + "maps traces back to the colored net.\n");
        }
        if (coloredMarkingsMissing) {
            out.append("The engine reports only the bindings for traces in the original colored net, and TAPAAL could not "
                + "compute the markings, so markings after colored firings are not available.\n");
        }
        if (!concrete) {
            out.append("This is an untimed trace: TAPAAL gives the order of the firings but not the delays between them, "
                + "so markings show token counts only.\n");
        }
        out.append(timed
            ? "Markings list places with tokens and the token ages. After a firing only the places it changed are listed "
                + "(0 = now empty); a delay makes every token older by its amount.\n"
            : "Markings list places with tokens. After a firing only the places it changed are listed (0 = now empty).\n");

        // Replay from the start up to the page's first step.
        NetworkMarking marking = outcome.initialMarking();
        String unknownReason = null;
        BigDecimal time = BigDecimal.ZERO;
        for (int i = 0; i < first; i++) {
            TAPNNetworkTraceStep step = steps.get(i);
            if (step instanceof TAPNNetworkTimeDelayStep delay) time = time.add(delay.getDelay());
            Replayed r = replay(marking, step);
            marking = r.marking;
            if (r.reason != null) unknownReason = r.reason;
        }
        if (first == 0) {
            out.append("Initial marking: ").append(fullMarking(marking)).append('\n');
        } else {
            out.append("Marking before step ").append(first + 1);
            if (timed) out.append(" (time ").append(number(time)).append(')');
            out.append(": ").append(marking == null ? "unknown" : fullMarking(marking)).append('\n');
        }

        for (int i = first; i < end; i++) {
            TAPNNetworkTraceStep step = steps.get(i);
            out.append(i + 1).append(". ");
            Replayed r = replay(marking, step);
            if (step instanceof TAPNNetworkTimeDelayStep delay) {
                time = time.add(delay.getDelay());
                out.append("delay ").append(number(delay.getDelay()));
                if (timed) out.append(" (time ").append(number(time)).append(')');
                if (full || r.marking == null && !coloredMarkingsMissing) out.append(" → ").append(after(r, unknownReason, null, true));
            } else {
                out.append(stepText(step));
                if (r.marking != null || !coloredMarkingsMissing) out.append(" → ").append(after(r, unknownReason, marking, full));
            }
            if (i == loopTo) out.append("  [the loop starts here]");
            out.append('\n');
            if (r.reason != null) unknownReason = r.reason;
            marking = r.marking;
        }

        if (end == n) {
            if (loopTo >= 0) {
                out.append("After step ").append(n).append(" the trace loops back to step ").append(loopTo + 1)
                    .append(": steps ").append(loopTo + 1).append('-').append(n).append(" repeat forever.\n");
            } else if (delayForever) {
                out.append("After step ").append(n).append(timed ? " (time " + number(time) + ")" : "")
                    .append(" time passes forever and no transition fires.\n");
            } else {
                out.append("End of trace").append(timed ? " at time " + number(time) : "").append(".\n");
            }
            if (!full || n == 0) {
                out.append("Final marking: ").append(marking == null ? "unknown" : fullMarking(marking)).append('\n');
            }
        }
        if (n > 0) {
            out.append("Steps ").append(first + 1).append('-').append(end).append(" of ").append(n).append(" (page ").append(page)
                .append(pages == 1 ? ", the only page" : " of pages 0-" + (pages - 1)).append(')');
            if (page + 1 < pages) out.append("; next: getTrace with page=").append(page + 1);
            out.append(".\n");
        }
        return out.toString();
    }

    private record Replayed(NetworkMarking marking, String reason) {
    }

    /** The marking after {@code step}; null with a reason when it cannot be computed. */
    private Replayed replay(NetworkMarking before, TAPNNetworkTraceStep step) {
        if (step instanceof TAPNNetworkColoredTransitionStep colored) {
            return new Replayed(colored.getMarking(), null); // without its marking, the header says so once
        }
        if (before == null) return new Replayed(null, null);
        try {
            if (!concrete && step instanceof TAPNNetworkTimedTransitionStep firing) {
                return new Replayed(fireCounting(before, firing.getTransition()), null);
            }
            if (step instanceof TAPNNetworkTimedTransitionStep firing && firing.getConsumedTokens() != null) {
                checkConsumable(before, firing.getConsumedTokens());
            }
            return new Replayed(step.performStepFrom(before), null);
        } catch (RuntimeException e) {
            return new Replayed(null, "the engine's trace does not match the net" + (e.getMessage() == null ? "" : " (" + e.getMessage() + ")"));
        }
    }

    /**
     * Firing removes each consumed token the way LocalTimedMarking.remove does (an equal token, or for an engine's
     * TraceToken the first one at least as old) and silently skips a missing one; the Animator reports that as an error
     * (checkTokensRemoved), and so does this.
     */
    private static void checkConsumable(NetworkMarking before, List<TimedToken> consumed) {
        Map<TimedPlace, List<TimedToken>> left = new IdentityHashMap<>();
        for (TimedToken token : consumed) {
            List<TimedToken> tokens = left.computeIfAbsent(token.place(), p -> new ArrayList<>(tokensIn(before, p)));
            if (tokens.remove(token)) continue;
            TimedToken older = token instanceof TraceToken
                ? tokens.stream().filter(t -> t.age().compareTo(token.age()) >= 0).findFirst().orElse(null)
                : null;
            if (older == null) throw new IllegalStateException(token.place().name() + " has no token of age " + age(token) + " to consume");
            tokens.remove(older);
        }
    }

    /** Fires by token counts only (an untimed trace has no consumed tokens): takes any tokens, produces tokens of age 0. */
    private static NetworkMarking fireCounting(NetworkMarking before, TimedTransition transition) {
        NetworkMarking next = before.clone();
        List<TimedTransition> parts = new ArrayList<>();
        if (transition.isShared()) {
            for (TimedTransition t : transition.sharedTransition().transitions()) {
                if (t.model().isActive()) parts.add(t);
            }
        } else {
            parts.add(transition);
        }
        List<TimedToken> produced = new ArrayList<>();
        for (TimedTransition t : parts) {
            for (TimedInputArc a : t.getInputArcs()) take(next, a.source(), a.getWeight().value());
            for (TransportArc a : t.getTransportArcsGoingThrough()) {
                for (TimedToken token : take(next, a.source(), a.getWeight().value())) {
                    produced.add(new TimedToken(a.destination(), token.age(), token.color()));
                }
            }
            for (TimedOutputArc a : t.getOutputArcs()) {
                for (int i = 0; i < a.getWeight().value(); i++) {
                    produced.add(new TimedToken(a.destination(), BigDecimal.ZERO, a.destination().getColorType().getFirstColor()));
                }
            }
        }
        produced.forEach(next::add);
        return next;
    }

    private static List<TimedToken> take(NetworkMarking marking, TimedPlace place, int count) {
        List<TimedToken> available = new ArrayList<>(marking.getTokensFor(place));
        if (available.size() < count) {
            throw new IllegalStateException(place.name() + " has " + available.size() + " tokens but the firing needs " + count);
        }
        List<TimedToken> taken = available.subList(0, count);
        taken.forEach(marking::remove);
        return taken;
    }

    /** "fire t5 Send (consumes p3 Ready (age 1.5))" or "fire t5 Send with x = red, y = 2". */
    private String stepText(TAPNNetworkTraceStep step) {
        StringBuilder s = new StringBuilder("fire ");
        if (step instanceof TAPNNetworkColoredTransitionStep colored) {
            s.append(transitionLabel(colored.getTransition()));
            List<Map.Entry<Variable, Color>> bindings = new ArrayList<>(colored.getBindings().entrySet());
            bindings.sort(Comparator.comparing(e -> e.getKey().getName()));
            List<String> parts = new ArrayList<>();
            for (Map.Entry<Variable, Color> b : bindings) parts.add(b.getKey().getName() + " = " + b.getValue());
            if (!parts.isEmpty()) s.append(" with ").append(String.join(", ", parts));
        } else if (step instanceof TAPNNetworkTimedTransitionStep firing) {
            s.append(transitionLabel(firing.getTransition()));
            List<TimedToken> consumed = firing.getConsumedTokens();
            if (consumed != null && !consumed.isEmpty()) {
                Map<TimedPlace, List<TimedToken>> byPlace = new LinkedHashMap<>();
                for (TimedToken t : consumed) byPlace.computeIfAbsent(t.place(), k -> new ArrayList<>()).add(t);
                List<String> parts = new ArrayList<>();
                byPlace.forEach((place, tokens) -> parts.add(consumed(place, tokens)));
                s.append(" (consumes ").append(String.join(", ", parts)).append(')');
            }
        } else {
            s.append(step);
        }
        return s.toString();
    }

    /** The marking after a step: the changed places, or the full marking. */
    private String after(Replayed r, String earlierReason, NetworkMarking before, boolean full) {
        if (r.marking == null) {
            if (r.reason != null) return "marking unknown: " + r.reason;
            return "marking unknown" + (earlierReason == null ? "" : " (see above)");
        }
        if (full || before == null) return "marking: " + fullMarking(r.marking);
        List<String> changed = new ArrayList<>();
        for (TimedPlace p : places) {
            List<TimedToken> was = tokensIn(before, p);
            List<TimedToken> now = tokensIn(r.marking, p);
            if (!tokens(p, was).equals(tokens(p, now))) {
                changed.add(placeLabel(p) + ": " + (now.isEmpty() ? "0" : tokens(p, now)));
            }
        }
        return changed.isEmpty() ? "marking unchanged" : String.join(", ", changed);
    }

    private String fullMarking(NetworkMarking marking) {
        List<String> parts = new ArrayList<>();
        for (TimedPlace p : places) {
            List<TimedToken> tokens = tokensIn(marking, p);
            if (!tokens.isEmpty()) parts.add(placeLabel(p) + ": " + tokens(p, tokens));
        }
        return parts.isEmpty() ? "no tokens" : String.join(", ", parts);
    }

    private static List<TimedToken> tokensIn(NetworkMarking marking, TimedPlace p) {
        if (p instanceof LocalTimedPlace local && marking.getMarkingFor(local.model()) == null) return List.of();
        return marking.getTokensFor(p);
    }

    /**
     * Tokens of one place: "3", "2 (ages 0, 1.5 ×2)" with ages sorted, "1 (age ≥ 4)" for an engine's lower bound,
     * colored "2'red + 1'blue" or, timed, "1'red@0 + 1'red@1.5" (the getModel syntax).
     */
    private String tokens(TimedPlace place, List<TimedToken> tokens) {
        if (isColored(place)) {
            Map<String, Integer> groups = new LinkedHashMap<>();
            for (TimedToken t : tokens) groups.merge(t.color() + (timed ? "@" + age(t) : ""), 1, Integer::sum);
            List<String> parts = new ArrayList<>();
            groups.forEach((key, count) -> parts.add(count + "'" + key));
            return String.join(" + ", parts);
        }
        if (!timed) return Integer.toString(tokens.size());
        return tokens.size() + " (" + ages(tokens) + ")";
    }

    /** Consumed tokens of one place: "p3 Ready (age 1.5)", "p7 Buf ×2 (ages 0, 1.5)", colored "p2 In: 1'a". */
    private String consumed(TimedPlace place, List<TimedToken> tokens) {
        if (isColored(place)) return placeLabel(place) + ": " + tokens(place, tokens);
        return placeLabel(place) + (tokens.size() > 1 ? " ×" + tokens.size() : "") + (timed ? " (" + ages(tokens) + ")" : "");
    }

    /** "age 0", "ages 0, 1.5 ×2": sorted, with a count for repeated ages. */
    private static String ages(List<TimedToken> tokens) {
        List<TimedToken> sorted = new ArrayList<>(tokens);
        sorted.sort(Comparator.comparing(TimedToken::age));
        Map<String, Integer> byAge = new LinkedHashMap<>();
        for (TimedToken t : sorted) byAge.merge(age(t), 1, Integer::sum);
        List<String> parts = new ArrayList<>();
        byAge.forEach((age, count) -> parts.add(count == 1 || byAge.size() == 1 ? age : age + " ×" + count));
        return (byAge.size() == 1 ? "age " : "ages ") + String.join(", ", parts);
    }

    private static boolean isColored(TimedPlace place) {
        return place.getColorType() != null && !ColorType.COLORTYPE_DOT.getName().equals(place.getColorType().getName());
    }

    private static String age(TimedToken t) {
        String age = number(t.age());
        return t instanceof TraceToken trace && trace.isGreaterThanOrEqual() ? "≥ " + age : age;
    }

    private static String number(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private String placeLabel(TimedPlace p) {
        String name = qualify && p instanceof LocalTimedPlace local && local.model() != null ? local.model().name() + "." + p.name() : p.name();
        String uid = uid(p);
        return uid == null ? name : uid + " " + name;
    }

    private String transitionLabel(TimedTransition t) {
        if (t.isShared()) {
            String uid = uid(t.sharedTransition());
            return (uid == null ? "" : uid + " ") + t.sharedTransition().name();
        }
        String name = qualify && t.model() != null ? t.model().name() + "." + t.name() : t.name();
        String uid = uid(t);
        return uid == null ? name : uid + " " + name;
    }

    /** The uid, or null without ids or when the element is no longer part of the net. */
    private String uid(Object element) {
        if (ids == null) return null;
        try {
            return ids.of(element);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private int loopToIndex() {
        int loopTo = -1;
        if (outcome.trace() instanceof TimedTAPNNetworkTrace t) loopTo = t.getLoopToIndex();
        if (outcome.trace() instanceof ColoredTAPNNetworkTrace t) loopTo = t.getLoopToIndex();
        return loopTo < steps.size() ? loopTo : -1;
    }

    private TraceType traceType() {
        if (outcome.trace() instanceof TimedTAPNNetworkTrace t) return t.getTraceType();
        if (outcome.trace() instanceof ColoredTAPNNetworkTrace t) return t.getTraceType();
        return null;
    }
}
