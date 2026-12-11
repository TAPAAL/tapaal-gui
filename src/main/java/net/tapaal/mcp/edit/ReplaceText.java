package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser;
import dk.aau.cs.model.CPN.Expressions.AndExpression;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.CPN.Expressions.GuardExpression;
import dk.aau.cs.model.CPN.Expressions.NumberOfExpression;
import dk.aau.cs.model.CPN.Expressions.OrExpression;
import dk.aau.cs.model.CPN.GuardExpressionParser.GuardExpressionParser;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Colored.SetArcExpressionCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetTransitionExpressionCommand;
import net.tapaal.gui.petrinet.undo.Colored.SetTransportArcExpressionsCommand;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.graphicElements.tapn.TimedInhibitorArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedOutputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransportArcComponent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The replaceText tool: find-and-replace in one text of the selected net (a query, a transition's guard, an arc's
 * expression or a constant's value), as one {@link EditTransaction}. The new text is parsed and checked as when it is
 * typed into TAPAAL's editor for it; on any error nothing changes.
 */
public final class ReplaceText {
    private static final Pattern UID = Pattern.compile("[ptsacq][0-9]+");

    static final String DESCRIPTION = "Find-and-replace in ONE text of the selected net: replaces the single occurrence of "
        + "`old` by `new` in the text of `target`, which is a query (id like q3, or name: its query text), a transition "
        + "(id or name, colored nets: its guard), an arc (id like a7, colored nets: its expression; a transport arc's text "
        + "is \"input expression -> output expression\") or a constant (name: its value, like 5, or 1, 2, 3 for several "
        + "values). `old` must occur exactly once: include enough surrounding text to make it unique. The changed text is "
        + "parsed and checked like in TAPAAL's editor for it; if it is invalid nothing changes. One undo step for the user. "
        + "Answer: \"Net: name\", the change with the whole old and new text, then the net's problems. Use it for small "
        + "edits of a long text instead of resending the whole text with editQueries or editNet.";

    static final String SCHEMA = "{\"type\": \"object\", \"properties\": {"
        + "\"target\": {\"type\": \"string\", \"description\": \"A query (id or name), transition (id, name or Component.Name), arc (id) or constant (name).\"}, "
        + "\"old\": {\"type\": \"string\", \"minLength\": 1, \"description\": \"The exact text to replace; must occur exactly once.\"}, "
        + "\"new\": {\"type\": \"string\", \"description\": \"The replacement text.\"}}, "
        + "\"required\": [\"target\", \"old\", \"new\"], \"additionalProperties\": false}";

    public static Tool tool(Workspace workspace) {
        return new Tool("replaceText", EditNet.GROUP, DESCRIPTION, SCHEMA, ThreadMark.EDT, args -> {
            PetriNetTab tab = workspace.selectedTab();
            String target = args.get("target") == null ? "" : args.get("target").toString().strip();
            String old = args.get("old") == null ? "" : args.get("old").toString();
            String replacement = args.get("new") == null ? "" : args.get("new").toString();
            return EditTransaction.run(tab, tx -> new ReplaceText(tx).replace(target, old, replacement));
        });
    }

    private final EditTransaction tx;
    private final PetriNetTab tab;
    private final NetDocument doc;
    private final TimedArcPetriNetNetwork network;

    private ReplaceText(EditTransaction tx) {
        this.tx = tx;
        this.tab = tx.tab();
        this.doc = tx.document();
        this.network = doc.network();
    }

    private void replace(String target, String old, String replacement) throws ToolException {
        if (target.isEmpty()) throw new ToolException("`target` is missing.");
        if (old.isEmpty()) throw new ToolException("`old` is empty; give the text to replace.");
        Object element = resolve(target);
        if (element instanceof TAPNQuery q) {
            replaceInQuery(q, old, replacement);
        } else if (element instanceof Constant c) {
            replaceInConstant(c, old, replacement);
        } else if (element instanceof RealConstant c) {
            replaceInRealConstant(c, old, replacement);
        } else if (element instanceof TimedTransition || element instanceof SharedTransition) {
            replaceInGuard(element, old, replacement);
        } else {
            replaceInArc(element, old, replacement);
        }
    }

    // ---------------------------------------------------------------- targets

    /** A query, constant, transition, shared transition or arc. Uids decide; a name must match one kind of target only. */
    private Object resolve(String target) throws ToolException {
        ElementResolver resolver = new ElementResolver(doc, tx.ids());
        if (UID.matcher(target).matches()) {
            char kind = target.charAt(0);
            switch (kind) {
                case 'q' -> { return resolver.resolve(target, ElementResolver.Kind.QUERY).element(); }
                case 't', 's' -> { return resolver.resolve(target, ElementResolver.Kind.TRANSITION).element(); }
                case 'a' -> { return resolver.resolve(target, ElementResolver.Kind.ARC).element(); }
                default -> throw new ToolException("`" + target + "` is a " + (kind == 'p' ? "place" : "component")
                    + "; replaceText works on queries, transition guards, arc expressions and constants.");
            }
        }
        List<Object> found = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        for (TAPNQuery q : doc.queries()) {
            if (q.getName().equals(target)) {
                found.add(q);
                kinds.add("query " + tx.ids().ofQuery(q));
            }
        }
        Constant constant = network.getConstant(target);
        if (constant != null) {
            found.add(constant);
            kinds.add("constant " + target);
        }
        RealConstant real = network.getRealConstant(target);
        if (real != null) {
            found.add(real);
            kinds.add("real constant " + target);
        }
        try {
            ElementResolver.Resolved t = resolver.resolve(target, ElementResolver.Kind.TRANSITION);
            found.add(t.element());
            kinds.add("transition " + t.uid());
        } catch (ToolException notATransition) {
            if (found.isEmpty()) {
                throw new ToolException("there is no query, transition or constant named `" + target + "` (arcs are named by id, like a7).");
            }
        }
        if (found.size() > 1) {
            throw new ToolException("`" + target + "` is ambiguous: it names " + String.join(" and ", kinds) + "; use the id.");
        }
        return found.get(0);
    }

    // ---------------------------------------------------------------- queries

    private void replaceInQuery(TAPNQuery q, String old, String replacement) throws ToolException {
        String uid = tx.ids().ofQuery(q);
        String text = q.getQuery();
        String what = "query " + uid + "'s text";
        String newText = substitute(text, old, replacement, what);
        TCTLAbstractProperty property;
        try {
            property = ProblemCollector.parseQuery(doc.lens(), q.getCategory(), newText);
        } catch (Throwable e) {
            throw new ToolException("the new text of query " + uid + ", `" + newText + "`, does not parse: " + EditQueries.message(e) + EditQueries.hyperHint(q.getCategory()) + EditQueries.smcHint(doc.lens()));
        }
        List<String> errors = ProblemCollector.queryTextErrors(doc, property, q.getCategory());
        if (!errors.isEmpty()) {
            throw new ToolException("the new text of query " + uid + ", `" + newText + "`, is refused: " + String.join("; ", errors) + ".");
        }
        SetQueriesCommand.Options oldOptions = SetQueriesCommand.Options.of(q);
        SetQueriesCommand.Options options = NewQuery.rederive(oldOptions, q.getProperty(), property, q, network, doc.lens());
        boolean active = NewQuery.derivedActive(property, network);
        List<String> traces = q.getCategory() == TAPNQuery.QueryCategory.HyperLTL ? NewQuery.traces(q.getTraceList(), property) : q.getTraceList();
        List<SetQueriesCommand.State> before = new ArrayList<>();
        List<SetQueriesCommand.State> after = new ArrayList<>();
        for (TAPNQuery each : doc.queries()) {
            before.add(SetQueriesCommand.State.of(each));
            after.add(each == q ? new SetQueriesCommand.State(q, q.getName(), property, active, options, traces == null ? null : List.copyOf(traces))
                : SetQueriesCommand.State.of(each));
        }
        execute(new SetQueriesCommand(tab, before, after));
        List<String> adjusted = EditQueries.optionChanges(oldOptions, options);
        tx.changed("Changed query " + uid + " \"" + q.getName() + "\": " + text + " → " + q.getQuery() + "."
            + (adjusted.isEmpty() ? "" : " Options adjusted as the query dialog does: " + String.join("; ", adjusted) + "."));
    }

    // ---------------------------------------------------------------- guards

    private void replaceInGuard(Object element, String old, String replacement) throws ToolException {
        TimedTransitionComponent component = transitionObject(element);
        String label = (element instanceof SharedTransition s ? "shared transition " + tx.ids().of(s) + " " + s.name()
            : "transition " + tx.ids().of(element) + " " + ((TimedTransition) element).name());
        if (!doc.lens().isColored()) {
            throw new ToolException(label + " has no guard: guards exist only in colored nets (time intervals are on arcs; use editNet).");
        }
        GuardExpression guard = component.getGuardExpression();
        if (guard == null) throw new ToolException(label + " has no guard to edit.");
        String text = guard.toString();
        String newText = substitute(text, old, replacement, "the guard of " + label);
        GuardExpression expression;
        try {
            expression = GuardExpressionParser.parse(newText, network);
            expression.validateAndInferColorType();
        } catch (Throwable e) {
            throw new ToolException("the new guard of " + label + ", `" + newText + "`, is invalid: " + EditQueries.message(e));
        }
        if (expression instanceof OrExpression or) or.setSimpleProperty(true);
        else if (expression instanceof AndExpression and) and.setSimpleProperty(true);
        execute(new SetTransitionExpressionCommand(component, guard, expression));
        tx.changed("Changed the guard of " + label + ": " + text + " → " + expression + ".");
    }

    private TimedTransitionComponent transitionObject(Object element) throws ToolException {
        TimedTransition transition;
        if (element instanceof SharedTransition shared) {
            if (shared.transitions().isEmpty()) {
                throw new ToolException("shared transition " + shared.name() + " is not used in any component, so its guard cannot be edited.");
            }
            transition = shared.transitions().iterator().next();
        } else {
            transition = (TimedTransition) element;
        }
        for (Transition t : template(transition.model()).guiModel().getTransitions()) {
            if (t instanceof TimedTransitionComponent tt && tt.underlyingTransition() == transition) return tt;
        }
        throw new IllegalStateException("transition " + transition.name() + " is not drawn");
    }

    // ---------------------------------------------------------------- arc expressions

    private void replaceInArc(Object arc, String old, String replacement) throws ToolException {
        String uid = tx.ids().of(arc);
        TimedArcPetriNet component = arcModel(arc);
        Arc object = arcObject(arc, component);
        String label = "arc " + uid + " (" + ends(arc) + ")";
        if (!doc.lens().isColored()) {
            throw new ToolException(label + " has no expression: arc expressions exist only in colored nets (use editNet to change weights).");
        }
        if (arc instanceof TransportArc transport) {
            if (transport.getInputExpression() == null || transport.getOutputExpression() == null) {
                throw new ToolException(label + " has no expression to edit.");
            }
            String text = transport.getInputExpression() + " -> " + transport.getOutputExpression();
            String newText = substitute(text, old, replacement, "the expression of " + label);
            String[] parts = newText.split(" -> ", -1);
            if (parts.length != 2) {
                throw new ToolException("the new text `" + newText + "` of transport " + label + " must be \"input expression -> output expression\" (with one \" -> \").");
            }
            ArcExpression input = parseArc(parts[0].strip(), transport.source().getColorType(), true, label, newText);
            ArcExpression output = parseArc(parts[1].strip(), transport.destination().getColorType(), true, label, newText);
            if (input instanceof NumberOfExpression in && output instanceof NumberOfExpression out && !in.getNumber().equals(out.getNumber())) {
                throw new ToolException("the new text `" + newText + "` of transport " + label + " moves " + in.getNumber() + " tokens in and "
                    + out.getNumber() + " out; a transport arc moves the same number on both sides.");
            }
            execute(new SetTransportArcExpressionsCommand((TimedTransportArcComponent) object, transport.getInputExpression(), input,
                transport.getOutputExpression(), output));
            tx.changed("Changed the expression of transport " + label + ": " + text + " → " + input + " -> " + output + ".");
            return;
        }
        ArcExpression current = expressionOf(arc);
        if (current == null) throw new ToolException(label + " has no expression to edit.");
        String text = current.toString();
        String newText = substitute(text, old, replacement, "the expression of " + label);
        var colorType = arc instanceof TimedOutputArc out ? out.destination().getColorType() : ((TimedInputArc) arc).source().getColorType();
        ArcExpression expression = parseArc(newText, colorType, false, label, newText);
        execute(new SetArcExpressionCommand(object, current, expression));
        tx.changed("Changed the expression of " + label + ": " + text + " → " + expression + ".");
    }

    private ArcExpression parseArc(String text, dk.aau.cs.model.CPN.ColorType colorType, boolean transport, String label, String whole) throws ToolException {
        try {
            return transport ? ArcExpressionParser.parseNumberOfExpression(text, colorType, network)
                : ArcExpressionParser.parse(text, colorType, network);
        } catch (Throwable e) {
            throw new ToolException("the new expression of " + label + ", `" + whole + "`, is invalid for color type "
                + colorType.getName() + ": " + EditQueries.message(e));
        }
    }

    private static ArcExpression expressionOf(Object arc) {
        if (arc instanceof TimedOutputArc out) return out.getExpression();
        return ((TimedInputArc) arc).getArcExpression();
    }

    private static String ends(Object arc) {
        if (arc instanceof TransportArc a) return a.source().name() + " -> " + a.transition().name() + " -> " + a.destination().name();
        if (arc instanceof TimedOutputArc a) return a.source().name() + " -> " + a.destination().name();
        TimedInputArc a = (TimedInputArc) arc;
        return a.source().name() + " -> " + a.destination().name();
    }

    private static TimedArcPetriNet arcModel(Object arc) {
        if (arc instanceof TransportArc a) return a.model();
        if (arc instanceof TimedOutputArc a) return a.model();
        return ((TimedInputArc) arc).model();
    }

    private Arc arcObject(Object arc, TimedArcPetriNet component) {
        for (Arc a : template(component).guiModel().getArcs()) {
            Object underlying;
            if (a instanceof TimedTransportArcComponent t) underlying = t.underlyingTransportArc();
            else if (a instanceof TimedInhibitorArcComponent i) underlying = i.underlyingTimedInhibitorArc();
            else if (a instanceof TimedInputArcComponent i) underlying = i.underlyingTimedInputArc();
            else if (a instanceof TimedOutputArcComponent o) underlying = o.underlyingArc();
            else underlying = null;
            if (underlying == arc) return a;
        }
        throw new IllegalStateException("arc is not drawn");
    }

    private Template template(TimedArcPetriNet component) {
        for (Template t : tab.allTemplates()) {
            if (t.model() == component) return t;
        }
        throw new IllegalStateException("component " + component.name() + " has no template");
    }

    // ---------------------------------------------------------------- constants

    private void replaceInConstant(Constant constant, String old, String replacement) throws ToolException {
        String name = constant.name();
        String text = valueText(constant.toString(), name);
        String newText = substitute(text, old, replacement, "the value of constant " + name);
        LinkedHashSet<Integer> values = new LinkedHashSet<>();
        for (String part : values(newText)) {
            try {
                int value = Integer.parseInt(part);
                if (value < 0) throw new NumberFormatException();
                values.add(value);
            } catch (NumberFormatException e) {
                throw new ToolException("the new value `" + newText + "` of constant " + name + " is invalid: values must be non-negative integers"
                    + " (several values separated by commas).");
            }
        }
        network.buildConstraints();
        for (int value : values) {
            if (value < constant.lowerBound() || value > constant.upperBound()) {
                throw new ToolException("the new value `" + newText + "` of constant " + name + " is invalid for the current net: it must be from "
                    + constant.lowerBound() + " to " + constant.upperBound() + ", or a guard becomes invalid or an arc weight 0.");
            }
        }
        Command command = network.updateConstant(name, new Constant(name, values));
        if (command == null) throw new ToolException("TAPAAL refused the new value `" + newText + "` of constant " + name + ".");
        tx.record(command);
        tx.changed("Changed constant " + name + ": " + text + " → " + valueText(network.getConstant(name).toString(), name) + ".");
    }

    private void replaceInRealConstant(RealConstant constant, String old, String replacement) throws ToolException {
        String name = constant.name();
        String text = valueText(constant.toString(), name);
        String newText = substitute(text, old, replacement, "the value of constant " + name);
        LinkedHashSet<Double> values = new LinkedHashSet<>();
        for (String part : values(newText)) {
            try {
                double value = Double.parseDouble(part);
                if (!Double.isFinite(value)) throw new NumberFormatException();
                values.add(value);
            } catch (NumberFormatException e) {
                throw new ToolException("the new value `" + newText + "` of constant " + name + " is invalid: values must be real numbers"
                    + " (several values separated by commas).");
            }
        }
        Command command = network.updateRealConstant(name, new RealConstant(name, values));
        if (command == null) throw new ToolException("TAPAAL refused the new value `" + newText + "` of constant " + name + ".");
        tx.record(command);
        tx.changed("Changed constant " + name + ": " + text + " → " + valueText(network.getRealConstant(name).toString(), name) + ".");
    }

    /** "5" from "N = 5", and "1, 2, 3" from "N = {1, 2, 3}". */
    private static String valueText(String constantText, String name) {
        String value = constantText.substring((name + " = ").length());
        return value.startsWith("{") && value.endsWith("}") ? value.substring(1, value.length() - 1) : value;
    }

    private static List<String> values(String text) {
        String t = text.strip();
        if (t.startsWith("{") && t.endsWith("}")) t = t.substring(1, t.length() - 1);
        List<String> parts = new ArrayList<>();
        for (String part : t.split(",", -1)) parts.add(part.strip());
        return parts;
    }

    // ---------------------------------------------------------------- shared

    /** {@code text} with its single occurrence of {@code old} replaced; an error when {@code old} occurs 0 or several times. */
    static String substitute(String text, String old, String replacement, String what) throws ToolException {
        int count = 0;
        for (int i = text.indexOf(old); i >= 0; i = text.indexOf(old, i + 1)) count++;
        if (count == 0) throw new ToolException("`" + old + "` does not occur in " + what + ": " + text);
        if (count > 1) {
            throw new ToolException("`" + old + "` occurs " + count + " times in " + what + " (" + text + "); include more context so it matches once.");
        }
        int at = text.indexOf(old);
        return text.substring(0, at) + replacement + text.substring(at + old.length());
    }

    private void execute(Command command) {
        tx.execute(command);
    }
}
