package net.tapaal.mcp.verify;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.NTA.trace.TraceToken;
import dk.aau.cs.model.tapn.HasUid;
import dk.aau.cs.model.tapn.LocalTimedMarking;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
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
import dk.aau.cs.model.tapn.simulation.UntimedTAPNNetworkTrace;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ToolException;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Vector;

/**
 * Turns a verification trace into one that TAPAAL's simulator can load on the user's open net. Agent runs verify
 * a copy of the net, so their traces refer to the copy's objects; this maps every step to the user's net by uid
 * (transitions, places, shared transitions), keeping delays, consumed tokens and colored bindings. Contract for
 * phase 4; implemented by the trace-mapping task. Call on the EDT.
 * <p>
 * Mapping: transitions (a shared transition's firing is its component transition, as in TAPAAL's traces), places
 * and components by uid, or by component and name when the copy has no uids; token ages and lower bounds are kept;
 * colors, color types and variables by name in the user's declarations; delays, loop index and trace type as they
 * are. The mapped trace is then checked against the user's net where that is cheap: its initial marking must be the
 * one the run started from, a firing must take as many tokens from each place as the transition's arcs now take, and
 * every token it consumes and every delay must be possible, as the simulator replays it.
 */
public final class TraceMapper {
    private TraceMapper() {}

    /**
     * The trace of {@code outcome} on {@code userNet}, replayed from the net's current marking (its initial marking
     * while not simulating).
     *
     * @throws ToolException with a plain explanation when it cannot be mapped, e.g. "The trace of q30 (run r3) was
     *     made on the unfolded net; TAPAAL's simulator cannot replay it on the colored net." or "Transition t12 Send,
     *     used in step 4, is no longer in the net (it was deleted after run r3); verify q30 again."
     */
    public static TAPNNetworkTrace toUserNet(QueryOutcome outcome, TimedArcPetriNetNetwork userNet) throws ToolException {
        return toUserNet(outcome, userNet, userNet.marking());
    }

    /**
     * The trace of {@code outcome} on {@code userNet}, checked from {@code start}: the marking the simulator starts
     * from (the Animator's initial marking while simulating).
     */
    public static TAPNNetworkTrace toUserNet(QueryOutcome outcome, TimedArcPetriNetNetwork userNet, NetworkMarking start) throws ToolException {
        String of = outcome.queryUid() + " (run " + outcome.runId() + ")";
        if (outcome.trace() == null || outcome.traceNetwork() == null) {
            throw new ToolException(outcome.queryUid() + " has no trace in run " + outcome.runId() + ".");
        }
        if (outcome.traceOnUnfoldedNet()) {
            throw new ToolException("The trace of " + of + " was made on the unfolded net, so it cannot be used on the colored net. "
                + "startSimulation trace " + outcome.queryUid() + " opens the unfolded net in a new tab with the trace in its simulator, "
                + "as TAPAAL does; or set traceNet to original with setQueryOptions and verify again, so that the engine maps the "
                + "trace back to the colored net.");
        }
        return new Mapper(outcome, userNet).map(start);
    }

    /** "verify q30 again", or for a trace of a workflow analysis "run analyzeWorkflow again". */
    public static String again(QueryOutcome outcome) {
        if (AgentWorkflow.TRACE_NAMES.contains(outcome.queryUid())) return "run analyzeWorkflow again";
        if (net.tapaal.mcp.edit.CheckQueries.isCheckName(outcome.queryUid())) return "verify the check again (checks of verifyQueries)";
        return "verify " + outcome.queryUid() + " again";
    }

    private static String capital(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static final class Mapper {
        private final QueryOutcome outcome;
        private final TimedArcPetriNetNetwork copy;
        private final TimedArcPetriNetNetwork user;
        private final boolean qualify;
        private final Map<Object, Object> mapped = new IdentityHashMap<>();
        /** "used in step 4", or where else the element is used. */
        private String where = "";

        Mapper(QueryOutcome outcome, TimedArcPetriNetNetwork user) {
            this.outcome = outcome;
            this.copy = outcome.traceNetwork();
            this.user = user;
            this.qualify = copy.activeTemplates().size() > 1;
        }

        TAPNNetworkTrace map(NetworkMarking start) throws ToolException {
            TAPNNetworkTrace trace = outcome.trace();
            NetworkMarking initial = null;
            if (outcome.initialMarking() != null) {
                where = "marked at the start of the trace";
                initial = marking(outcome.initialMarking());
                compareInitial(initial, start);
            }

            TAPNNetworkTrace result;
            if (trace instanceof TimedTAPNNetworkTrace timed) {
                var t = new TimedTAPNNetworkTrace(timed.getLoopToIndex());
                t.setTraceType(timed.getTraceType());
                for (TAPNNetworkTraceStep s : steps(trace)) t.add(s);
                result = t;
            } else if (trace instanceof ColoredTAPNNetworkTrace colored) {
                var t = new ColoredTAPNNetworkTrace(colored.getLoopToIndex());
                t.setTraceType(colored.getTraceType());
                for (TAPNNetworkTraceStep s : steps(trace)) t.add(s);
                result = t;
            } else if (trace instanceof UntimedTAPNNetworkTrace) {
                var t = new UntimedTAPNNetworkTrace();
                for (TAPNNetworkTraceStep s : steps(trace)) t.add((TAPNNetworkTimedTransitionStep) s);
                result = t;
            } else {
                throw new ToolException("TAPAAL's simulator cannot load the trace of " + outcome.queryUid() + " (run " + outcome.runId()
                    + "): it is a " + trace.getClass().getSimpleName() + ".");
            }
            if (result.isConcreteTrace()) replay(result, start);
            return result;
        }

        private List<TAPNNetworkTraceStep> steps(TAPNNetworkTrace trace) throws ToolException {
            List<TAPNNetworkTraceStep> steps = new ArrayList<>();
            int n = 0;
            for (TAPNNetworkTraceStep s : trace) {
                where = "used in step " + ++n;
                TAPNNetworkTraceStep m;
                if (s instanceof TAPNNetworkTimeDelayStep delay) {
                    m = new TAPNNetworkTimeDelayStep(delay.getDelay());
                } else if (s instanceof TAPNNetworkColoredTransitionStep colored) {
                    Map<Variable, Color> bindings = new LinkedHashMap<>();
                    for (Map.Entry<Variable, Color> b : colored.getBindings().entrySet()) {
                        bindings.put(variable(b.getKey()), color(b.getValue()));
                    }
                    m = new TAPNNetworkColoredTransitionStep(transition(colored.getTransition()), bindings,
                        colored.getMarking() == null ? null : marking(colored.getMarking()));
                } else if (s instanceof TAPNNetworkTimedTransitionStep firing) {
                    List<TimedToken> consumed = null;
                    if (firing.getConsumedTokens() != null) {
                        consumed = new ArrayList<>();
                        for (TimedToken t : firing.getConsumedTokens()) consumed.add(token(t));
                    }
                    m = new TAPNNetworkTimedTransitionStep(transition(firing.getTransition()), consumed);
                } else {
                    throw new ToolException("Step " + n + " of the trace of " + outcome.queryUid() + " (run " + outcome.runId()
                        + ") is a " + s.getClass().getSimpleName() + ", which TAPAAL's simulator cannot load.");
                }
                if (s.isLoopStep()) m.setLoopStep();
                steps.add(m);
            }
            return steps;
        }

        // ---- elements ----

        private TimedTransition transition(TimedTransition t) throws ToolException {
            TimedTransition u = (TimedTransition) mapped.get(t);
            if (u != null) return u;
            TimedArcPetriNet component = t.model();
            Object found = find(t, () -> {
                TimedArcPetriNet c = component == null ? null : user.getTAPNByName(component.name());
                return c == null ? null : c.getTransitionByName(t.name());
            });
            if (!(found instanceof TimedTransition)) throw missing("Transition " + label(t), t);
            u = (TimedTransition) found;
            if (t.isShared() != u.isShared()) {
                throw changed("Transition " + label(t), u.isShared() ? "it is now shared" : "it is no longer shared");
            }
            if (!u.model().isActive()) {
                throw changed("Transition " + label(t), "its component " + u.model().name() + " is no longer active");
            }
            mapped.put(t, u);
            return u;
        }

        private TimedPlace place(TimedPlace p) throws ToolException {
            TimedPlace u = (TimedPlace) mapped.get(p);
            if (u != null) return u;
            Object found = find(p, () -> {
                if (p.isShared()) return user.getSharedPlaceByName(p.name());
                TimedArcPetriNet c = p instanceof LocalTimedPlace local && local.model() != null ? user.getTAPNByName(local.model().name()) : null;
                return c == null ? null : c.getPlaceByName(p.name());
            });
            if (!(found instanceof TimedPlace)) throw missing("Place " + label(p), p);
            u = (TimedPlace) found;
            if (p.isShared() != u.isShared()) {
                throw changed("Place " + label(p), u.isShared() ? "it is now shared" : "it is no longer shared");
            }
            mapped.put(p, u);
            return u;
        }

        private TimedArcPetriNet component(TimedArcPetriNet c) throws ToolException {
            TimedArcPetriNet u = (TimedArcPetriNet) mapped.get(c);
            if (u != null) return u;
            Object found = find(c, () -> user.getTAPNByName(c.name()));
            if (!(found instanceof TimedArcPetriNet)) throw missing("Component " + uidLabel(c, c.name()), c);
            u = (TimedArcPetriNet) found;
            mapped.put(c, u);
            return u;
        }

        private interface ByName {
            Object find();
        }

        /** The user's element with the copy element's uid; by name only when the copy has no uids. */
        private Object find(HasUid element, ByName byName) {
            String uid = element.getUid();
            if (uid == null) return byName.find();
            Optional<Object> found = Ids.find(user, List.of(), uid);
            return found.orElse(null);
        }

        private TimedToken token(TimedToken t) throws ToolException {
            TimedPlace p = place(t.place());
            Color c = color(t.color());
            return t instanceof TraceToken trace ? new TraceToken(p, t.age(), trace.isGreaterThanOrEqual(), c) : new TimedToken(p, t.age(), c);
        }

        private Variable variable(Variable v) throws ToolException {
            Variable u = user.getVariableByName(v.getName());
            if (u == null) throw missing("Variable " + v.getName(), null);
            return u;
        }

        private Color color(Color c) throws ToolException {
            if (c == null) return null;
            Color u = (Color) mapped.get(c);
            if (u != null) return u;
            String typeName = c.getColorType().getName();
            ColorType type = user.getColorTypeByName(typeName);
            if (type == null && typeName.equals(ColorType.COLORTYPE_DOT.getName())) {
                type = ColorType.COLORTYPE_DOT;
            }
            if (type == null) throw missing("Color type " + typeName, null);
            if (c.getTuple() != null && !c.getTuple().isEmpty()) {
                if (!(type instanceof ProductType product)) throw changed("Color type " + typeName, "it is no longer a product type");
                Vector<Color> parts = new Vector<>();
                for (Color part : c.getTuple()) parts.add(color(part));
                u = product.getColor(parts);
            } else {
                u = type.getColorByName(c.getColorName());
                if (u == null) throw missing("Color " + c.getColorName() + " of " + typeName, null);
            }
            mapped.put(c, u);
            return u;
        }

        /** The copy's marking on the user's net; the user's active components without tokens get an empty marking. */
        private NetworkMarking marking(NetworkMarking m) throws ToolException {
            NetworkMarking result = new NetworkMarking();
            List<TimedToken> tokens = new ArrayList<>();
            for (Map.Entry<TimedArcPetriNet, LocalTimedMarking> e : m.getMarkingMap().entrySet()) {
                TimedArcPetriNet c = component(e.getKey());
                if (result.getMarkingFor(c) == null) result.addMarking(c, new LocalTimedMarking());
                for (List<TimedToken> list : e.getValue().getPlacesToTokensMap().values()) {
                    for (TimedToken t : list) tokens.add(token(t));
                }
            }
            for (List<TimedToken> list : m.getSharedPlacesTokens().values()) {
                for (TimedToken t : list) tokens.add(token(t));
            }
            for (TimedArcPetriNet c : user.activeTemplates()) {
                if (result.getMarkingFor(c) == null) result.addMarking(c, new LocalTimedMarking());
            }
            for (TimedToken t : tokens) result.add(t);
            return result;
        }

        // ---- checks ----

        /** The simulator starts from the user's marking, so the trace only fits when that is the one the run started from. */
        private void compareInitial(NetworkMarking initial, NetworkMarking start) throws ToolException {
            List<String> differences = new ArrayList<>();
            for (TimedPlace p : userPlaces()) {
                List<TimedToken> then = tokensIn(initial, p);
                List<TimedToken> now = tokensIn(start, p);
                if (sameTokens(then, now)) continue;
                differences.add(label(p) + " had " + count(then) + ", now " + count(now)
                    + (then.size() == now.size() ? " with other ages or colors" : ""));
            }
            if (differences.isEmpty()) return;
            int shown = Math.min(3, differences.size());
            throw new ToolException("The marking of the net is not the one run " + outcome.runId() + " started from: "
                + String.join("; ", differences.subList(0, shown)) + (differences.size() > shown ? "; and " + (differences.size() - shown) + " more places" : "")
                + ". The simulator starts from the net's current marking, so the trace of " + outcome.queryUid()
                + " cannot be replayed on it; " + again(outcome) + ".");
        }

        private List<TimedPlace> userPlaces() {
            Map<TimedPlace, Boolean> places = new IdentityHashMap<>();
            List<TimedPlace> result = new ArrayList<>();
            for (TimedArcPetriNet c : user.activeTemplates()) {
                for (TimedPlace p : c.places()) {
                    if (places.put(p, true) == null) result.add(p);
                }
            }
            for (TimedPlace p : user.sharedPlaces()) {
                if (places.put(p, true) == null) result.add(p);
            }
            return result;
        }

        private static boolean sameTokens(List<TimedToken> a, List<TimedToken> b) {
            if (a.size() != b.size()) return false;
            List<TimedToken> left = new ArrayList<>(b);
            for (TimedToken t : a) {
                if (!left.remove(t)) return false;
            }
            return true;
        }

        private static String count(List<TimedToken> tokens) {
            return tokens.size() + (tokens.size() == 1 ? " token" : " tokens");
        }

        /**
         * Replays the mapped trace from {@code start} as the Animator does (each step's performStepFrom; a colored
         * firing's own marking), failing where the Animator would: a firing taking a different number of tokens from a
         * place than the transition's arcs now take, a consumed token that is not there, or a delay an invariant forbids.
         */
        private void replay(TAPNNetworkTrace trace, NetworkMarking start) throws ToolException {
            NetworkMarking marking = start;
            int n = 0;
            for (TAPNNetworkTraceStep step : trace) {
                n++;
                if (step instanceof TAPNNetworkColoredTransitionStep colored) {
                    marking = colored.getMarking();
                    if (marking == null) return; // TAPAAL's interactive engine computes it when the simulator loads the trace
                    continue;
                }
                if (marking == null) return;
                try {
                    if (step instanceof TAPNNetworkTimedTransitionStep firing && firing.getConsumedTokens() != null) {
                        checkArcs(firing, n);
                        checkConsumable(marking, firing.getConsumedTokens());
                    }
                    marking = step.performStepFrom(marking);
                } catch (RuntimeException e) {
                    String what = step instanceof TAPNNetworkTimeDelayStep d ? "the delay " + d.getDelay().stripTrailingZeros().toPlainString()
                        : "firing " + label(((TAPNNetworkTimedTransitionStep) step).getTransition());
                    throw new ToolException("Step " + n + " of the trace of " + outcome.queryUid() + " (run " + outcome.runId() + "), "
                        + what + ", is not possible in the net as it is now" + (e.getMessage() == null ? "" : " (" + e.getMessage() + ")")
                        + "; the net was changed after run " + outcome.runId() + ". " + capital(again(outcome)) + ".");
                }
            }
        }

        /** The tokens a firing takes per place must be what the (shared) transition's input and transport arcs take now. */
        private void checkArcs(TAPNNetworkTimedTransitionStep firing, int n) throws ToolException {
            TimedTransition t = firing.getTransition();
            List<TimedTransition> parts = new ArrayList<>();
            if (t.isShared()) {
                for (TimedTransition part : t.sharedTransition().transitions()) {
                    if (part.model().isActive()) parts.add(part);
                }
            } else {
                parts.add(t);
            }
            Map<TimedPlace, Integer> expected = new IdentityHashMap<>();
            for (TimedTransition part : parts) {
                for (TimedInputArc a : part.getInputArcs()) expected.merge(a.source(), a.getWeight().value(), Integer::sum);
                for (TransportArc a : part.getTransportArcsGoingThrough()) expected.merge(a.source(), a.getWeight().value(), Integer::sum);
            }
            Map<TimedPlace, Integer> taken = new IdentityHashMap<>();
            for (TimedToken token : firing.getConsumedTokens()) taken.merge(token.place(), 1, Integer::sum);
            for (TimedPlace p : union(expected, taken)) {
                int arcs = expected.getOrDefault(p, 0);
                int trace = taken.getOrDefault(p, 0);
                if (arcs != trace) {
                    throw new ToolException("Transition " + label(t) + ", fired in step " + n + " of the trace of " + outcome.queryUid()
                        + " (run " + outcome.runId() + "), now takes " + arcs + (arcs == 1 ? " token" : " tokens") + " from " + label(p)
                        + " but took " + trace + " in the trace; the net was changed after run " + outcome.runId() + ". " + capital(again(outcome))
                        + ".");
                }
            }
        }

        private static List<TimedPlace> union(Map<TimedPlace, Integer> a, Map<TimedPlace, Integer> b) {
            List<TimedPlace> places = new ArrayList<>(a.keySet());
            for (TimedPlace p : b.keySet()) if (!a.containsKey(p)) places.add(p);
            return places;
        }

        /**
         * Firing removes each consumed token the way LocalTimedMarking.remove does (an equal token, or for an engine's
         * TraceToken the first one at least as old) and silently skips a missing one; the Animator reports that as an error.
         */
        private void checkConsumable(NetworkMarking before, List<TimedToken> consumed) {
            Map<TimedPlace, List<TimedToken>> left = new IdentityHashMap<>();
            for (TimedToken token : consumed) {
                List<TimedToken> tokens = left.computeIfAbsent(token.place(), p -> new ArrayList<>(tokensIn(before, p)));
                if (tokens.remove(token)) continue;
                TimedToken older = token instanceof TraceToken
                    ? tokens.stream().filter(t -> t.age().compareTo(token.age()) >= 0).findFirst().orElse(null)
                    : null;
                if (older == null) {
                    throw new IllegalStateException(label(token.place()) + " has no token of age "
                        + token.age().stripTrailingZeros().toPlainString() + " to consume");
                }
                tokens.remove(older);
            }
        }

        private static List<TimedToken> tokensIn(NetworkMarking marking, TimedPlace p) {
            if (p instanceof LocalTimedPlace local && marking.getMarkingFor(local.model()) == null) return List.of();
            return marking.getTokensFor(p);
        }

        // ---- messages ----

        private ToolException missing(String element, HasUid copyElement) {
            String merged = copyElement == null || copyElement.getUid() == null ? null : user.mergedInto(copyElement.getUid());
            String how = merged != null ? "it was merged into " + merged : "it was deleted";
            return new ToolException(element + ", " + where + " of the trace of " + outcome.queryUid() + ", is no longer in the net ("
                + how + " after run " + outcome.runId() + "); " + again(outcome) + ".");
        }

        private ToolException changed(String element, String how) {
            return new ToolException(element + ", " + where + " of the trace of " + outcome.queryUid() + ", was changed after run "
                + outcome.runId() + " (" + how + "); " + again(outcome) + ".");
        }

        /** "t12 Send", "t12 Sender.Send" when the net has several components, or the shared transition "s3 Sync". */
        private String label(TimedTransition t) {
            if (t.isShared()) return uidLabel(t.sharedTransition(), t.sharedTransition().name());
            return uidLabel(t, qualify && t.model() != null ? t.model().name() + "." + t.name() : t.name());
        }

        private String label(TimedPlace p) {
            return uidLabel(p, qualify && p instanceof LocalTimedPlace local && local.model() != null ? local.model().name() + "." + p.name() : p.name());
        }

        private static String uidLabel(HasUid element, String name) {
            return element.getUid() == null ? name : element.getUid() + " " + name;
        }
    }
}
