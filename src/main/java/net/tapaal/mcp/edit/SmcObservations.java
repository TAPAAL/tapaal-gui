package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.SMC.ObservationParser;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsExpression;
import dk.aau.cs.verification.observations.expressions.ObsOperator;
import dk.aau.cs.verification.observations.expressions.ObsPlace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.SetQueriesCommand.Obs;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The SMC observations of a stochastic query, for getQueryOptions and setQueryOptions: named expressions over the
 * number of tokens in places that the engine records during a run. Changed with the rules of TAPAAL's observation
 * dialogs (ObservationListDialog and ObservationDialog): a name matching the dialog's pattern and unique in the query,
 * an expression read by TAPAAL's ObservationParser, and the "monitored" check box (Observation.isEnabled).
 * The operations work on value snapshots ({@link Obs}); a changed observation keeps its object, which gets the new values
 * when the command runs.
 */
final class SmcObservations {
    /** ObservationDialog's name pattern. */
    private static final Pattern NAME = Pattern.compile("\\w+(?: \\w+)*");
    private static final Map<String, List<String>> FIELDS = new LinkedHashMap<>();

    static {
        FIELDS.put("add", List.of("name", "expression", "enabled"));
        FIELDS.put("update", List.of("name", "newName", "expression", "enabled"));
        FIELDS.put("delete", List.of("name"));
    }

    static final String SYNTAX = "Component.Place (Shared.Place for a shared place; Component.Place.color or "
        + "Component.Place.(a, b) for the tokens of one color in a colored net), numbers, +, -, * and parentheses, "
        + "e.g. 2 * TAPN1.Store + TAPN1.Waste";

    static final String SCHEMA = "\"observations\": {\"type\": \"array\", \"minItems\": 1, \"description\": \"Changes to the "
        + "query's SMC observations (stochastic nets only), run in order.\", \"items\": {\"type\": \"object\", \"properties\": {"
        + "\"op\": {\"type\": \"string\", \"enum\": [\"add\", \"update\", \"delete\"]}, "
        + "\"name\": {\"type\": \"string\", \"description\": \"The observation's name (in update and delete: the observation to change).\"}, "
        + "\"newName\": {\"type\": \"string\", \"description\": \"update: the new name.\"}, "
        + "\"expression\": {\"type\": \"string\", \"description\": \"What is observed: " + SYNTAX.replace("\"", "\\\"") + ".\"}, "
        + "\"enabled\": {\"type\": [\"boolean\", \"string\"], \"description\": \"Whether the observation is monitored when the "
        + "query is verified (the check box in TAPAAL's observation list): true/false or on/off; add: default true.\"}}, "
        + "\"required\": [\"op\", \"name\"], \"additionalProperties\": false}}";

    private SmcObservations() {}

    /** The getQueryOptions lines of {@code query}'s observations. */
    static String describe(TAPNQuery query) {
        List<Observation> observations = query.getSmcSettings() == null ? List.of() : query.getSmcSettings().getObservations();
        if (observations == null || observations.isEmpty()) {
            return "Observations: none (add them with setQueryOptions' observations)\n";
        }
        StringBuilder out = new StringBuilder("Observations (" + observations.size() + "; change them with setQueryOptions' observations):\n");
        for (Observation o : observations) out.append("  ").append(line(o)).append('\n');
        return out.toString();
    }

    /** "\"name\": expression", with " (not monitored)" when its check box is off. */
    static String line(Observation o) {
        return "\"" + o.getName() + "\": " + o.getExpression() + (o.isEnabled() ? "" : " (not monitored)");
    }

    /** "\"name\": expression" of a snapshot, as {@link #line(Observation)}. */
    private static String line(Obs o) {
        return "\"" + o.name() + "\": " + o.expression() + (o.enabled() ? "" : " (not monitored)");
    }

    /**
     * Applies {@code operations} to {@code current}, all or none, and returns the new list; each change is added to
     * {@code lines} as an answer line about {@code label} (e.g. "query q3 \"Name\""). Nothing is changed here: a changed
     * observation keeps its object with new values, applied when the command runs (see SetQueriesCommand.Obs).
     */
    static List<Obs> apply(List<?> operations, List<Obs> current, NetDocument doc, String label, List<String> lines) throws ToolException {
        List<Obs> list = new ArrayList<>(current);
        for (int i = 0; i < operations.size(); i++) {
            Map<?, ?> op = operations.get(i) instanceof Map<?, ?> map ? map : Map.of();
            String name = String.valueOf(op.get("op"));
            try {
                if (!(operations.get(i) instanceof Map<?, ?>)) throw new ToolException("each observation operation must be an object.");
                checkFields(name, op);
                switch (name) {
                    case "add" -> {
                        String obsName = name(required(op, "name"), list, null);
                        ObsExpression expression = parse(required(op, "expression"), doc);
                        boolean enabled = op.get("enabled") == null || enabled(op.get("enabled"));
                        Obs added = new Obs(new Observation(obsName, expression), obsName, enabled, expression);
                        list.add(added);
                        lines.add("Added observation " + line(added) + " to " + label + ".");
                    }
                    case "update" -> {
                        int at = find(list, required(op, "name"));
                        Obs old = list.get(at);
                        if (op.get("newName") == null && op.get("expression") == null && op.get("enabled") == null) {
                            throw new ToolException("give newName, expression or enabled to change.");
                        }
                        String newName = op.get("newName") == null ? old.name() : name(String.valueOf(op.get("newName")), list, old);
                        ObsExpression expression = op.get("expression") == null ? old.expression().deepCopy() : parse(required(op, "expression"), doc);
                        boolean enabled = op.get("enabled") == null ? old.enabled() : enabled(op.get("enabled"));
                        Obs changed = new Obs(old.observation(), newName, enabled, expression);
                        List<String> what = new ArrayList<>();
                        if (!newName.equals(old.name())) what.add("name \"" + old.name() + "\" → \"" + newName + "\"");
                        if (!expression.toXml().equals(old.expression().toXml())) what.add("expression " + old.expression() + " → " + expression);
                        if (enabled != old.enabled()) what.add("monitored " + (old.enabled() ? "on → off" : "off → on"));
                        if (what.isEmpty()) continue;
                        list.set(at, changed);
                        lines.add("Changed observation \"" + old.name() + "\" of " + label + ": " + String.join("; ", what) + ".");
                    }
                    case "delete" -> {
                        Obs removed = list.remove(find(list, required(op, "name")));
                        lines.add("Deleted observation " + line(removed) + " of " + label + ".");
                    }
                    default -> throw new ToolException("unknown op.");
                }
            } catch (ToolException e) {
                throw new ToolException("Observation operation " + (i + 1) + " (" + name + "): " + e.getMessage());
            }
        }
        return list;
    }

    /** {@code enabled} as the on/off options take it: true/false, or "true", "false", "on", "off". */
    private static boolean enabled(Object value) throws ToolException {
        if (value instanceof Boolean b) return b;
        String text = String.valueOf(value).strip().toLowerCase(java.util.Locale.ROOT);
        if (text.equals("true") || text.equals("on")) return true;
        if (text.equals("false") || text.equals("off")) return false;
        throw new ToolException("`enabled` must be true or false (or on/off); `" + value + "` is not.");
    }

    /** The name, trimmed as the dialog does, if it is valid and no other observation than {@code self} has it. */
    private static String name(String raw, List<Obs> list, Obs self) throws ToolException {
        String name = raw.strip();
        if (!NAME.matcher(name).matches()) {
            throw new ToolException("the observation name `" + name + "` is invalid: TAPAAL takes words of letters, digits "
                + "and _ separated by single spaces (" + NAME + ").");
        }
        for (Obs o : list) {
            if (o != self && o.name().equals(name)) throw new ToolException("an observation named \"" + name + "\" already exists.");
        }
        return name;
    }

    private static int find(List<Obs> list, String name) throws ToolException {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name().equals(name)) return i;
        }
        List<String> names = new ArrayList<>();
        for (Obs o : list) names.add("\"" + o.name() + "\"");
        throw new ToolException("no observation \"" + name + "\"; " + (names.isEmpty() ? "the query has no observations."
            : "the query's observations are " + String.join(", ", names) + "."));
    }

    /** Parses {@code text} with TAPAAL's observation parser and checks its places and colors exist. */
    static ObsExpression parse(String text, NetDocument doc) throws ToolException {
        ObsExpression expression;
        try {
            expression = ObservationParser.parse(text, doc.network());
        } catch (Throwable e) {
            throw new ToolException("the expression `" + text + "` does not parse: " + EditQueries.message(e)
                + ". Observation expressions use " + SYNTAX + ".");
        }
        check(expression, text, doc);
        return expression;
    }

    private static void check(ObsExpression e, String text, NetDocument doc) throws ToolException {
        if (e instanceof ObsOperator op) {
            check(op.getLeft(), text, doc);
            check(op.getRight(), text, doc);
        } else if (e instanceof ObsPlace p) {
            TimedPlace place = p.getPlace();
            if (p.getTemplate() == null || place == null) {
                throw new ToolException("the expression `" + text + "` names a place that does not exist: " + p
                    + "; write Component.Place, or Shared.Place for a shared place.");
            }
            if (p.getColor() == null) return;
            if (!doc.lens().isColored() || place.getColorType() == null) {
                throw new ToolException("the expression `" + text + "` gives a color (" + p + "), but the net is not colored.");
            }
            ColorType type = place.getColorType();
            // ObservationParser gives a color as its name (an id or a number, as an integer range names its colors) or a
            // tuple "(a, b)" of such names, as Color.toString writes a product color
            List<ColorType> parts = type instanceof ProductType product ? product.getConstituents() : List.of(type);
            String given = p.getColor();
            List<String> names = type instanceof ProductType && given.startsWith("(") && given.endsWith(")")
                ? List.of(given.substring(1, given.length() - 1).split(", ", -1)) : List.of(given);
            boolean valid = names.size() == parts.size();
            for (int i = 0; valid && i < parts.size(); i++) valid = colorNames(parts.get(i)).contains(names.get(i));
            if (!valid) {
                List<String> shown = new ArrayList<>();
                for (ColorType part : parts) {
                    List<String> all = colorNames(part);
                    shown.add(String.join(", ", all.size() > 20 ? all.subList(0, 20) : all) + (all.size() > 20 ? ", ..." : ""));
                }
                throw new ToolException("the expression `" + text + "` gives color " + given + " for place " + place.name()
                    + ", which is not a color of its type " + type.getName() + " (" + (type instanceof ProductType
                    ? "tuples (" + String.join(", ", parts.stream().map(ColorType::getName).toList()) + ") of " + String.join("; ", shown)
                    : shown.get(0)) + ").");
            }
        }
    }

    private static List<String> colorNames(ColorType type) {
        List<String> names = new ArrayList<>();
        for (Color c : type.getColors()) names.add(c.toString());
        return names;
    }

    private static void checkFields(String op, Map<?, ?> args) throws ToolException {
        List<String> fields = FIELDS.get(op);
        if (fields == null) throw new ToolException("unknown op; the ops are " + String.join(", ", FIELDS.keySet()) + ".");
        for (Object key : args.keySet()) {
            if (!"op".equals(key) && !fields.contains(key)) {
                throw new ToolException("`" + key + "` is not a field of " + op + "; its fields are " + String.join(", ", fields) + ".");
            }
        }
    }

    private static String required(Map<?, ?> op, String key) throws ToolException {
        Object value = op.get(key);
        String text = value == null ? "" : value.toString().strip();
        if (text.isEmpty()) throw new ToolException("`" + key + "` is missing.");
        return text;
    }
}
