package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser;
import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Expressions.AddExpression;
import dk.aau.cs.model.CPN.Expressions.AndExpression;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.CPN.Expressions.ColorExpression;
import dk.aau.cs.model.CPN.Expressions.GuardExpression;
import dk.aau.cs.model.CPN.Expressions.NumberOfExpression;
import dk.aau.cs.model.CPN.Expressions.OrExpression;
import dk.aau.cs.model.CPN.GuardExpressionParser.GuardExpressionParser;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.Weight;
import dk.aau.cs.model.tapn.ConstantProbability;
import dk.aau.cs.model.tapn.DoubleProbability;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.Probability;
import dk.aau.cs.model.tapn.SMCConstantDistribution;
import dk.aau.cs.model.tapn.SMCDiscreteUniformDistribution;
import dk.aau.cs.model.tapn.SMCDistribution;
import dk.aau.cs.model.tapn.SMCErlangDistribution;
import dk.aau.cs.model.tapn.SMCExponentialDistribution;
import dk.aau.cs.model.tapn.SMCGammaDistribution;
import dk.aau.cs.model.tapn.SMCGeometricDistribution;
import dk.aau.cs.model.tapn.SMCLogNormalDistribution;
import dk.aau.cs.model.tapn.SMCNormalDistribution;
import dk.aau.cs.model.tapn.SMCParameterConstant;
import dk.aau.cs.model.tapn.SMCTriangularDistribution;
import dk.aau.cs.model.tapn.SMCUniformDistribution;
import dk.aau.cs.model.tapn.SMCUserDefinedDistribution;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.simulation.FiringMode;
import dk.aau.cs.model.tapn.simulation.OldestFiringMode;
import dk.aau.cs.model.tapn.simulation.RandomFiringMode;
import dk.aau.cs.model.tapn.simulation.YoungestFiringMode;
import net.tapaal.gui.petrinet.Context;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.undo.ChangeFiringModeCommand;
import net.tapaal.gui.petrinet.undo.ChangeProbabilityWeightCommand;
import net.tapaal.gui.petrinet.undo.ChangeTransitionDistributionCommand;
import net.tapaal.gui.petrinet.undo.Colored.ColoredPlaceMarkingEditCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetArcExpressionCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetColoredArcIntervalsCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetTransitionExpressionCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetTransportArcExpressionsCommand;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.ToggleTransitionUncontrollableCommand;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.tapn.TimedInhibitorArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedOutputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.regex.Pattern;

/**
 * The editNet fields that only some kinds of nets have: color type, colored marking, guard and arc expression (colored
 * nets), distribution, transition weight and firing mode (stochastic nets) and controllable (games). Changes go through
 * the undo commands of TAPAAL's place, transition and arc editors.
 */
final class LensFields {
    /** Initial token ages are whole numbers, as TAPAAL's place editor allows (its age field steps by 1, PlaceEditorPanel). */
    static final String WHOLE_AGES = "token ages in the initial marking are whole numbers, as in TAPAAL's place editor";

    static boolean isWhole(java.math.BigDecimal age) {
        return age.signum() == 0 || age.stripTrailingZeros().scale() <= 0;
    }

    private static final Set<String> COLORED = Set.of("type", "marking", "guard", "expression", "colorInvariants", "colorIntervals");
    private static final Set<String> STOCHASTIC = Set.of("distribution", "firingMode");
    private static final Set<String> GAME = Set.of("controllable");
    static final Set<String> COLORED_OPS = Set.of("addColorType", "updateColorType", "deleteColorType", "addVariable", "updateVariable", "deleteVariable");
    static final List<String> PLACE_FIELDS = List.of("type", "marking");
    static final List<String> TRANSITION_FIELDS = List.of("guard", "distribution", "weight", "firingMode", "controllable");

    /** Distribution types as editNet names them, with TAPAAL's name and its parameters. */
    private static final Map<String, String[]> DISTRIBUTIONS = new LinkedHashMap<>();

    static {
        DISTRIBUTIONS.put("constant", new String[]{SMCConstantDistribution.NAME, "value"});
        DISTRIBUTIONS.put("uniform", new String[]{SMCUniformDistribution.NAME, "a", "b"});
        DISTRIBUTIONS.put("exponential", new String[]{SMCExponentialDistribution.NAME, "rate"});
        DISTRIBUTIONS.put("normal", new String[]{SMCNormalDistribution.NAME, "mean", "stddev"});
        DISTRIBUTIONS.put("gamma", new String[]{SMCGammaDistribution.NAME, "shape", "scale"});
        DISTRIBUTIONS.put("erlang", new String[]{SMCErlangDistribution.NAME, "shape", "scale"});
        DISTRIBUTIONS.put("discreteUniform", new String[]{SMCDiscreteUniformDistribution.NAME, "a", "b"});
        DISTRIBUTIONS.put("geometric", new String[]{SMCGeometricDistribution.NAME, "p"});
        DISTRIBUTIONS.put("triangular", new String[]{SMCTriangularDistribution.NAME, "a", "b", "c"});
        DISTRIBUTIONS.put("lognormal", new String[]{SMCLogNormalDistribution.NAME, "logMean", "logStddev"});
    }

    private static final List<FiringMode> FIRING_MODES = List.of(new RandomFiringMode(), new OldestFiringMode(), new YoungestFiringMode());

    private final EditNet edit;
    private final EditTransaction tx;
    private final PetriNetTab tab;
    private final TAPNLens lens;
    private final TimedArcPetriNetNetwork network;

    LensFields(EditNet edit, EditTransaction tx) {
        this.edit = edit;
        this.tx = tx;
        this.tab = tx.tab();
        this.lens = tab.lens;
        this.network = tab.network();
    }

    private void execute(Command command) {
        tx.execute(command);
    }

    private String netType() {
        return NetSummary.netType(lens);
    }

    private ToolException onlyFor(String what, String kind) {
        return new ToolException(what + " is only for " + kind + "; this is a " + netType() + ".");
    }

    /** Refuses operations and fields this kind of net does not have, naming the kind of net they are for. */
    void checkLens(String opName, Map<?, ?> op) throws ToolException {
        if (COLORED_OPS.contains(opName) && !lens.isColored()) throw onlyFor(opName, "colored nets");
        if (opName.endsWith("Constant") || COLORED_OPS.contains(opName)) return;
        for (Object key : op.keySet()) {
            if (COLORED.contains(key) && !lens.isColored()) throw onlyFor("`" + key + "`", "colored nets");
            if (STOCHASTIC.contains(key) && !lens.isStochastic()) throw onlyFor("`" + key + "`", "stochastic nets");
            if (GAME.contains(key) && !lens.isGame()) throw onlyFor("`" + key + "`", "games");
        }
        if (opName.equals("addTransition") && op.get("weight") != null && !lens.isStochastic()) {
            throw onlyFor("`weight` on a transition", "stochastic nets");
        }
    }

    /** The fields of an operation (or element) that this kind of net has, for listing them in errors. */
    List<String> applicable(String opName, List<String> fields) {
        List<String> result = new ArrayList<>();
        for (String field : fields) {
            if (COLORED.contains(field) && !lens.isColored() && !COLORED_OPS.contains(opName)) continue;
            if (STOCHASTIC.contains(field) && !lens.isStochastic()) continue;
            if (GAME.contains(field) && !lens.isGame()) continue;
            if (field.equals("weight") && opName.equals("addTransition") && !lens.isStochastic()) continue;
            result.add(field);
        }
        return result;
    }

    static String firstLine(Throwable e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage().strip();
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline).strip();
    }

    private static boolean isDot(ColorType ct) {
        return ct == null || ColorType.COLORTYPE_DOT.getName().equals(ct.getName());
    }

    // ---------------------------------------------------------------- places

    /** The place's color type after this operation: the given `type`, else its current one (dot for a new place). */
    private ColorType typeAfter(Map<?, ?> op, TimedPlace place) throws ToolException {
        String name = EditNet.string(op, "type");
        if (name != null) {
            ColorType ct = network.getColorTypeByName(name);
            if (ct == null) {
                List<String> names = new ArrayList<>();
                for (ColorType each : network.colorTypes()) names.add(each.getName());
                throw new ToolException("there is no color type `" + name + "`. The color types are " + String.join(", ", names) + ".");
            }
            return ct;
        }
        return place == null ? ColorType.COLORTYPE_DOT : place.getColorType();
    }

    /** Checks `tokens` against the place's color type before the place is created or changed. */
    void checkTokens(Map<?, ?> op, TimedPlace place) throws ToolException {
        if (!lens.isColored()) return;
        ColorType ct = typeAfter(op, place);
        if (op.get("tokens") != null && !isDot(ct)) {
            throw new ToolException("the place has color type " + ct.getName() + "; give its tokens as marking, like \"2'"
                + ct.getFirstColor().getColorName() + "\", not as tokens.");
        }
        if (op.get("marking") != null && op.get("tokens") != null) throw new ToolException("give tokens or marking, not both.");
    }

    /**
     * Sets `type`, `marking` and `colorInvariants` of a place, as the place editor does: a new type resets the
     * expressions of the place's arcs to the first color and clears its marking and color invariants (unless given).
     * Given color invariants replace the list but keep its '*' entries (the default of shared places and loaded places'
     * inscription), which the place editor keeps too, unless the type changes. Returns the changes made.
     */
    List<String> placeColors(Map<?, ?> op, TimedPlace place) throws ToolException {
        List<String> changes = new ArrayList<>();
        if (op.get("type") == null && op.get("marking") == null && op.get("colorInvariants") == null) return changes;
        ColorType ct = typeAfter(op, place);
        boolean newType = !ct.equals(place.getColorType());
        List<ColoredTimeInvariant> ctiList = op.get("colorInvariants") != null ? colorInvariants(op.get("colorInvariants"), ct, place)
            : newType ? new ArrayList<>() : new ArrayList<>(place.getCtiList());
        if (op.get("colorInvariants") != null && !newType) {
            for (ColoredTimeInvariant cti : place.getCtiList()) {
                if (Color.STAR_COLOR.equals(cti.getColor())) ctiList.add(cti);
            }
        }
        String markingText = op.get("marking") == null ? null : op.get("marking").toString().strip();
        if (markingText != null && isDot(ct) && !markingText.isEmpty()) {
            throw new ToolException("the place has the dot type; give its number of tokens as tokens, or give it a color type with type.");
        }
        Marking marking = markingText == null ? null : marking(markingText, ct, place, ctiList);
        if (marking == null && !newType && op.get("colorInvariants") != null) {
            // only the color invariants change: the tokens stay, and must keep to them (as the place editor checks on OK)
            for (TimedToken t : place.tokens()) {
                TimeInvariant invariant = invariantFor(place.invariant(), ctiList, t.getColor());
                if (!invariant.isSatisfied(t.age())) {
                    throw new ToolException("a token of color " + t.getColor() + " has age " + t.age().stripTrailingZeros().toPlainString()
                        + ", which breaks the invariant " + invariant.toString(true) + " for that color; give a marking that keeps to it in the same operation.");
                }
            }
            if (!ctiText(ctiList).equals(ctiText(place.getCtiList()))) {
                changes.add("color invariants " + ctiText(place.getCtiList()) + " -> " + ctiText(ctiList));
                ArrayList<TimedToken> tokens = new ArrayList<>(place.tokens());
                execute(new ColoredPlaceMarkingEditCommand(tokens, tokens, place.getTokensAsExpression(), place.getTokensAsExpression(),
                    new Context(tab), placeObjects(place).get(0), ctiList, ct, place.numberOfTokens(), place.numberOfTokens()));
            }
            return changes;
        }

        List<TimedPlaceComponent> objects = placeObjects(place);
        if (newType) {
            String oldType = place.getColorType().getName();
            List<String> rewritten = new ArrayList<>();
            for (TimedPlaceComponent object : objects) rewritten.addAll(resetArcs(object, ct));
            changes.add("type " + oldType + " -> " + ct.getName());
            changes.addAll(rewritten);
        }
        if (marking == null && !newType) return changes;
        if (marking == null) marking = new Marking(new ArrayList<>(), null);
        String oldMarking = markingText(place);
        String oldCtis = ctiText(place.getCtiList());
        int oldCount = place.numberOfTokens();
        execute(new ColoredPlaceMarkingEditCommand(new ArrayList<>(place.tokens()), marking.tokens, place.getTokensAsExpression(), marking.expression,
            new Context(tab), objects.get(0), ctiList, ct, oldCount, marking.tokens.size()));
        String newMarking = markingText(place);
        if (!newMarking.equals(oldMarking)) changes.add("marking " + oldMarking + " -> " + newMarking);
        if (!ctiText(ctiList).equals(oldCtis)) changes.add("color invariants " + oldCtis + " -> " + ctiText(ctiList));
        return changes;
    }

    /** The drawn objects of a place: one, or one per component that uses a shared place. */
    private List<TimedPlaceComponent> placeObjects(TimedPlace place) throws ToolException {
        List<TimedPlaceComponent> objects = new ArrayList<>();
        if (place instanceof SharedPlace shared) {
            for (TimedArcPetriNet c : edit.componentsUsing(shared)) objects.add(edit.placeObject(shared, c));
        } else {
            objects.add(edit.placeObject(place, ((LocalTimedPlace) place).model()));
        }
        if (objects.isEmpty()) throw new ToolException(edit.describe(place) + " is not used in any component.");
        return objects;
    }

    /** As TimedPlace.invariantFor, with the color invariants {@code ctis}. */
    private static TimeInvariant invariantFor(TimeInvariant invariant, List<ColoredTimeInvariant> ctis, Color color) {
        TimeInvariant result = invariant;
        for (ColoredTimeInvariant cti : ctis) {
            if (cti.getColor().equals(color)) return cti;
            if (cti.getColor().equals(Color.STAR_COLOR)) result = cti;
        }
        return result;
    }

    /** "<= 4 for red, < 3 for (a, 1)", or "none"; a '*' entry "< inf" is left out, as getModel does. */
    private static String ctiText(List<ColoredTimeInvariant> ctis) {
        List<String> parts = new ArrayList<>();
        for (ColoredTimeInvariant cti : ctis) {
            if (Color.STAR_COLOR.equals(cti.getColor()) && cti.upperBound() instanceof Bound.InfBound && !cti.isUpperNonstrict()) continue;
            parts.add(cti.getInvariantString(true) + " for " + cti.getColor());
        }
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    /** "[2,5) for red, [0,3] for (a, 1)", or "none". */
    static String intervalsText(List<ColoredTimeInterval> ctis) {
        List<String> parts = new ArrayList<>();
        for (ColoredTimeInterval cti : ctis) parts.add(cti.getInterval(true) + " for " + cti.getColor());
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    /**
     * A color of {@code ct} as getModel writes it: "red", "3", or "(red, 3)" for a product type (the parentheses may be
     * left out), as the color combo boxes of TAPAAL's interval and invariant editors offer them.
     */
    private Color color(String text, ColorType ct) throws ToolException {
        String plain = text.strip();
        if (ct instanceof ProductType product) {
            String inner = plain.startsWith("(") && plain.endsWith(")") ? plain.substring(1, plain.length() - 1) : plain;
            String[] parts = inner.split(",", -1);
            Vector<ColorType> types = product.getConstituents();
            if (parts.length != types.size()) {
                throw new ToolException("color `" + text + "` does not fit color type " + ct.getName() + ", whose colors are tuples of "
                    + types.size() + ", like " + ct.getFirstColor() + ".");
            }
            Vector<Color> colors = new Vector<>();
            for (int i = 0; i < parts.length; i++) {
                Color c = types.get(i).getColorByName(parts[i].strip());
                if (c == null) {
                    throw new ToolException("color `" + text + "`: `" + parts[i].strip() + "` is not a color of " + types.get(i).getName()
                        + " (" + DeclarationOps.colorTypeText(types.get(i)) + ").");
                }
                colors.add(c);
            }
            return product.getColor(colors);
        }
        Color c = ct.getColorByName(plain);
        if (c == null) {
            throw new ToolException("`" + text + "` is not a color of color type " + ct.getName() + " (" + DeclarationOps.colorTypeText(ct) + ").");
        }
        return c;
    }

    /** The entries of a colorInvariants or colorIntervals list: {color, <field>} with distinct colors of {@code ct}. */
    private List<Map.Entry<Color, String>> colorEntries(Object value, String what, String field, ColorType ct, String owner) throws ToolException {
        if (!lens.isTimed()) throw onlyFor("`" + what + "`", "timed colored nets");
        if (isDot(ct)) {
            throw new ToolException(owner + " has the dot type, so it has no colors; use " + (field.equals("invariant") ? "invariant" : "interval") + ".");
        }
        String example = field.equals("invariant") ? "[{\"color\": \"red\", \"invariant\": \"<= 4\"}]" : "[{\"color\": \"red\", \"interval\": \"[0,5]\"}]";
        if (!(value instanceof List<?> list)) throw new ToolException("`" + what + "` must be a list like " + example + ".");
        List<Map.Entry<Color, String>> entries = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map) || map.get("color") == null || map.get(field) == null) {
                throw new ToolException("each entry of `" + what + "` needs color and " + field + ", like " + example + ".");
            }
            String colorText = String.valueOf(map.get("color"));
            Color color = color(colorText, ct);
            for (Map.Entry<Color, String> e : entries) {
                if (e.getKey().equals(color)) throw new ToolException("`" + what + "` names color " + color + " twice.");
            }
            entries.add(Map.entry(color, String.valueOf(map.get(field)).strip()));
        }
        return entries;
    }

    /** The color invariants of a place with color type {@code ct}, as the place editor's "Color specific invariants" list. */
    private List<ColoredTimeInvariant> colorInvariants(Object value, ColorType ct, TimedPlace place) throws ToolException {
        List<ColoredTimeInvariant> result = new ArrayList<>();
        for (Map.Entry<Color, String> e : colorEntries(value, "colorInvariants", "invariant", ct, edit.describe(place))) {
            TimeInvariant invariant = edit.invariant(e.getValue());
            edit.checkUrgentTransportInto(place, invariant, " for color " + e.getKey());
            result.add(new ColoredTimeInvariant(invariant.isUpperNonstrict(), invariant.upperBound(), e.getKey()));
        }
        return result;
    }

    /**
     * Sets the color intervals of an input or transport arc, as the arc editor's "Color specific time intervals" list
     * (ColoredArcGuardPanel, ColoredTimeIntervalDialogPanel); returns the change made, or null.
     */
    String colorIntervals(Map<?, ?> op, Object arc, TimedOutputArcComponent object) throws ToolException {
        if (op.get("colorIntervals") == null) return null;
        TimedPlace place = arc instanceof TransportArc t ? t.source() : ((TimedInputArc) arc).source();
        List<ColoredTimeInterval> intervals = new ArrayList<>();
        for (Map.Entry<Color, String> e : colorEntries(op.get("colorIntervals"), "colorIntervals", "interval", place.getColorType(),
            "its place " + place.name())) {
            TimeInterval interval = edit.interval(e.getValue());
            intervals.add(new ColoredTimeInterval(interval.isLowerBoundNonStrict(), interval.lowerBound(), interval.upperBound(),
                interval.isUpperBoundNonStrict(), e.getKey()));
        }
        TimedInputArcComponent in = (TimedInputArcComponent) object;
        String old = intervalsText(in.getCtiList());
        if (old.equals(intervalsText(intervals))) return null;
        execute(new SetColoredArcIntervalsCommand(in, in.getCtiList(), intervals));
        return "color intervals " + old + " -> " + intervalsText(intervals);
    }

    private static String markingText(TimedPlace place) {
        ArcExpression e = place.getTokensAsExpression();
        if (place.tokens().isEmpty() || e == null) return "empty";
        String ages = "";
        boolean aged = place.tokens().stream().anyMatch(t -> t.age().signum() != 0);
        if (aged) {
            List<String> parts = new ArrayList<>();
            for (TimedToken t : place.tokens()) parts.add(t.getColor().getColorName() + "@" + t.age().stripTrailingZeros().toPlainString());
            ages = " (ages " + String.join(", ", parts) + ")";
        }
        return e.toString().replaceAll("^\\((.*)\\)$", "$1") + ages;
    }

    /**
     * As PlaceEditorPanel.updateArcsAccordingToColorType: the place's arcs get 1 (or their weight) of the first color, and
     * lose their color intervals. Returns what it changed, one entry per arc, so the answer names every arc it rewrote.
     */
    private List<String> resetArcs(TimedPlaceComponent place, ColorType ct) {
        Map<Object, String> before = new LinkedHashMap<>();
        for (Arc arc : place.getPostset()) before.put(arc, arcState(arc));
        for (Arc arc : place.getPreset()) before.put(arc, arcState(arc));
        for (Arc arc : place.getPostset()) {
            if (arc instanceof TimedTransportArcComponent transport) {
                TransportArc t = transport.underlyingTransportArc();
                execute(new SetTransportArcExpressionsCommand(transport, t.getInputExpression(), firstColor(ct, t.getOutputExpression().weight()),
                    t.getOutputExpression(), t.getOutputExpression()));
            } else {
                if (arc instanceof TimedInhibitorArcComponent && arc.getExpression() == null) continue;
                int weight = arc instanceof TimedInhibitorArcComponent ? arc.getWeight().value() : 1;
                execute(new SetArcExpressionCommand(arc, arc.getExpression(), firstColor(ct, weight)));
            }
            if (!(arc instanceof TimedInhibitorArcComponent)) {
                TimedInputArcComponent in = (TimedInputArcComponent) arc;
                execute(new SetColoredArcIntervalsCommand(in, in.getCtiList(), new ArrayList<>()));
            }
        }
        for (Arc arc : place.getPreset()) {
            if (arc instanceof TimedTransportArcComponent transport) {
                TransportArc t = transport.underlyingTransportArc();
                execute(new SetTransportArcExpressionsCommand(transport, t.getInputExpression(), t.getInputExpression(),
                    t.getOutputExpression(), firstColor(ct, t.getInputExpression().weight())));
            } else {
                execute(new SetArcExpressionCommand(arc, arc.getExpression(), firstColor(ct, 1)));
            }
        }
        List<String> changes = new ArrayList<>();
        for (var entry : before.entrySet()) {
            Arc arc = (Arc) entry.getKey();
            String now = arcState(arc);
            if (!now.equals(entry.getValue())) {
                String was = entry.getValue();
                String change = was.startsWith("expression ") && now.startsWith("expression ") && !was.contains(", ") && !now.contains(", ")
                    ? was + " -> " + now.substring("expression ".length()) : was + " -> " + now;
                changes.add(edit.describe(underlyingArc(arc)) + " " + change + " (its place has a new color type)");
            }
        }
        return changes;
    }

    /** An arc's expression and color intervals, as resetArcs reports them. */
    private static String arcState(Arc arc) {
        Object model = underlyingArc(arc);
        String text = "expression " + expressionText(model);
        List<ColoredTimeInterval> ctis = model instanceof TransportArc t ? t.getColorTimeIntervals()
            : model instanceof TimedInputArc in && !(model instanceof TimedInhibitorArc) ? in.getColorTimeIntervals() : null;
        if (ctis != null && !ctis.isEmpty()) text += ", color intervals " + intervalsText(ctis);
        return text;
    }

    private static Object underlyingArc(Arc arc) {
        if (arc instanceof TimedTransportArcComponent t) return t.underlyingTransportArc();
        if (arc instanceof TimedInhibitorArcComponent i) return i.underlyingTimedInhibitorArc();
        if (arc instanceof TimedInputArcComponent i) return i.underlyingTimedInputArc();
        return ((TimedOutputArcComponent) arc).underlyingArc();
    }

    /**
     * The expression and weight of an inhibitor arc in a colored net, as TAPAAL's arc editor (GuardDialogue) has them: the
     * expression names one color, or all colors of the place's type (or none: any color), and the weight is how many tokens of
     * it inhibit the transition; the engines read the weight, and the expression's number is kept equal to it. An expression
     * like 3'red without a weight gives weight 3. {@code given} is the weight of the operation (null when it has none);
     * {@code fromInput} says the arc was just an input arc, whose expression it keeps. Returns the changes made.
     */
    List<String> coloredInhibitor(Map<?, ?> op, TimedInhibitorArc arc, TimedOutputArcComponent object, Weight given, boolean fromInput)
        throws ToolException {
        List<String> changes = new ArrayList<>();
        ColorType ct = arc.source().getColorType();
        String text = op.get("expression") == null ? null : op.get("expression").toString().strip();
        ArcExpression old = arc.getArcExpression();
        ArcExpression source = text != null ? parse(text, arc.source(), false) : old;
        String rule = "an inhibitor arc in a colored net names one color, like 1'" + ct.getFirstColor().getColorName() + ", or all colors of its "
            + "place's type, like 1'" + ct.getName() + ".all; its weight is how many tokens of that color inhibit the transition";
        String problem = ProblemCollector.inhibitorColorProblem(source);
        if (problem != null) {
            if (text != null) throw new ToolException("expression `" + text + "` " + problem + ": " + rule + ".");
            throw new ToolException("the arc's expression " + old + " " + problem + ", which an inhibitor arc cannot have: give it an expression; " + rule + ".");
        }
        int number = source instanceof NumberOfExpression n ? n.getNumber() : 1;
        if (text != null && number < 1) throw new ToolException("expression `" + text + "`: weight must be at least 1; " + rule + ".");
        if (given != null && text != null && number != 1 && number != given.value()) {
            throw new ToolException("expression `" + text + "` and weight " + given.nameForSaving(true) + " disagree: the weight is how many tokens "
                + "inhibit the transition, and the expression's number is the same; give it once, as weight or in the expression.");
        }
        Weight oldWeight = object.getWeight();
        // 1'blue alone changes the color and keeps the threshold, as the arc dialog's color box does; 3'red sets it to 3
        boolean numberSetsWeight = source != null && (fromInput || text != null && number != 1);
        Weight weight = given != null ? given : numberSetsWeight ? new IntWeight(number) : oldWeight;
        if (!weight.nameForSaving(true).equals(oldWeight.nameForSaving(true))) {
            tx.record(object.setGuardAndWeight(((TimedInputArcComponent) object).getGuard(), weight));
            changes.add("weight " + oldWeight.nameForSaving(true) + " -> " + weight.nameForSaving(true));
        }
        if (source != null) {
            NumberOfExpression base = (NumberOfExpression) (text != null ? source : source.deepCopy());
            ArcExpression now = new NumberOfExpression(weight.value(), new Vector<>(List.of(base.getColor().firstElement())));
            if (old == null || !old.toString().equals(now.toString())) {
                execute(new SetArcExpressionCommand(object, old, now));
                changes.add("expression " + (old == null ? "any color" : old) + " -> " + now);
            }
        }
        return changes;
    }

    private static NumberOfExpression firstColor(ColorType ct, int number) {
        Vector<ColorExpression> colors = new Vector<>();
        colors.add(ct.createColorExpressionForFirstColor());
        return new NumberOfExpression(number, colors);
    }

    private record Marking(ArrayList<TimedToken> tokens, AddExpression expression) {
    }

    /**
     * Parses a colored marking like "2'red + 1'blue" (terms may end in @age in timed nets, like "1'red@2") into
     * tokens and the expression the place editor stores (a sum of number-of terms).
     */
    private Marking marking(String text, ColorType ct, TimedPlace place, List<ColoredTimeInvariant> ctis) throws ToolException {
        ArrayList<TimedToken> tokens = new ArrayList<>();
        if (text.isEmpty() || text.equals("0") || text.equalsIgnoreCase("empty")) return new Marking(tokens, null);
        Vector<ArcExpression> terms = new Vector<>();
        List<BigDecimal> ages = new ArrayList<>();
        for (String part : splitTerms(text)) {
            BigDecimal age = BigDecimal.ZERO;
            String term = part.strip();
            int at = term.lastIndexOf('@');
            if (at >= 0) {
                if (!lens.isTimed()) throw new ToolException("marking `" + text + "`: token ages (@) are only for timed nets.");
                try {
                    age = new BigDecimal(term.substring(at + 1).strip());
                } catch (NumberFormatException e) {
                    throw new ToolException("marking `" + text + "`: `" + term.substring(at + 1).strip() + "` is not an age; write ages like 1'red@2.");
                }
                if (age.signum() < 0) throw new ToolException("marking `" + text + "`: token ages cannot be negative.");
                if (!isWhole(age)) throw new ToolException("marking `" + text + "`: " + WHOLE_AGES + "; " + age.toPlainString() + " is not one.");
                term = term.substring(0, at).strip();
            }
            ArcExpression parsed;
            try {
                parsed = ArcExpressionParser.parse(term, ct, network);
            } catch (Throwable e) {
                throw new ToolException("marking `" + text + "` does not parse for color type " + ct.getName() + ": " + firstLine(e)
                    + ". Write it like \"2'" + ct.getFirstColor().getColorName() + "\" or \"1'" + ct.getName() + ".all\".");
            }
            Set<Variable> variables = new HashSet<>();
            parsed.getVariables(variables);
            if (!variables.isEmpty()) throw new ToolException("marking `" + text + "` uses variables; a marking has only colors.");
            List<ArcExpression> parts = parsed instanceof AddExpression add ? add.getAddExpression() : List.of(parsed);
            for (ArcExpression e : parts) {
                if (!(e instanceof NumberOfExpression n)) {
                    throw new ToolException("marking `" + text + "`: `" + e + "` is not a term like 2'" + ct.getFirstColor().getColorName() + ".");
                }
                addAggregated(terms, ages, n, age);
                for (Map.Entry<Color, Integer> entry : n.eval(network.getContext()).entrySet()) {
                    TimeInvariant invariant = invariantFor(place.invariant(), ctis, entry.getKey());
                    if (!invariant.isSatisfied(age)) {
                        throw new ToolException("marking `" + text + "`: age " + age.toPlainString() + " of color " + entry.getKey()
                            + " breaks the place's invariant " + invariant + (invariant == place.invariant() ? "" : " for that color") + ".");
                    }
                    if ((long) tokens.size() + entry.getValue() > EditNet.MAX_TOKENS) {
                        throw new ToolException("marking `" + text + "` has more than " + EditNet.MAX_TOKENS + " tokens.");
                    }
                    for (int i = 0; i < entry.getValue(); i++) tokens.add(new TimedToken(place, age, entry.getKey()));
                }
            }
        }
        return new Marking(tokens, terms.isEmpty() ? null : new AddExpression(terms));
    }

    /** As PlaceEditorPanel.addAggregatedExpression: equal colors with equal ages are counted in one term. */
    private static void addAggregated(Vector<ArcExpression> terms, List<BigDecimal> ages, NumberOfExpression term, BigDecimal age) {
        for (int i = 0; i < terms.size(); i++) {
            NumberOfExpression existing = (NumberOfExpression) terms.get(i);
            if (existing.getColor().size() == term.getColor().size() && existing.equalsColor(term) && ages.get(i).compareTo(age) == 0) {
                existing.setNumber(existing.getNumber() + term.getNumber());
                return;
            }
        }
        terms.add(term.deepCopy());
        ages.add(age);
    }

    /** Splits at the + signs outside parentheses. */
    private static List<String> splitTerms(String text) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == '+' && depth == 0) {
                parts.add(text.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(text.substring(start));
        return parts;
    }

    // ---------------------------------------------------------------- transitions

    /** Whether a new transition is uncontrollable (controllable: false in a game). */
    static boolean uncontrollable(Map<?, ?> op) {
        return Boolean.FALSE.equals(op.get("controllable"));
    }

    /** Sets guard, distribution, weight, firingMode and controllable of a transition; returns the changes made. */
    List<String> transitionFields(Map<?, ?> op, Object element, boolean isNew) throws ToolException {
        List<String> changes = new ArrayList<>();
        boolean any = false;
        for (String field : TRANSITION_FIELDS) any |= op.get(field) != null && !(isNew && field.equals("controllable"));
        if (!any) return changes;
        if (op.get("weight") != null && !lens.isStochastic()) throw onlyFor("`weight` on a transition", "stochastic nets");
        List<TimedTransition> transitions = element instanceof SharedTransition s ? edit.transitionsSharing(s) : List.of((TimedTransition) element);
        if (transitions.isEmpty()) throw new ToolException(edit.describe(element) + " is not used in any component.");
        TimedTransition first = transitions.get(0);
        TimedTransitionComponent object = edit.transitionObject(first);

        if (op.get("guard") != null) {
            String text = op.get("guard").toString().strip();
            GuardExpression guard = null;
            if (!text.isEmpty()) {
                try {
                    guard = GuardExpressionParser.parse(text, network);
                } catch (Throwable e) {
                    throw new ToolException("guard `" + text + "` is not valid: " + firstLine(e) + ". Write it like \"x = red and y != blue\".");
                }
                // as ColoredTransitionGuardPanel
                if (guard instanceof OrExpression or) or.setSimpleProperty(true);
                else if (guard instanceof AndExpression and) and.setSimpleProperty(true);
            }
            GuardExpression old = first.getGuard();
            String oldText = old == null ? "none" : old.toString();
            String newText = guard == null ? "none" : guard.toString();
            if (!oldText.equals(newText)) {
                execute(new SetTransitionExpressionCommand(object, old, guard));
                changes.add(isNew ? "guard " + newText : "guard " + oldText + " -> " + newText);
            }
        }
        if (op.get("distribution") != null) {
            if (first.isUrgent()) throw new ToolException(edit.describe(element) + " is urgent, so it fires at once; it has no distribution.");
            SMCDistribution distribution = distribution(op.get("distribution"), changes);
            SMCDistribution old = first.getDistribution();
            if (!distribution.equals(old)) {
                execute(new ChangeTransitionDistributionCommand(object, first, distribution));
                changes.add(isNew ? "distribution " + distribution.summary() : "distribution " + old.summary() + " -> " + distribution.summary());
            }
        }
        if (op.get("weight") != null) {
            Probability weight = probability(op.get("weight"));
            Probability old = first.getWeight();
            if (!weight.nameForSaving(true).equals(old.nameForSaving(true))) {
                execute(new ChangeProbabilityWeightCommand(object, first, weight));
                changes.add(isNew ? "weight " + weight.nameForSaving(true) : "weight " + old.nameForSaving(true) + " -> " + weight.nameForSaving(true));
            }
        }
        if (op.get("firingMode") != null) {
            FiringMode mode = firingMode(op.get("firingMode").toString().strip());
            String old = first.getFiringMode().toString();
            for (TimedTransition t : transitions) {
                if (!t.getFiringMode().toString().equals(mode.toString())) execute(new ChangeFiringModeCommand(t, mode));
            }
            if (!old.equals(mode.toString())) changes.add(isNew ? "firing mode " + mode : "firing mode " + old + " -> " + mode);
        }
        if (!isNew && op.get("controllable") instanceof Boolean controllable && first.isUncontrollable() == controllable) {
            execute(new ToggleTransitionUncontrollableCommand(first, tab));
            changes.add(controllable ? "now controllable" : "now uncontrollable (environment)");
        }
        return changes;
    }

    private FiringMode firingMode(String text) throws ToolException {
        for (FiringMode mode : FIRING_MODES) {
            if (mode.toString().equalsIgnoreCase(text)) return mode;
        }
        throw new ToolException("firingMode `" + text + "` is not one of Random, Oldest, Youngest.");
    }

    private String constantNames() {
        List<String> names = new ArrayList<>();
        network.constants().forEach(c -> names.add(c.name()));
        network.realConstants().forEach(c -> names.add(c.name()));
        return names.isEmpty() ? "none" : String.join(", ", names);
    }

    /** A transition weight: a number >= 0 (0: fires only when no positive weight is due), "inf", or an integer constant's name (as the transition editor). */
    private Probability probability(Object value) throws ToolException {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (!(d >= 0) || Double.isNaN(d)) throw new ToolException("a transition weight must be 0 or more.");
            return new DoubleProbability(d);
        }
        String text = value.toString().strip();
        if (text.equalsIgnoreCase("inf")) return new DoubleProbability(Double.POSITIVE_INFINITY);
        try {
            return probability(Double.parseDouble(text));
        } catch (NumberFormatException e) {
            if (network.getConstant(text) != null) return new ConstantProbability(network.getConstant(text));
            throw new ToolException("weight `" + text + "` is not a number > 0, inf or an integer constant. The constants are " + constantNames() + ".");
        }
    }

    private static String distributionTypes() {
        List<String> types = new ArrayList<>();
        DISTRIBUTIONS.forEach((name, spec) -> types.add(name + " (" + String.join(", ", List.of(spec).subList(1, spec.length)) + ")"));
        types.add("custom (name, values?, randomStart?)");
        return String.join(", ", types);
    }

    /**
     * A distribution from {type, parameters: {name: number or constant}}, checked as the distribution must be. A custom
     * distribution's values define or replace the net's custom distribution of that name; that change is executed here
     * and added to {@code changes}.
     */
    private SMCDistribution distribution(Object value, List<String> changes) throws ToolException {
        if (!(value instanceof Map<?, ?> map)) {
            throw new ToolException("distribution must be an object like {\"type\": \"exponential\", \"parameters\": {\"rate\": 0.5}}.");
        }
        for (Object key : map.keySet()) {
            if (!key.equals("type") && !key.equals("parameters")) {
                throw new ToolException("distribution has no field `" + key + "`; its fields are type and parameters.");
            }
        }
        String type = String.valueOf(map.get("type")).strip();
        if (normalized(type).equals(SMCUserDefinedDistribution.NAME)) {
            return customDistribution(map.get("parameters") instanceof Map<?, ?> m ? m : Map.of(), changes);
        }
        String[] spec = null;
        for (Map.Entry<String, String[]> entry : DISTRIBUTIONS.entrySet()) {
            if (normalized(entry.getKey()).equals(normalized(type)) || normalized(entry.getValue()[0]).equals(normalized(type))) spec = entry.getValue();
        }
        if (spec == null) throw new ToolException("distribution type `" + type + "` is not one of " + distributionTypes() + ".");
        List<String> names = List.of(spec).subList(1, spec.length);
        Map<?, ?> given = map.get("parameters") instanceof Map<?, ?> m ? m : Map.of();
        for (Object key : given.keySet()) {
            if (!names.contains(key)) {
                throw new ToolException("a " + spec[0] + " distribution has no parameter `" + key + "`; its parameters are " + String.join(", ", names) + ".");
            }
        }
        double[] values = new double[names.size()];
        Map<String, SMCParameterConstant> refs = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            Object v = given.get(name);
            if (v == null) throw new ToolException("a " + spec[0] + " distribution needs the parameters " + String.join(", ", names) + "; `" + name + "` is missing.");
            if (v instanceof Number n) {
                values[i] = n.doubleValue();
            } else {
                String text = v.toString().strip();
                SMCParameterConstant constant = network.getRealConstant(text) != null ? network.getRealConstant(text) : network.getConstant(text);
                if (constant == null) {
                    try {
                        values[i] = Double.parseDouble(text);
                    } catch (NumberFormatException e) {
                        throw new ToolException("parameter " + name + " `" + text + "` is not a number or constant. The constants are " + constantNames() + ".");
                    }
                } else {
                    values[i] = constant.paramValue();
                    refs.put(name, constant);
                }
            }
            if (!Double.isFinite(values[i])) throw new ToolException("parameter " + name + " must be a finite number.");
        }
        checkParameters(spec[0], names, values);
        SMCDistribution result = switch (spec[0]) {
            case SMCConstantDistribution.NAME -> new SMCConstantDistribution(values[0]);
            case SMCUniformDistribution.NAME -> new SMCUniformDistribution(values[0], values[1]);
            case SMCExponentialDistribution.NAME -> new SMCExponentialDistribution(values[0]);
            case SMCNormalDistribution.NAME -> new SMCNormalDistribution(values[0], values[1]);
            case SMCGammaDistribution.NAME -> new SMCGammaDistribution(values[0], values[1]);
            case SMCErlangDistribution.NAME -> new SMCErlangDistribution(values[0], values[1]);
            case SMCDiscreteUniformDistribution.NAME -> new SMCDiscreteUniformDistribution(values[0], values[1]);
            case SMCGeometricDistribution.NAME -> new SMCGeometricDistribution(values[0]);
            case SMCTriangularDistribution.NAME -> new SMCTriangularDistribution(values[0], values[1], values[2]);
            default -> new SMCLogNormalDistribution(values[0], values[1]);
        };
        refs.forEach(result::setParamRef);
        return result;
    }

    private static String normalized(String name) {
        return name.replace(" ", "").replace("_", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static void checkParameters(String type, List<String> names, double[] v) throws ToolException {
        String problem = switch (type) {
            case SMCConstantDistribution.NAME -> v[0] < 0 ? "value must be at least 0" : null;
            case SMCUniformDistribution.NAME -> v[0] < 0 || v[0] > v[1] ? "it needs 0 <= a <= b" : null;
            case SMCExponentialDistribution.NAME -> v[0] <= 0 ? "rate must be greater than 0" : null;
            case SMCNormalDistribution.NAME, SMCLogNormalDistribution.NAME -> v[1] <= 0 ? names.get(1) + " must be greater than 0" : null;
            case SMCGammaDistribution.NAME -> v[0] <= 0 || v[1] <= 0 ? "shape and scale must be greater than 0" : null;
            case SMCErlangDistribution.NAME -> v[0] < 1 || v[0] != Math.rint(v[0]) || v[1] <= 0 ? "shape must be a positive integer and scale greater than 0" : null;
            case SMCDiscreteUniformDistribution.NAME -> v[0] != Math.rint(v[0]) || v[1] != Math.rint(v[1]) || v[0] < 0 || v[0] > v[1]
                ? "a and b must be integers with 0 <= a <= b" : null;
            case SMCGeometricDistribution.NAME -> v[0] <= 0 || v[0] > 1 ? "p must be in (0, 1]" : null;
            case SMCTriangularDistribution.NAME -> v[0] > v[2] || v[2] > v[1] ? "it needs a <= c <= b (c is the peak)" : null;
            default -> null;
        };
        if (problem != null) throw new ToolException("the " + type + " distribution is invalid: " + problem + ".");
    }

    /**
     * A custom distribution {name, values?, randomStart?}: the transition samples its delays from the net's list of
     * values with that name (TAPAAL's "Manage distributions" dialog: a non-empty name, one real number per value).
     * Values (and randomStart) define the list, or replace it for every transition using it; without values the name
     * must exist. Unlike the dialog, an empty list and negative values are refused: they give no delay to sample.
     */
    private SMCDistribution customDistribution(Map<?, ?> given, List<String> changes) throws ToolException {
        List<String> names = List.of("name", "values", "randomStart");
        for (Object key : given.keySet()) {
            if (!names.contains(key)) {
                throw new ToolException("a custom distribution has no parameter `" + key + "`; its parameters are name, values and randomStart.");
            }
        }
        String name = given.get("name") == null ? "" : given.get("name").toString().strip();
        if (name.isEmpty()) {
            throw new ToolException("a custom distribution needs `name`, like {\"type\": \"custom\", \"parameters\": {\"name\": \"Service\", \"values\": [1.5, 2, 4]}}.");
        }
        if (Pattern.compile("[<>&\"'\r\n]").matcher(name).find()) {
            throw new ToolException("custom distribution name `" + name + "` must not contain < > & \" ' or a line break.");
        }
        Object rawStart = given.get("randomStart");
        if (rawStart != null && !(rawStart instanceof Boolean)) throw new ToolException("randomStart must be true or false.");
        SMCUserDefinedDistribution old = null;
        for (SMCUserDefinedDistribution d : network.userDefinedDistributions()) {
            if (d.getName().equals(name)) old = d;
        }
        Object rawValues = given.get("values");
        if (rawValues == null && old == null) {
            List<String> defined = new ArrayList<>();
            for (SMCUserDefinedDistribution d : network.userDefinedDistributions()) defined.add(d.getName());
            throw new ToolException("there is no custom distribution `" + name + "`; give its values to define it"
                + (defined.isEmpty() ? "" : ", or use one of " + String.join(", ", defined)) + ".");
        }
        List<Double> values = old == null ? new ArrayList<>() : new ArrayList<>(old.getValues());
        if (rawValues != null) {
            if (!(rawValues instanceof List<?> list) || list.isEmpty()) {
                throw new ToolException("values must be a non-empty list of numbers, the delays to sample, like [1.5, 2, 4].");
            }
            values = new ArrayList<>();
            for (Object v : list) {
                if (!(v instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < 0) {
                    throw new ToolException("custom distribution value `" + v + "` is not a number >= 0; values are the delays to sample.");
                }
                values.add(n.doubleValue());
            }
        }
        SMCUserDefinedDistribution defined = new SMCUserDefinedDistribution(name, values);
        defined.setRandomStart(rawStart != null ? (Boolean) rawStart : old != null && old.isRandomStart());
        if (!defined.equals(old)) {
            execute(new SetCustomDistributionCommand(network, name, old, defined));
            changes.add("custom distribution " + NetSummary.customDistributionText(defined)
                + (old == null ? "" : " (was " + NetSummary.customDistributionText(old).substring(name.length() + 3) + ")"));
        }
        return new SMCUserDefinedDistribution(name); // as the transition editor: the transition names the net's list
    }

    /** Defines or replaces one of the net's custom distributions (the dialog changes them without an undo step). */
    private record SetCustomDistributionCommand(TimedArcPetriNetNetwork network, String name, SMCUserDefinedDistribution old,
                                                SMCUserDefinedDistribution now) implements Command {
        @Override
        public void redo() {
            network.add(now);
        }

        @Override
        public void undo() {
            if (old == null) network.removeUserDefinedDistribution(name);
            else network.add(old);
        }
    }

    // ---------------------------------------------------------------- arcs

    /** Sets the color expression of an arc ("in -> out" for a transport arc); returns the change made, or null. */
    String arcExpression(Map<?, ?> op, Object arc, TimedOutputArcComponent object) throws ToolException {
        if (op.get("expression") == null) return null;
        String text = op.get("expression").toString().strip();
        if (arc instanceof TransportArc t) {
            String[] parts = text.split("->");
            if (parts.length != 2) {
                throw new ToolException("a transport arc's expression is \"input -> output\", like \"1'x -> 1'x\" (the same number of tokens on both sides).");
            }
            ArcExpression in = parse(parts[0].strip(), t.source(), true);
            ArcExpression out = parse(parts[1].strip(), t.destination(), true);
            if (!(in instanceof NumberOfExpression a) || !(out instanceof NumberOfExpression b) || !a.getNumber().equals(b.getNumber())) {
                throw new ToolException("expression `" + text + "`: a transport arc moves tokens, so both sides need the same number of tokens.");
            }
            String old = t.getInputExpression() + " -> " + t.getOutputExpression();
            if (old.equals(in + " -> " + out)) return null;
            execute(new SetTransportArcExpressionsCommand((TimedTransportArcComponent) object, t.getInputExpression(), in, t.getOutputExpression(), out));
            return "expression " + old + " -> " + in + " -> " + out;
        }
        ArcExpression old;
        ArcExpression parsed;
        if (arc instanceof TimedInputArc in) {
            old = in.getArcExpression();
            parsed = parse(text, in.source(), false);
        } else {
            TimedOutputArc out = (TimedOutputArc) arc;
            old = out.getExpression();
            parsed = parse(text, out.destination(), false);
        }
        if (old != null && old.toString().equals(parsed.toString())) return null;
        execute(new SetArcExpressionCommand(object, old, parsed));
        return "expression " + (old == null ? "none" : old) + " -> " + parsed;
    }

    /** The arc's color expression as the editor shows it ("in -> out" for a transport arc). */
    static String expressionText(Object arc) {
        if (arc instanceof TransportArc t) return t.getInputExpression() + " -> " + t.getOutputExpression();
        if (arc instanceof TimedInputArc in) return String.valueOf(in.getArcExpression());
        return String.valueOf(((TimedOutputArc) arc).getExpression());
    }

    private ArcExpression parse(String text, TimedPlace place, boolean numberOf) throws ToolException {
        ColorType ct = place.getColorType();
        try {
            return numberOf ? ArcExpressionParser.parseNumberOfExpression(text, ct, network) : ArcExpressionParser.parse(text, ct, network);
        } catch (Throwable e) {
            throw new ToolException("arc expression `" + text + "` is not valid for place " + place.name() + " (color type " + ct.getName() + "): "
                + firstLine(e) + ".");
        }
    }
}
