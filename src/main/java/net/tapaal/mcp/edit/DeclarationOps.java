package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.ConstantBound;
import dk.aau.cs.model.tapn.ConstantProbability;
import dk.aau.cs.model.tapn.ConstantWeight;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.SMCDistribution;
import dk.aau.cs.model.tapn.SMCParameterConstant;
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
import net.tapaal.gui.petrinet.editor.ConstantsPane;
import net.tapaal.gui.petrinet.undo.Colored.AddColorTypeCommand;
import net.tapaal.gui.petrinet.undo.Colored.AddVariableCommand;
import net.tapaal.gui.petrinet.undo.Colored.RemoveColorTypeFromNetworkCommand;
import net.tapaal.gui.petrinet.undo.Colored.RemoveVariableFromNetworkCommand;
import net.tapaal.gui.petrinet.undo.Colored.UpdateColorTypeCommand;
import net.tapaal.gui.petrinet.undo.Colored.UpdatePTColorTypeCommand;
import net.tapaal.gui.petrinet.undo.Colored.UpdateVariableCommand;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ToolException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The editNet operations on the net's declarations: constants (every net), color types and variables (colored nets).
 * Each change is made with the undo command the constants panel uses and recorded into the edit's transaction.
 */
final class DeclarationOps {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z][_a-zA-Z0-9]*");
    private static final Pattern INTEGER = Pattern.compile("-?[0-9]+");
    /** The largest number of colors in an integer range color type, as in the color type dialog. */
    private static final int MAX_RANGE = 10000;
    private static final List<String> RESERVED_COLORS = List.of("all", "All", "dot");

    private final EditNet edit;
    private final EditTransaction tx;
    private final TimedArcPetriNetNetwork network;
    private final List<Supplier<String>> report;

    DeclarationOps(EditNet edit, EditTransaction tx, List<Supplier<String>> report) {
        this.edit = edit;
        this.tx = tx;
        this.network = tx.tab().network();
        this.report = report;
    }

    private void execute(Command command) {
        tx.execute(command);
    }

    private void line(String text) {
        report.add(() -> text);
    }

    // ---------------------------------------------------------------- names

    /** Checks a new name for a constant, color type, variable or color: TAPAAL's pattern, and not taken by another declaration. */
    private void checkFree(String name, String what, Object self) throws ToolException {
        if (!NAME.matcher(name).matches()) {
            throw new ToolException("`" + name + "` is not a valid " + what + " name; names are letters, digits and _, starting with a letter.");
        }
        if (name.equals("inf") || RESERVED_COLORS.contains(name)) throw new ToolException("`" + name + "` is a reserved word.");
        String taken = null;
        Constant constant = network.getConstant(name);
        RealConstant real = network.getRealConstant(name);
        ColorType type = network.getColorTypeByName(name);
        Variable variable = network.getVariableByName(name);
        if (constant != null && constant != self) taken = "constant";
        else if (real != null && real != self) taken = "real constant";
        else if (type != null && type != self) taken = "color type";
        else if (variable != null && variable != self) taken = "variable";
        else if (network.isNameUsedForColor(name, self instanceof ColorType ct ? ct : null)) taken = "color";
        if (taken != null) throw new ToolException("`" + name + "` is already the name of a " + taken + ".");
    }

    // ---------------------------------------------------------------- constants

    private boolean stochastic() {
        return tx.tab().lens.isStochastic();
    }

    private String constantNames() {
        List<String> names = new ArrayList<>();
        network.constants().forEach(c -> names.add(c.name()));
        network.realConstants().forEach(c -> names.add(c.name()));
        return names.isEmpty() ? "none" : String.join(", ", names);
    }

    /** The value as an integer constant's value; null when it is a real number. */
    private static Integer intValue(Object value) throws ToolException {
        if (value instanceof Long || value instanceof Integer) return ((Number) value).intValue();
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return d == Math.rint(d) && Math.abs(d) < Integer.MAX_VALUE ? (int) d : null;
        }
        String text = String.valueOf(value).strip();
        if (INTEGER.matcher(text).matches()) return Integer.parseInt(text);
        try {
            Double.parseDouble(text);
            return null;
        } catch (NumberFormatException e) {
            throw new ToolException("value `" + text + "` is not a number.");
        }
    }

    private static double realValue(Object value) throws ToolException {
        double d;
        try {
            d = value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value).strip());
        } catch (NumberFormatException e) {
            throw new ToolException("value `" + value + "` is not a number.");
        }
        if (!Double.isFinite(d)) throw new ToolException("value must be a finite number.");
        return d;
    }

    void addConstant(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        if (op.get("value") == null) throw new ToolException("`value` is missing.");
        checkFree(name, "constant", null);
        boolean real = Boolean.TRUE.equals(op.get("real"));
        Integer integer = real ? null : intValue(op.get("value"));
        if (integer == null) {
            if (!stochastic()) {
                throw new ToolException((real ? "real: true makes a real constant, but" : "value " + op.get("value") + " is not an integer;")
                    + " real constants exist only in stochastic nets, and this is a " + NetSummary.netType(tx.tab().lens) + ".");
            }
            double value = realValue(op.get("value"));
            LinkedHashSet<Double> values = new LinkedHashSet<>();
            values.add(value);
            tx.record(network.addRealConstant(name, values));
            network.getConstantStore().constantEditUndoneOrRedone();
            line("Added real constant " + network.getRealConstant(name) + ".");
            return;
        }
        if (integer < 0) throw new ToolException("an integer constant cannot be negative.");
        // as ConstantsDialogPanel: this overload keeps the constants sorted by name
        tx.record(network.addConstant(name, new LinkedHashSet<>(List.of(integer))));
        line("Added constant " + network.getConstant(name) + ".");
    }

    void updateConstant(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        String newName = EditNet.string(op, "newName");
        Object value = op.get("value");
        if (newName == null && value == null && op.get("position") == null) throw new ToolException("nothing to update; give value, newName or position.");
        Constant constant = network.getConstant(name);
        RealConstant real = network.getRealConstant(name);
        if (constant == null && real == null) throw new ToolException("there is no constant `" + name + "`. The constants are " + constantNames() + ".");
        String finalName = newName != null ? newName : name;
        if (!finalName.equals(name)) checkFree(finalName, "constant", constant != null ? constant : real);
        String moved = constant != null
            ? moveTo(op, "constant", name, () -> new ArrayList<>(network.constants()), constant, c -> false, network::swapConstants,
                () -> tx.tab().getConstantsPane().showConstants())
            : moveTo(op, "real constant", name, () -> new ArrayList<>(network.realConstants()), real, c -> false, network::swapRealConstants,
                () -> tx.tab().getConstantsPane().showConstants());
        if (moved != null) line(moved);
        if (onlyPosition(op, "value", "newName")) return;

        if (constant != null) {
            LinkedHashSet<Integer> values;
            if (value != null) {
                Integer integer = intValue(value);
                if (integer == null) throw new ToolException(name + " is an integer constant; its value must be an integer.");
                if (integer < 0) throw new ToolException("an integer constant cannot be negative.");
                network.buildConstraints();
                if (integer < constant.lowerBound() || integer > constant.upperBound()) {
                    throw new ToolException("value " + integer + " would break where " + name + " is used (" + String.join("; ", uses(name))
                        + "): the value must be between " + constant.lowerBound() + " and " + constant.upperBound()
                        + " so intervals stay non-empty and weights at least 1.");
                }
                values = new LinkedHashSet<>(List.of(integer));
            } else {
                values = new LinkedHashSet<>(constant.values());
            }
            String before = constant.toString();
            Command command = network.updateConstant(name, new Constant(finalName, values));
            if (command == null) throw new ToolException("TAPAAL refused the new value of " + name + ".");
            tx.record(command);
            line("Updated constant " + before + " -> " + network.getConstant(finalName) + ".");
            return;
        }
        LinkedHashSet<Double> values = new LinkedHashSet<>();
        if (value != null) values.add(realValue(value));
        else values.addAll(real.values());
        String before = real.toString();
        Command command = network.updateRealConstant(name, new RealConstant(finalName, values));
        if (command == null) throw new ToolException("TAPAAL refused the new value of " + name + ".");
        tx.record(command);
        network.getConstantStore().constantEditUndoneOrRedone();
        line("Updated real constant " + before + " -> " + network.getRealConstant(finalName) + ".");
    }

    void deleteConstant(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        Constant constant = network.getConstant(name);
        RealConstant real = network.getRealConstant(name);
        if (constant == null && real == null) throw new ToolException("there is no constant `" + name + "`. The constants are " + constantNames() + ".");
        network.buildConstraints();
        boolean inUse = constant != null ? network.getConstantStore().isConstantInUse(name) : network.getConstantStore().isRealConstantInUse(name);
        List<String> uses = uses(name);
        if (inUse || !uses.isEmpty()) {
            throw new ToolException("constant " + name + " is used: " + (uses.isEmpty() ? "somewhere in the net" : String.join("; ", uses))
                + ". Change those first.");
        }
        String what = constant != null ? constant.toString() : real.toString();
        Command command = constant != null ? network.removeConstant(name) : network.removeRealConstant(name);
        if (command == null) throw new ToolException("TAPAAL refused to delete " + name + ".");
        tx.record(command);
        network.getConstantStore().constantEditUndoneOrRedone();
        line("Deleted " + (constant != null ? "constant " : "real constant ") + what + ".");
    }

    /** Where the constant is used, like "invariant of place p3 P1", "arc a7 (P1 -> T1)". */
    private List<String> uses(String name) {
        List<String> uses = new ArrayList<>();
        for (TimedArcPetriNet c : network.allTemplates()) {
            for (TimedPlace p : c.places()) {
                boolean used = isConstant(p.invariant().upperBound(), name);
                for (ColoredTimeInvariant cti : p.getCtiList()) used |= isConstant(cti.upperBound(), name);
                if (used) addOnce(uses, "invariant of " + edit.describe(p));
            }
            for (TimedTransition t : c.transitions()) {
                if (t.getWeight() instanceof ConstantProbability w && w.constant().name().equals(name)) addOnce(uses, "weight of " + edit.describe(t));
                if (usesConstant(t.getDistribution(), name)) addOnce(uses, "distribution of " + edit.describe(t));
            }
            for (TimedInputArc a : c.inputArcs()) {
                boolean used = isConstant(a.interval(), name) || isConstant(a.getWeight(), name);
                for (ColoredTimeInterval cti : a.getColorTimeIntervals()) used |= isConstant(cti, name);
                if (used) uses.add(edit.describe(a));
            }
            for (TimedInhibitorArc a : c.inhibitorArcs()) {
                if (isConstant(a.interval(), name) || isConstant(a.getWeight(), name)) uses.add(edit.describe(a));
            }
            for (TransportArc a : c.transportArcs()) {
                boolean used = isConstant(a.interval(), name) || isConstant(a.getWeight(), name);
                for (ColoredTimeInterval cti : a.getColorTimeIntervals()) used |= isConstant(cti, name);
                if (used) uses.add(edit.describe(a));
            }
            for (TimedOutputArc a : c.outputArcs()) {
                if (isConstant(a.getWeight(), name)) uses.add(edit.describe(a));
            }
        }
        for (SharedTransition t : network.sharedTransitions()) {
            if (usesConstant(t.getDistribution(), name)) addOnce(uses, "distribution of " + edit.describe(t));
        }
        return uses;
    }

    private static void addOnce(List<String> list, String item) {
        if (!list.contains(item)) list.add(item);
    }

    private static boolean isConstant(Bound bound, String name) {
        return bound instanceof ConstantBound b && b.name().equals(name);
    }

    private static boolean isConstant(TimeInterval interval, String name) {
        return interval != null && (isConstant(interval.lowerBound(), name) || isConstant(interval.upperBound(), name));
    }

    private static boolean isConstant(Weight weight, String name) {
        return weight instanceof ConstantWeight w && w.constant().name().equals(name);
    }

    private static boolean usesConstant(SMCDistribution distribution, String name) {
        if (distribution == null) return false;
        for (SMCParameterConstant c : distribution.getParamRefs().values()) {
            if (c.name().equals(name)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- order

    /**
     * Moves {@code element} to `position` (1-based, among the entries of {@code all} not {@code hidden}, as getModel lists
     * them) with the swaps of the constants panel's up and down buttons, as one undoable command; returns the answer line,
     * or null when `position` is not given or the element is already there.
     */
    private <T> String moveTo(Map<?, ?> op, String kind, String name, Supplier<List<T>> current, T element, Predicate<T> hidden,
                              MoveInListCommand.Swap swap, Runnable refresh) throws ToolException {
        List<T> all = current.get();
        Object value = op.get("position");
        if (value == null) return null;
        List<Integer> shown = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            if (!hidden.test(all.get(i))) shown.add(i);
        }
        if (!(value instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 1 || n.intValue() > shown.size()) {
            throw new ToolException("`position` must be a whole number from 1 to " + shown.size() + " (the " + kind + "s in the order getModel lists them), not " + value + ".");
        }
        int from = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i) == element) from = i;
        }
        int to = shown.get(n.intValue() - 1);
        if (from == to) return null;
        List<T> now = new ArrayList<>(all);
        now.add(to, now.remove(from));
        execute(new MoveInListCommand(current, element, swap, refresh, from, to));
        List<String> order = new ArrayList<>();
        for (T each : now) {
            if (!hidden.test(each)) order.add(each instanceof ColorType ct ? ct.getName() : each instanceof Variable v ? v.getName()
                : each instanceof Constant c ? c.name() : ((RealConstant) each).name());
        }
        return "Moved " + kind + " " + name + " to position " + n.intValue() + "; the " + kind + "s are now " + String.join(", ", order) + ".";
    }

    private static boolean onlyPosition(Map<?, ?> op, String... others) {
        for (String field : others) {
            if (op.get(field) != null) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- color types

    private ConstantsPane.ColorTypesListModel colorTypesList() {
        return tx.tab().getConstantsPane().colorTypesListModel();
    }

    private String colorTypeNames() {
        List<String> names = new ArrayList<>();
        for (ColorType ct : network.colorTypes()) names.add(ct.getName());
        return String.join(", ", names);
    }

    /** The color type named {@code name}; the error lists the color types. */
    ColorType colorType(String name) throws ToolException {
        ColorType ct = network.getColorTypeByName(name);
        if (ct == null) throw new ToolException("there is no color type `" + name + "`. The color types are " + colorTypeNames() + ".");
        return ct;
    }

    /** A new color type named {@code name} from colors, range or product (exactly one of them), or null when none is given. */
    private ColorType buildColorType(Map<?, ?> op, String name, ColorType old) throws ToolException {
        int given = (op.get("colors") != null ? 1 : 0) + (op.get("range") != null ? 1 : 0) + (op.get("product") != null ? 1 : 0);
        if (given > 1) throw new ToolException("give only one of colors, range and product.");
        if (given == 0) return null;
        if (op.get("colors") instanceof List<?> list) {
            ColorType ct = new ColorType(name);
            List<String> seen = new ArrayList<>();
            for (Object item : list) {
                String color = String.valueOf(item).strip();
                if (!NAME.matcher(color).matches()) {
                    throw new ToolException("`" + color + "` is not a valid color name; names are letters, digits and _, starting with a letter.");
                }
                if (RESERVED_COLORS.contains(color)) throw new ToolException("a color cannot be named `" + color + "`; the name is reserved.");
                if (seen.contains(color)) throw new ToolException("color `" + color + "` is listed twice.");
                if (color.equals(name)) throw new ToolException("a color cannot have the name of its color type.");
                checkFree(color, "color", old);
                seen.add(color);
                ct.addColor(color);
            }
            if (seen.isEmpty()) throw new ToolException("`colors` is empty; give at least one color.");
            return ct;
        }
        if (op.get("range") instanceof List<?> range) {
            if (range.size() != 2 || !(range.get(0) instanceof Number) || !(range.get(1) instanceof Number)) {
                throw new ToolException("`range` must be [from, to] with two integers, like [1, 5].");
            }
            long from = ((Number) range.get(0)).longValue();
            long to = ((Number) range.get(1)).longValue();
            if (from < 0 || from > to) throw new ToolException("`range` [" + from + ", " + to + "] must have 0 <= from <= to.");
            if (to - from > MAX_RANGE) throw new ToolException("an integer range may have at most " + MAX_RANGE + " colors.");
            ColorType ct = new ColorType(name);
            for (long i = from; i <= to; i++) ct.addColor(String.valueOf(i));
            return ct;
        }
        if (op.get("product") instanceof List<?> parts) {
            if (parts.size() < 2) throw new ToolException("a product type needs at least two color types.");
            ProductType product = new ProductType(name);
            for (Object part : parts) {
                String partName = String.valueOf(part).strip();
                ColorType ct = colorType(partName);
                if (ct instanceof ProductType || ct.equals(ColorType.COLORTYPE_DOT) || ct == old) {
                    throw new ToolException("`" + partName + "` cannot be part of a product type; use enumerations and integer ranges.");
                }
                product.addType(ct);
            }
            return product;
        }
        throw new ToolException("colors, range and product must be lists.");
    }

    void addColorType(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        checkFree(name, "color type", null);
        ColorType ct = buildColorType(op, name, null);
        if (ct == null) throw new ToolException("give the colors: colors [\"red\", \"blue\"], range [from, to] or product [\"Type1\", \"Type2\"].");
        execute(new AddColorTypeCommand(ct, network, colorTypesList(), network.colorTypes().size()));
        line("Added color type " + ct.getName() + " = " + colorTypeText(ct) + ".");
    }

    void updateColorType(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        ColorType old = colorType(name);
        if (old.equals(ColorType.COLORTYPE_DOT)) throw new ToolException("the dot color type cannot be changed.");
        String newName = EditNet.string(op, "newName");
        String finalName = newName != null ? newName : name;
        if (!finalName.equals(name)) checkFree(finalName, "color type", old);
        // TAPAAL's panel moves any color type up or down; a product type before its parts is fine, as TAPAAL loads them after the others
        String moved = moveTo(op, "color type", name, network::colorTypes, old, ct -> ct.equals(ColorType.COLORTYPE_DOT), network::swapColorTypes,
            () -> colorTypesList().updateName());
        if (moved != null) line(moved);
        if (op.get("position") != null && onlyPosition(op, "newName", "colors", "range", "product")) return;
        ColorType updated = buildColorType(op, finalName, old);
        if (updated == null) {
            if (newName == null) throw new ToolException("nothing to update; give newName, colors, range, product or position.");
            updated = copyAs(old, finalName);
        }
        if (!updated.isProductColorType() && updated.getColorByName(finalName) != null) {
            throw new ToolException("color type " + name + " cannot be named `" + finalName + "`: it has a color of that name.");
        }
        if (updated.isProductColorType() != old.isProductColorType()) {
            throw new ToolException("color type " + name + " is " + (old.isProductColorType() ? "a product type" : "not a product type")
                + "; it cannot become " + (old.isProductColorType() ? "an enumeration or range" : "a product type") + ". Add a new color type instead.");
        }
        if (!old.isProductColorType()) {
            List<String> problems = new ArrayList<>();
            for (Color c : old.getColors()) {
                if (updated.getColorByName(c.getName()) == null) network.canColorBeRemoved(c, problems);
            }
            if (!problems.isEmpty()) {
                throw new ToolException("colors that would go away are still used: " + joinMessages(problems) + ". Change those first.");
            }
        } else {
            List<String> problems = new ArrayList<>();
            for (TimedArcPetriNet c : network.allTemplates()) {
                for (TimedPlace p : c.places()) {
                    if (p.getColorType() == old) problems.add("place " + p.name() + " has this type");
                }
            }
            if (!problems.isEmpty() && !((ProductType) old).getConstituents().equals(((ProductType) updated).getConstituents())) {
                throw new ToolException("the parts of product type " + name + " cannot change while it is used: " + String.join(", ", problems) + ".");
            }
        }
        String before = old.getName() + " = " + colorTypeText(old);
        // as ColorTypeDialogPanel via TimedArcPetriNetNetwork.renameColorType
        execute(new UpdateColorTypeCommand(network, old, updated, network.getColorTypeIndex(name), colorTypesList()));
        for (ColorType ct : network.colorTypes()) {
            if (ct instanceof ProductType product) execute(new UpdatePTColorTypeCommand(old, updated, product));
        }
        line("Updated color type " + before + " -> " + updated.getName() + " = " + colorTypeText(updated) + ".");
    }

    private static ColorType copyAs(ColorType old, String name) {
        if (old instanceof ProductType product) {
            ProductType copy = new ProductType(name);
            for (ColorType part : product.getConstituents()) copy.addType(part);
            return copy;
        }
        ColorType copy = new ColorType(name);
        for (Color c : old.getColors()) copy.addColor(c.getName());
        return copy;
    }

    void deleteColorType(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        ColorType ct = colorType(name);
        if (ct.equals(ColorType.COLORTYPE_DOT)) throw new ToolException("the dot color type cannot be deleted.");
        List<String> problems = new ArrayList<>();
        network.canColorTypeBeRemoved(ct, problems);
        if (!problems.isEmpty()) throw new ToolException("color type " + name + " is used: " + joinMessages(problems) + ". Change those first.");
        String what = ct.getName() + " = " + colorTypeText(ct);
        execute(new RemoveColorTypeFromNetworkCommand(ct, network, colorTypesList(), network.getColorTypeIndex(name)));
        line("Deleted color type " + what + ".");
    }

    static String colorTypeText(ColorType ct) {
        if (ct instanceof ProductType product) {
            List<String> parts = new ArrayList<>();
            for (ColorType part : product.getConstituents()) parts.add(part.getName());
            return "<" + String.join(", ", parts) + ">";
        }
        List<String> names = new ArrayList<>();
        for (Color c : ct.getColors()) names.add(c.getColorName());
        if (names.size() > 2 && ct.isIntegerRange()) return "{" + ct.getLowerBound() + ".." + ct.getUpperBound() + "}";
        return "{" + String.join(", ", names) + "}";
    }

    /** TAPAAL's reasons ("Color type X is used in place P \n") as one line. */
    private static String joinMessages(List<String> messages) {
        List<String> lines = new ArrayList<>();
        for (String m : messages) {
            String text = m.strip();
            if (!text.isEmpty() && !lines.contains(text)) lines.add(text);
        }
        return String.join("; ", lines);
    }

    // ---------------------------------------------------------------- variables

    private ConstantsPane.VariablesListModel variablesList() {
        return tx.tab().getConstantsPane().variablesListModel();
    }

    private Variable variable(String name) throws ToolException {
        Variable v = network.getVariableByName(name);
        if (v == null) {
            List<String> names = new ArrayList<>();
            for (Variable each : network.variables()) names.add(each.getName());
            throw new ToolException("there is no variable `" + name + "`. The variables are " + (names.isEmpty() ? "none" : String.join(", ", names)) + ".");
        }
        return v;
    }

    private ColorType variableType(String name) throws ToolException {
        ColorType ct = colorType(name);
        if (ct instanceof ProductType) throw new ToolException("a variable cannot range over the product type " + name + "; use one of its parts.");
        return ct;
    }

    void addVariable(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        checkFree(name, "variable", null);
        ColorType ct = variableType(EditNet.required(op, "type"));
        Variable v = new Variable(name, name, ct);
        execute(new AddVariableCommand(v, network, variablesList(), network.variables().size()));
        line("Added variable " + name + " in " + ct.getName() + ".");
    }

    void updateVariable(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        Variable v = variable(name);
        String newName = EditNet.string(op, "newName");
        String typeName = EditNet.string(op, "type");
        if (newName == null && typeName == null && op.get("position") == null) throw new ToolException("nothing to update; give newName, type or position.");
        String finalName = newName != null ? newName : name;
        if (!finalName.equals(name)) checkFree(finalName, "variable", v);
        String moved = moveTo(op, "variable", name, network::variables, v, x -> false, network::swapVariables, () -> variablesList().updateName());
        if (moved != null) line(moved);
        if (onlyPosition(op, "newName", "type")) return;
        ColorType ct = typeName != null ? variableType(typeName) : v.getColorType();
        if (ct != v.getColorType()) {
            List<String> problems = new ArrayList<>();
            if (!network.canVariableBeRemoved(v, problems)) {
                throw new ToolException("the type of variable " + name + " cannot change while it is used: " + joinMessages(problems) + ".");
            }
        }
        String before = v.getName() + " in " + v.getColorType().getName();
        execute(new UpdateVariableCommand(v, finalName, ct, variablesList()));
        line("Updated variable " + before + " -> " + finalName + " in " + ct.getName() + ".");
    }

    void deleteVariable(Map<?, ?> op) throws ToolException {
        String name = EditNet.required(op, "name");
        Variable v = variable(name);
        List<String> problems = new ArrayList<>();
        if (!network.canVariableBeRemoved(v, problems)) {
            throw new ToolException("variable " + name + " is used: " + joinMessages(problems) + ". Change those first.");
        }
        execute(new RemoveVariableFromNetworkCommand(v, network, variablesList(), network.getVariableIndex(name)));
        line("Deleted variable " + name + ".");
    }
}
