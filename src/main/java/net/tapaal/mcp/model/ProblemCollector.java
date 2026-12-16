package net.tapaal.mcp.model;

import dk.aau.cs.TCTL.TCTLAFNode;
import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLDeadlockNode;
import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.TCTLEGNode;
import dk.aau.cs.TCTL.TCTLNotNode;
import dk.aau.cs.TCTL.TCTLPlaceNode;
import dk.aau.cs.TCTL.CTLParsing.TAPAALCTLQueryParser;
import dk.aau.cs.TCTL.HyperLTLParsing.TAPAALHyperLTLQueryParser;
import dk.aau.cs.TCTL.LTLParsing.TAPAALLTLQueryParser;
import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.TCTL.SMCParsing.TAPAALSMCQueryParser;
import dk.aau.cs.TCTL.visitors.FixAbbrivPlaceNames;
import dk.aau.cs.TCTL.visitors.FixAbbrivTransitionNames;
import dk.aau.cs.TCTL.visitors.HyperLTLTraceNameVisitor;
import dk.aau.cs.TCTL.visitors.PlaceNodeCollectorVisitor;
import dk.aau.cs.TCTL.visitors.VerifyPlaceNamesVisitor;
import dk.aau.cs.TCTL.visitors.VerifyTransitionNamesVisitor;
import dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Expressions.AllExpression;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.CPN.Expressions.ColorExpression;
import dk.aau.cs.model.CPN.Expressions.NumberOfExpression;
import dk.aau.cs.model.CPN.Expressions.TupleExpression;
import dk.aau.cs.model.CPN.Expressions.UserOperatorExpression;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.CPN.GuardExpressionParser.GuardExpressionParser;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.ConstantBound;
import dk.aau.cs.model.tapn.ConstantWeight;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SMCUserDefinedDistribution;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.Weight;
import dk.aau.cs.util.Tuple;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.model.ModelViolation;
import net.tapaal.gui.petrinet.verification.EngineFeature;
import net.tapaal.gui.petrinet.verification.EngineSupportOptions;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.UPPAALBroadcastDegree2Options;
import net.tapaal.gui.petrinet.verification.UPPAALBroadcastOptions;
import net.tapaal.gui.petrinet.verification.UPPAALCombiOptions;
import net.tapaal.gui.petrinet.verification.UPPAALOptimizedStandardOptions;
import net.tapaal.gui.petrinet.verification.UPPAALStandardOptions;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.gui.petrinet.verification.VerifyDTAPNEngineOptions;
import net.tapaal.gui.petrinet.verification.VerifyPNEngineOptions;
import net.tapaal.gui.petrinet.verification.VerifyTAPNEngineOptions;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Collects the problems TAPAAL itself checks, without the GUI: element names, constant references,
 * urgency and shared-element rules of the editor, colored guards and arc expressions, and queries
 * (parsing with the parser the query dialog uses for the lens, unknown places/transitions/colors,
 * game restrictions, and engine support as checked when a net is opened). Never throws: a check
 * that crashes becomes an "internal check failed" problem.
 */
public final class ProblemCollector {
    private static final Pattern NAME = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");

    private final NetDocument doc;
    private final IdSource ids;
    private final List<Problem> problems = new ArrayList<>();

    private ProblemCollector(NetDocument doc, IdSource ids) {
        this.doc = doc;
        this.ids = ids;
    }

    public static List<Problem> collect(NetDocument doc, IdSource ids) {
        var collector = new ProblemCollector(doc, ids);
        collector.run("names and shared elements", collector::checkDocument);
        for (TimedArcPetriNet c : doc.components()) {
            collector.run("component " + c.name(), () -> collector.checkComponent(c));
        }
        for (TAPNQuery q : doc.queries()) {
            collector.run("query " + q.getName(), () -> collector.checkQuery(q));
        }
        return collector.problems;
    }

    /** "No problems." or "Problems (2):" followed by one line per problem. */
    public static String render(List<Problem> problems, boolean multipleComponents) {
        if (problems.isEmpty()) return "No problems.\n";
        StringBuilder out = new StringBuilder("Problems (").append(problems.size()).append("):\n");
        for (Problem p : problems) {
            out.append("  ").append(p.severity());
            if (p.uid() != null) out.append(' ').append(p.uid());
            if (p.name() != null) out.append(' ').append(p.name());
            if (multipleComponents && p.component() != null) out.append(" in ").append(p.component());
            out.append(": ").append(p.message()).append('\n');
        }
        return out.toString();
    }

    private void run(String what, Runnable check) {
        try {
            check.run();
        } catch (VirtualMachineError e) {
            if (!(e instanceof StackOverflowError)) throw e;
            problems.add(Problem.error("internal check failed: " + what + ": stack overflow", null, null, null));
        } catch (Throwable e) {
            problems.add(Problem.error("internal check failed: " + what + ": " + e, null, null, null));
        }
    }

    // ---------------------------------------------------------------- document

    private void checkDocument() {
        TimedArcPetriNetNetwork network = doc.network();
        Map<String, Integer> componentNames = new HashMap<>();
        for (TimedArcPetriNet c : doc.components()) componentNames.merge(c.name(), 1, Integer::sum);
        for (TimedArcPetriNet c : doc.components()) {
            if (componentNames.get(c.name()) > 1) {
                problems.add(Problem.error("another component has the same name", ids.of(c), c.name(), null));
            }
        }

        Set<String> sharedNames = new HashSet<>();
        for (SharedPlace p : network.sharedPlaces()) {
            checkName(p.name(), ids.of(p), null, true);
            checkConstant(p.invariant() == null ? null : p.invariant().upperBound(), ids.of(p), p.name(), null);
            if (!sharedNames.add(p.name())) {
                problems.add(Problem.error("another shared place or transition has the same name", ids.of(p), p.name(), null));
            }
        }
        for (SharedTransition t : network.sharedTransitions()) {
            checkName(t.name(), ids.of(t), null, false);
            if (doc.lens().isColored() && t.getGuard() != null) checkGuard(t.getGuard().toString(), ids.of(t), t.name(), null);
            if (!sharedNames.add(t.name())) {
                problems.add(Problem.error("another shared place or transition has the same name", ids.of(t), t.name(), null));
            }
        }

        for (TimedArcPetriNet c : doc.components()) {
            Set<String> used = new HashSet<>();
            for (TimedPlace p : c.places()) {
                if (p.isShared()) continue;
                checkName(p.name(), ids.of(p), c.name(), true);
                checkUnique(p.name(), ids.of(p), c, used, sharedNames);
            }
            for (TimedTransition t : c.transitions()) {
                if (t.isShared()) continue;
                checkName(t.name(), ids.of(t), c.name(), false);
                checkUnique(t.name(), ids.of(t), c, used, sharedNames);
            }
        }
    }

    private void checkName(String name, String uid, String component, boolean place) {
        if (name == null || !NAME.matcher(name).matches()) {
            problems.add(Problem.error("invalid name; names must match [a-zA-Z_][a-zA-Z0-9_]*", uid, name, component));
        } else if (place && (name.equalsIgnoreCase("true") || name.equalsIgnoreCase("false"))) {
            problems.add(Problem.error("a place cannot be named true or false", uid, name, component));
        }
    }

    private void checkUnique(String name, String uid, TimedArcPetriNet c, Set<String> used, Set<String> sharedNames) {
        if (!used.add(name)) {
            problems.add(Problem.error("another place or transition in the component has the same name", uid, name, c.name()));
        } else if (sharedNames.contains(name)) {
            problems.add(Problem.error("a shared place or transition has the same name", uid, name, c.name()));
        }
    }

    // ---------------------------------------------------------------- component

    private void checkComponent(TimedArcPetriNet c) {
        TAPNLens lens = doc.lens();
        for (TimedPlace p : c.places()) {
            if (!p.isShared()) checkConstant(p.invariant() == null ? null : p.invariant().upperBound(), ids.of(p), p.name(), c.name());
        }
        for (TimedTransition t : c.transitions()) {
            if (lens.isTimed() && t.isUrgent() && !t.hasUntimedPreset()) {
                problems.add(Problem.error("Incoming arcs to urgent transitions must have the interval [0,inf).", ids.of(t), t.name(), c.name()));
            }
            if (lens.isColored() && t.getGuard() != null && !t.isShared()) {
                checkGuard(t.getGuard().toString(), ids.of(t), t.name(), c.name());
            }
            if (lens.isStochastic() && t.getDistribution() instanceof SMCUserDefinedDistribution custom) {
                boolean defined = doc.network().userDefinedDistributions().stream()
                    .anyMatch(d -> d.getName().equals(custom.getName()) && !d.getValues().isEmpty());
                if (!defined) {
                    problems.add(Problem.error("custom distribution `" + custom.getName() + "` is not defined or has no values",
                        ids.of(t), t.name(), c.name()));
                }
                boolean nonFinite = doc.network().userDefinedDistributions().stream()
                    .anyMatch(d -> d.getName().equals(custom.getName()) && d.getValues().stream().anyMatch(v -> !Double.isFinite(v)));
                if (nonFinite) {
                    problems.add(Problem.error("custom distribution `" + custom.getName() + "` has a value that is not a finite number"
                        + " (Infinity or NaN), which is no delay to sample", ids.of(t), t.name(), c.name()));
                }
            }
        }
        for (TimedInputArc a : c.inputArcs()) {
            checkInterval(a.interval(), ids.of(a), c.name());
            checkWeight(a.getWeight(), ids.of(a), c.name());
            checkSharedEndpoints(a.source(), a.destination(), ids.of(a), c.name());
            checkExpression(a.getArcExpression(), a.source().getColorType(), false, ids.of(a), c.name());
            checkColoredWeight(a.getWeight(), ids.of(a), c.name());
        }
        for (TimedOutputArc a : c.outputArcs()) {
            checkWeight(a.getWeight(), ids.of(a), c.name());
            checkColoredWeight(a.getWeight(), ids.of(a), c.name());
            checkSharedEndpoints(a.destination(), a.source(), ids.of(a), c.name());
            checkExpression(a.getExpression(), a.destination().getColorType(), false, ids.of(a), c.name());
        }
        for (TimedInhibitorArc a : c.inhibitorArcs()) {
            checkWeight(a.getWeight(), ids.of(a), c.name());
            checkSharedEndpoints(a.source(), a.destination(), ids.of(a), c.name());
            checkExpression(a.getArcExpression(), a.source().getColorType(), false, ids.of(a), c.name());
            String notOneColor = lens.isColored() ? inhibitorColorProblem(a.getArcExpression()) : null;
            if (notOneColor != null) {
                problems.add(Problem.error("inhibitor arc expression " + a.getArcExpression() + " " + notOneColor + "; an inhibitor arc of a colored net "
                    + "names one color, or all colors of its place's type, and its weight is how many tokens of it inhibit (verifypn refuses it otherwise)",
                    ids.of(a), null, c.name()));
            }
        }
        for (TransportArc a : c.transportArcs()) {
            checkInterval(a.interval(), ids.of(a), c.name());
            checkWeight(a.getWeight(), ids.of(a), c.name());
            checkColoredWeight(a.getWeight(), ids.of(a), c.name());
            checkSharedEndpoints(a.source(), a.transition(), ids.of(a), c.name());
            checkSharedEndpoints(a.destination(), a.transition(), ids.of(a), c.name());
            if (lens.isTimed() && a.transition().isUrgent() && hasInvariant(a.destination())) {
                problems.add(Problem.error(ModelViolation.TransportArcUrgentTransitionAndInvariant.getErrorMessage(), ids.of(a), null, c.name()));
            }
            checkExpression(a.getInputExpression(), a.source().getColorType(), true, ids.of(a), c.name());
            checkExpression(a.getOutputExpression(), a.destination().getColorType(), true, ids.of(a), c.name());
        }
    }

    private static boolean hasInvariant(TimedPlace place) {
        return place.invariant().upperBound() != Bound.Infinity
            || place.getCtiList().stream().anyMatch(cti -> cti.upperBound() != Bound.Infinity);
    }

    private void checkSharedEndpoints(TimedPlace place, TimedTransition transition, String uid, String component) {
        if (place.isShared() && transition.isShared()) {
            problems.add(Problem.error("an arc cannot connect a shared place and a shared transition", uid, null, component));
        }
    }

    private void checkInterval(TimeInterval interval, String uid, String component) {
        if (interval == null) return;
        checkConstant(interval.lowerBound(), uid, null, component);
        checkConstant(interval.upperBound(), uid, null, component);
    }

    private void checkConstant(Bound bound, String uid, String name, String component) {
        if (bound instanceof ConstantBound cb) checkConstantName(cb.name(), uid, name, component);
    }

    /** In a colored net only inhibitor arcs have a weight: the engines and the simulator count the tokens of the other arcs by their expressions. */
    private void checkColoredWeight(Weight weight, String uid, String component) {
        if (doc.lens().isColored() && weight.value() != 1) {
            problems.add(Problem.warning("weight " + weight.nameForSaving(true) + " is ignored in a colored net, which counts tokens by the "
                + "arc's expression (like 2'red); set the weight to 1 and put the number in the expression", uid, null, component));
        }
    }

    /**
     * Why a colored inhibitor arc's expression is not one color, or all colors of its place's type (n'Type.all), as verifypn
     * and TAPAAL's arc editor have it; null when it is, or when the arc has no expression (any color).
     */
    public static String inhibitorColorProblem(ArcExpression expression) {
        if (expression == null) return null;
        if (!(expression instanceof NumberOfExpression n) || n.getColor().size() != 1) return "names more than one color";
        ColorExpression color = n.getColor().firstElement();
        Set<Variable> variables = new HashSet<>();
        color.getVariables(variables);
        if (!variables.isEmpty()) return "uses a variable";
        if (color instanceof AllExpression || color instanceof UserOperatorExpression) return null;
        if (color instanceof TupleExpression t && t.getColors().stream().allMatch(part -> part instanceof UserOperatorExpression)) return null;
        return "is not a single color";
    }

    private void checkWeight(Weight weight, String uid, String component) {
        if (weight instanceof ConstantWeight cw) checkConstantName(cw.constant().name(), uid, null, component);
    }

    private void checkConstantName(String constant, String uid, String name, String component) {
        if (doc.network().getConstant(constant) == null) {
            problems.add(Problem.error("uses the constant " + constant + ", which is not defined", uid, name, component));
        }
    }

    private void checkGuard(String guard, String uid, String name, String component) {
        try {
            GuardExpressionParser.parse(guard, doc.network()).validateAndInferColorType();
        } catch (Throwable e) {
            problems.add(Problem.error("guard " + guard + " is invalid: " + firstLine(e), uid, name, component));
        }
    }

    private void checkExpression(ArcExpression expression, ColorType placeType, boolean transport, String uid, String component) {
        if (!doc.lens().isColored() || expression == null) return;
        String text = expression.toString();
        try {
            if (transport) {
                ArcExpressionParser.parseNumberOfExpression(text, placeType, doc.network());
            } else {
                ArcExpressionParser.parse(text, placeType, doc.network());
            }
        } catch (Throwable e) {
            problems.add(Problem.error("arc expression " + text + " is invalid for color type " + placeType.getName() + ": " + firstLine(e), uid, null, component));
        }
    }

    // ---------------------------------------------------------------- queries

    private void checkQuery(TAPNQuery q) {
        String uid = ids.ofQuery(q);
        String name = "\"" + q.getName() + "\"";
        String text = q.getQuery();
        TCTLAbstractProperty parsed;
        try {
            parsed = parseQuery(doc.lens(), q.getCategory(), text);
        } catch (Throwable e) {
            problems.add(Problem.error("query text does not parse: " + firstLine(e), uid, name, null));
            return;
        }
        for (String message : queryTextErrors(doc, parsed, q.getCategory())) {
            problems.add(Problem.error(message, uid, name, null));
        }
        checkEngine(q, uid, name);
    }

    /** Parses query text with the parser the query dialog uses for the lens and query category. */
    public static TCTLAbstractProperty parseQuery(TAPNLens lens, TAPNQuery.QueryCategory category, String text) throws Exception {
        if (lens.isStochastic()) return TAPAALSMCQueryParser.parse(text);
        if (lens.isTimed()) return TAPAALQueryParser.parse(text);
        if (category == TAPNQuery.QueryCategory.LTL) return TAPAALLTLQueryParser.parse(text);
        if (category == TAPNQuery.QueryCategory.HyperLTL) return TAPAALHyperLTLQueryParser.parse(text);
        return TAPAALCTLQueryParser.parse(text);
    }

    /**
     * What the query dialog refuses in a parsed query (as in its check of a manually edited query): places or
     * transitions that are not in the net, colors not declared for their places, and syntax games do not support
     * (also EF and EG, which the dialog does not offer for games).
     * Like the dialog, it completes abbreviated place and transition names in {@code parsed}.
     */
    public static List<String> queryTextErrors(NetDocument doc, TCTLAbstractProperty parsed, TAPNQuery.QueryCategory category) {
        List<String> errors = new ArrayList<>();
        TAPNLens lens = doc.lens();
        String traceError = category == TAPNQuery.QueryCategory.HyperLTL ? hyperLtlTraceError(parsed) : null;
        if (traceError != null) {
            errors.add(traceError);
        } else {
            List<String> missing = new ArrayList<>(placeContext(doc, parsed).getIncorrectPlaceNames());
            if (!lens.isTimed()) missing.addAll(transitionContext(doc, parsed).getIncorrectTransitionNames());
            if (!missing.isEmpty()) {
                String what = lens.isTimed() ? "places" : "places or transitions";
                errors.add("uses " + what + " that are not in the net (or are in inactive components): " + String.join(", ", missing));
            }
            List<String> invalidColors = invalidColors(doc, parsed);
            if (!invalidColors.isEmpty()) {
                errors.add("uses colors that are not declared for their places: " + String.join(", ", invalidColors));
            }
        }
        if (lens.isGame() && (parsed.hasNestedPathQuantifiers() || parsed instanceof TCTLNotNode)) {
            errors.add("the query does not conform with the syntax supported for games in TAPAAL");
        }
        if (lens.isGame() && (parsed instanceof TCTLEFNode || parsed instanceof TCTLEGNode)) {
            errors.add("EF and EG queries are not supported for games");
        }
        return errors;
    }

    /**
     * Why a HyperLTL query's trace quantifiers are not as TAPAAL supports them, or null when they are (as
     * QueryDialog.checkTraceNamesForManuallyParsedQuery).
     */
    private static String hyperLtlTraceError(TCTLAbstractProperty parsed) {
        HyperLTLTraceNameVisitor.Context c = new HyperLTLTraceNameVisitor().getTraceContext(parsed);
        if (c.getResult()) return null;
        String prefix = "it does not conform with the syntax supported for HyperLTL in TAPAAL: ";
        if (c.getPathNodes().isEmpty()) return prefix + "it must quantify at least one trace, like A T1 (...) or E T1 (...)";
        if (c.hasEmptyQuantifierTrace()) return prefix + "every quantifier must name a trace, like A T1 (...)";
        if (c.hasNestedQuantifiers()) return prefix + "the quantifiers (A T1, E T2) must all come at the beginning of the formula";
        if (c.hasAlternatingQuantifiers()) return prefix + "the quantifiers cannot alternate between A and E; use only A or only E";
        if (c.hasDuplicateTraces()) return prefix + "each quantifier needs its own trace name (E T1 (E T2 (...)), not E T1 (E T1 (...)))";
        if (c.hasMissingTraces()) return prefix + "every place and transition must start with a quantified trace name, like T1.Component.Place";
        return prefix + "it uses a trace that no quantifier (A or E) introduces";
    }

    private static VerifyPlaceNamesVisitor.Context placeContext(NetDocument doc, TCTLAbstractProperty query) {
        boolean timed = doc.lens().isTimed();
        ArrayList<Tuple<String, String>> names = new ArrayList<>();
        for (TimedArcPetriNet tapn : doc.network().activeTemplates()) {
            for (TimedPlace p : tapn.places()) {
                if (timed || !p.isShared()) names.add(new Tuple<>(tapn.name(), p.name()));
            }
        }
        for (TimedPlace p : doc.network().sharedPlaces()) names.add(new Tuple<>("", p.name()));
        FixAbbrivPlaceNames.fixAbbrivPlaceNames(names, query);
        return new VerifyPlaceNamesVisitor(names).verifyPlaceNames(query);
    }

    private static VerifyTransitionNamesVisitor.Context transitionContext(NetDocument doc, TCTLAbstractProperty query) {
        boolean timed = doc.lens().isTimed();
        ArrayList<Tuple<String, String>> names = new ArrayList<>();
        for (TimedArcPetriNet tapn : doc.network().activeTemplates()) {
            for (TimedTransition t : tapn.transitions()) {
                if (timed || !t.isShared()) names.add(new Tuple<>(tapn.name(), t.name()));
            }
        }
        for (SharedTransition t : doc.network().sharedTransitions()) names.add(new Tuple<>("", t.name()));
        FixAbbrivTransitionNames.fixAbbrivTransitionNames(names, query);
        return new VerifyTransitionNamesVisitor(names).verifyTransitionNames(query);
    }

    private static List<String> invalidColors(NetDocument doc, TCTLAbstractProperty query) {
        TimedArcPetriNetNetwork network = doc.network();
        List<String> invalid = new ArrayList<>();
        for (TCTLPlaceNode node : PlaceNodeCollectorVisitor.collect(query)) {
            if (node.getColor() == null) continue;
            TimedArcPetriNet template = network.getTAPNByName(node.getTemplate());
            TimedPlace place = node.getTemplate().isEmpty()
                ? network.getSharedPlaceByName(node.getPlace())
                : template == null ? null : template.getPlaceByName(node.getPlace());
            if (place == null || place.getColorType().getColors().stream().noneMatch(color -> color.toString().equals(node.getColor()))) {
                invalid.add(node.toString());
            }
        }
        return invalid;
    }

    /** The engine-support check TAPAAL runs when a net is opened (PetriNetTab.checkQueries). */
    private void checkEngine(TAPNQuery q, String uid, String name) {
        TAPNLens lens = doc.lens();
        TimedArcPetriNetNetwork net = doc.network();
        TCTLAbstractProperty property = q.getProperty();
        if (lens.isTimed() && !lens.isGame() && q.getCategory() == TAPNQuery.QueryCategory.LTL) {
            problems.add(Problem.error("LTL queries are only supported for untimed nets", uid, name, null));
        }

        // in simulation mode the network holds the current marking; the engines start from the initial one
        NetworkMarking initial = doc.inSimulation() ? doc.initialMarking() : net.marking();
        Set<EngineFeature> required = requiredFeatures(q, lens, net, initial, property);
        EngineSupportOptions current = EngineSupportOptions.fromReductionOption(q.getReductionOption());
        if (current != null && current.areOptionsSupported(required)) return;

        EngineSupportOptions[] engines = {new VerifyDTAPNEngineOptions(), new VerifyTAPNEngineOptions(), new UPPAALCombiOptions(),
            new UPPAALOptimizedStandardOptions(), new UPPAALStandardOptions(), new UPPAALBroadcastOptions(),
            new UPPAALBroadcastDegree2Options(), new VerifyPNEngineOptions()};
        List<String> supporting = new ArrayList<>();
        for (EngineSupportOptions engine : engines) {
            if (engine.areOptionsSupported(required)) supporting.add(engine.getNameString());
        }
        if (supporting.isEmpty()) {
            problems.add(Problem.error("no verification engine supports this query on this net", uid, name, null));
        } else if (lens.isTimed() && current != null) {
            Set<EngineFeature> missing = EnumSet.noneOf(EngineFeature.class);
            for (EngineFeature f : required) if (!current.supports(f)) missing.add(f);
            problems.add(Problem.warning("the selected engine " + current.getNameString() + " does not support "
                + featureNames(missing) + "; engines that do: " + String.join(", ", supporting), uid, name, null));
        }
    }

    private static Set<EngineFeature> requiredFeatures(TAPNQuery q, TAPNLens lens, TimedArcPetriNetNetwork net, NetworkMarking initial,
                                                       TCTLAbstractProperty property) {
        Set<EngineFeature> required = EnumSet.noneOf(EngineFeature.class);
        if (q.getTraceOption() == TAPNQuery.TraceOption.FASTEST) required.add(EngineFeature.FASTEST_TRACE);
        if (property instanceof TCTLDeadlockNode && (property instanceof TCTLEFNode || property instanceof TCTLAGNode) && net.getHighestNetDegree() <= 2) required.add(EngineFeature.DEADLOCK_NET_DEGREE_2_EXP);
        if (property instanceof TCTLDeadlockNode && (property instanceof TCTLEGNode || property instanceof TCTLAFNode)) required.add(EngineFeature.DEADLOCK_EG_OR_AF);
        if (property instanceof TCTLDeadlockNode && net.hasInhibitorArcs()) required.add(EngineFeature.DEADLOCK_WITH_INHIB);
        if (net.hasWeights()) required.add(EngineFeature.WEIGHTS);
        if (net.hasInhibitorArcs()) required.add(EngineFeature.INHIBITOR_ARCS);
        if (net.hasColoredInhibitorArcs()) required.add(EngineFeature.COLORED_INHIBITOR_ARCS);
        if (net.hasUrgentTransitions()) required.add(EngineFeature.URGENT_TRANSITIONS);
        if (property instanceof TCTLEGNode || property instanceof TCTLAFNode) required.add(EngineFeature.EG_OR_AF);
        if (!net.isNonStrict()) required.add(EngineFeature.STRICT_NETS);
        if (lens.isTimed()) required.add(EngineFeature.TIMED_NETS);
        if (property instanceof TCTLDeadlockNode && net.getHighestNetDegree() > 2) required.add(EngineFeature.DEADLOCK_NET_DEGREE_GREATER_THAN_2);
        if (lens.isGame()) required.add(EngineFeature.GAMES);
        if ((property instanceof TCTLEGNode || property instanceof TCTLAFNode) && net.getHighestNetDegree() > 2) required.add(EngineFeature.EG_OR_AF_WITH_NET_DEGREE_GREATER_THAN_2);
        if (q.hasUntimedOnlyProperties()) required.add(EngineFeature.NESTED_QUANTIFICATIONS);
        if (lens.isColored()) required.add(EngineFeature.COLORED);
        if (lens.isColored() && !lens.isTimed()) required.add(EngineFeature.ONLY_UNTIMED);
        if (q.getCategory() == TAPNQuery.QueryCategory.SMC) required.add(EngineFeature.SMC);
        if (PlaceNodeCollectorVisitor.collect(property).stream().anyMatch(place -> place.getColor() != null)) required.add(EngineFeature.COLORED_PLACE_QUERIES);
        if (Verifier.hasNonzeroTokenAges(net, initial)) required.add(EngineFeature.NONZERO_INITIAL_TOKEN_AGES);
        return required;
    }

    private static String featureNames(Set<EngineFeature> features) {
        List<String> names = new ArrayList<>();
        for (EngineFeature f : features) names.add(f.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
        return String.join(", ", names);
    }

    private static String firstLine(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) return e.getClass().getSimpleName();
        return message.strip().lines().findFirst().orElse(message).strip();
    }
}
