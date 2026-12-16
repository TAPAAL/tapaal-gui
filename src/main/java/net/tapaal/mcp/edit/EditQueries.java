package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAbstractProperty;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The editQueries tool: adds, changes, deletes and reorders the selected net's queries, all or none, as one
 * {@link EditTransaction}. Query text is parsed and checked as the query dialog does; new queries get the options the
 * dialog gives a new query ({@link NewQuery}).
 */
public final class EditQueries {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");
    private static final Pattern UID = Pattern.compile("q[0-9]+");

    private static final Map<String, List<String>> FIELDS = new LinkedHashMap<>();

    static {
        FIELDS.put("add", List.of("text", "name", "as", "category"));
        FIELDS.put("update", List.of("query", "text", "name"));
        FIELDS.put("delete", List.of("query"));
        FIELDS.put("move", List.of("query", "to", "before", "after"));
    }

    /** HyperLTL's grammar has no short names (TAPAALHyperLTLQueryParser: trace.component.place, trace.component.transition). */
    static final String HYPER_NAMES = "names are never shortened: every place is Trace.Component.Place and every transition "
        + "Trace.Component.Transition";

    /**
     * HyperLTL's operators (TAPAALHyperLTLQueryParser tokens). The parser has no implication, and when it meets one it
     * reports the error at the quantifier before it, so the hint names it.
     */
    static final String HYPER_OPERATORS = "its operators are and, or, !, X, F, G, U and comparisons; there is no -> or <->, "
        + "so write a -> b as !a or b";

    static final String SMC_TEXT = "In a stochastic net the query text is F or G followed by a proposition, like F P = 0 or "
        + "G TAPN1.P <= 5; there is no PF, PG, E, A or [<=10] in the text: set the time or step bound with setQueryOptions "
        + "(smc.timeBound, smc.stepBound).";

    static final String DESCRIPTION = "Adds, changes, deletes and reorders the queries of the selected net: runs a list of "
        + "operations in order, all or none, as ONE undo step for the user. Operations (op): add {text, name?, as?, "
        + "category? (untimed nets only: CTL (default), LTL or HyperLTL)}; update {query, text?, name?}; "
        + "delete {query}; move {query, and one of: to (0-based position in the list), before (a query), after (a query)}. "
        + "Refer to queries by id (q3) or name; a new query's \"as\" name works in later operations of the same call. Query "
        + "text uses TAPAAL's query syntax for the net's type, as shown by getModel (e.g. EF Sender.Buf >= 2, AG !(deadlock) - "
        + "a negation needs parentheses: !(...) or not(...) -, or for untimed nets also transitions like EF Sender.Send); Component.Place names places, and a name unique in "
        + "the net may stand alone. " + SMC_TEXT + " HyperLTL (untimed nets, not games) quantifies named traces at the start, all A or "
        + "all E, and prefixes every place and transition with its trace; " + HYPER_NAMES + "; " + HYPER_OPERATORS + ", like A T1 (A T2 (G (T1.Sender.Buf = "
        + "T2.Sender.Buf))). Text is parsed and checked like in the query dialog: a parse error or an unknown place "
        + "or transition refuses the whole call. New queries get the verification options TAPAAL's query dialog gives a new "
        + "query; a changed text adjusts the options it rules out, as the dialog does. Whether a query is active follows "
        + "from whether its components are active. Answer: \"Net: name\", one line per change (\"Added query q31 \\\"Buffer bound\\\": AG Sender.Buf <= 2.\"), "
        + "\"Added: as-name → id\", then the net's problems. Use it to add or change queries; for a small change inside a "
        + "long query text use replaceText.";

    static final String SCHEMA = "{\"type\": \"object\", \"properties\": {\"operations\": {\"type\": \"array\", \"minItems\": 1, "
        + "\"description\": \"The operations, run in order.\", \"items\": {\"type\": \"object\", \"properties\": {"
        + "\"op\": {\"type\": \"string\", \"enum\": [\"add\", \"update\", \"delete\", \"move\"]}, "
        + "\"query\": {\"type\": \"string\", \"description\": \"The query to update, delete or move: id (q3), name, or an \\\"as\\\" name of this call.\"}, "
        + "\"text\": {\"type\": \"string\", \"description\": \"The query in TAPAAL's syntax, e.g. EF Sender.Buf >= 2.\"}, "
        + "\"name\": {\"type\": \"string\", \"description\": \"The query's name (the new name in update).\"}, "
        + "\"as\": {\"type\": \"string\", \"description\": \"A name later operations of this call can use for the new query: "
        + "letters, digits and _, and not shaped like an id (so not q1).\"}, "
        + "\"category\": {\"type\": \"string\", \"enum\": [\"CTL\", \"LTL\", \"HyperLTL\"],\"description\": \"Query type for untimed nets.\"}, "
        + "\"to\": {\"type\": \"integer\", \"minimum\": 0, \"description\": \"New 0-based position in the query list.\"}, "
        + "\"before\": {\"type\": \"string\", \"description\": \"Move the query just before this query.\"}, "
        + "\"after\": {\"type\": \"string\", \"description\": \"Move the query just after this query.\"}}, "
        + "\"required\": [\"op\"], \"additionalProperties\": false}}}, "
        + "\"required\": [\"operations\"], \"additionalProperties\": false}";

    public static Tool tool(Workspace workspace) {
        return new Tool("editQueries", EditNet.GROUP, DESCRIPTION, SCHEMA, ThreadMark.EDT, args -> {
            PetriNetTab tab = workspace.selectedTab();
            List<?> operations = args.get("operations") instanceof List<?> list ? list : List.of();
            return EditTransaction.run(tab, tx -> new EditQueries(tx).apply(operations));
        });
    }

    /** A query of the list being edited, with its new field values (applied to the query when the call succeeds). */
    private static final class Item {
        final TAPNQuery query;
        final boolean isNew;
        String name;
        TCTLAbstractProperty property;
        boolean active;
        SetQueriesCommand.Options options;
        /** A HyperLTL query's trace list, else null. */
        List<String> traces;
        boolean deleted;

        Item(TAPNQuery query, boolean isNew) {
            this.query = query;
            this.isNew = isNew;
            this.name = query.getName();
            this.property = query.getProperty();
            this.active = query.isActive();
            this.options = SetQueriesCommand.Options.of(query);
            this.traces = query.getTraceList() == null ? null : List.copyOf(query.getTraceList());
        }
    }

    private final EditTransaction tx;
    private final PetriNetTab tab;
    private final NetDocument doc;
    private final List<Item> items = new ArrayList<>();
    private final Map<String, Item> asNames = new LinkedHashMap<>();
    private final List<Supplier<String>> report = new ArrayList<>();
    /** Items whose name this call set, checked for duplicate names at the end. */
    private final List<Item> named = new ArrayList<>();

    private EditQueries(EditTransaction tx) {
        this.tx = tx;
        this.tab = tx.tab();
        this.doc = tx.document();
        for (TAPNQuery q : doc.queries()) items.add(new Item(q, false));
    }

    private void apply(List<?> operations) throws ToolException {
        if (operations.isEmpty()) throw new ToolException("operations is empty; give at least one operation.");
        for (int i = 0; i < operations.size(); i++) {
            Object raw = operations.get(i);
            String name = raw instanceof Map<?, ?> m ? String.valueOf(m.get("op")) : "?";
            try {
                if (!(raw instanceof Map<?, ?> op)) throw new ToolException("an operation is an object, like {\"op\": \"add\", ...}.");
                checkFields(name, op);
                switch (name) {
                    case "add" -> add(op);
                    case "update" -> update(op);
                    case "delete" -> delete(op);
                    case "move" -> move(op);
                    default -> throw new ToolException("unknown op.");
                }
            } catch (ToolException e) {
                throw new ToolException("Operation " + (i + 1) + " (" + name + "): " + lowerFirst(e.getMessage()));
            }
        }

        List<SetQueriesCommand.State> before = new ArrayList<>();
        for (TAPNQuery q : doc.queries()) before.add(SetQueriesCommand.State.of(q));
        List<SetQueriesCommand.State> after = new ArrayList<>();
        for (Item item : items) {
            if (!item.deleted) after.add(new SetQueriesCommand.State(item.query, item.name, item.property, item.active, item.options, item.traces));
        }
        SetQueriesCommand command = new SetQueriesCommand(tab, before, after);
        tx.execute(command);

        for (Supplier<String> line : report) tx.changed(line.get());
        for (Map.Entry<String, Item> entry : asNames.entrySet()) {
            if (!entry.getValue().deleted) tx.added(entry.getKey(), entry.getValue().query);
        }
        List<Item> warned = new ArrayList<>();
        for (Item item : named) {
            if (item.deleted || warned.contains(item)) continue;
            List<Item> same = live().stream().filter(other -> other.name.equals(item.name)).toList();
            if (same.size() > 1) {
                warned.addAll(same);
                List<String> uids = new ArrayList<>();
                for (Item other : same) uids.add(uid(other));
                tx.changed("Warning: queries " + String.join(", ", uids) + " are all named \"" + item.name
                    + "\"; TAPAAL allows it, but the name then does not identify one query. Prefer unique names.");
            }
        }
    }

    // ---------------------------------------------------------------- operations

    private void add(Map<?, ?> op) throws ToolException {
        String text = required(op, "text");
        TAPNQuery.QueryCategory category = category(op);
        TCTLAbstractProperty property = parse(text, category);
        String name = string(op, "name");
        if (name == null) name = defaultName();
        checkName(name);
        TAPNQuery query = NewQuery.create(name, property, category, doc.network(), doc.lens());
        query.setActive(NewQuery.derivedActive(property, doc.network()));
        Item item = new Item(query, true);
        defineAs(op, item);
        items.add(item);
        named.add(item);
        String line = " \"" + name + "\": " + property + "." + (category == TAPNQuery.QueryCategory.LTL || category == TAPNQuery.QueryCategory.HyperLTL ? " (" + category + ")" : "")
            + (item.active ? "" : " (inactive: it names a place of an inactive component)");
        report.add(() -> item.deleted ? "Added query" + line : "Added query " + uid(item) + line);
    }

    private void update(Map<?, ?> op) throws ToolException {
        Item item = item(required(op, "query"));
        String text = string(op, "text");
        String name = string(op, "name");
        if (text == null && name == null) {
            throw new ToolException("nothing to change; give text or name.");
        }
        String oldName = item.name;
        String oldText = item.property.toString();
        boolean oldActive = item.active;
        SetQueriesCommand.Options oldOptions = item.options;
        List<String> oldTraces = item.traces;
        if (text != null) {
            TCTLAbstractProperty oldProperty = item.property;
            item.property = parse(text, item.query.getCategory());
            if (item.query.getCategory() == TAPNQuery.QueryCategory.HyperLTL) item.traces = NewQuery.traces(item.traces, item.property);
            item.options = NewQuery.rederive(item.options, oldProperty, item.property, item.query, doc.network(), doc.lens());
            item.active = NewQuery.derivedActive(item.property, doc.network());
        }
        if (name != null) {
            checkName(name);
            item.name = name;
            named.add(item);
        }

        List<String> changes = new ArrayList<>();
        if (!item.name.equals(oldName)) changes.add("name \"" + oldName + "\" → \"" + item.name + "\"");
        String newText = item.property.toString();
        if (!newText.equals(oldText)) changes.add("text " + oldText + " → " + newText);
        if (item.traces != null && !item.traces.equals(oldTraces)) changes.add("traces " + String.join(", ", item.traces));
        if (item.active != oldActive) changes.add(item.active ? "now active" : "now inactive");
        changes.addAll(optionChanges(oldOptions, item.options));
        String label = "\"" + item.name + "\"";
        if (changes.isEmpty()) {
            report.add(() -> "Query " + uid(item) + " " + label + " already was like that.");
        } else {
            report.add(() -> "Changed query " + uid(item) + " " + label + ": " + String.join("; ", changes) + ".");
        }
    }

    private void delete(Map<?, ?> op) throws ToolException {
        Item item = item(required(op, "query"));
        item.deleted = true;
        String label = "\"" + item.name + "\"";
        if (item.isNew) {
            report.add(() -> "Deleted query " + label + " again (added earlier in this call).");
        } else {
            report.add(() -> "Deleted query " + uid(item) + " " + label + ".");
        }
    }

    private void move(Map<?, ?> op) throws ToolException {
        Item item = item(required(op, "query"));
        Integer to = op.get("to") instanceof Number n ? n.intValue() : null;
        String before = string(op, "before");
        String after = string(op, "after");
        int given = (to != null ? 1 : 0) + (before != null ? 1 : 0) + (after != null ? 1 : 0);
        if (given != 1) throw new ToolException("give exactly one of to, before and after.");

        List<Item> live = live();
        int from = live.indexOf(item);
        int target;
        if (to != null) {
            if (to < 0 || to >= live.size()) {
                throw new ToolException("`to` must be a position from 0 to " + (live.size() - 1) + " (there are " + live.size() + " queries).");
            }
            target = to;
        } else {
            Item other = item(before != null ? before : after);
            if (other == item) throw new ToolException("a query cannot be moved " + (before != null ? "before" : "after") + " itself.");
            List<Item> without = new ArrayList<>(live);
            without.remove(item);
            target = without.indexOf(other) + (after != null ? 1 : 0);
        }
        items.remove(item);
        // Place the item so that it has `target` live items before it.
        int seen = 0;
        int index = 0;
        while (index < items.size() && seen < target) {
            if (!items.get(index).deleted) seen++;
            index++;
        }
        items.add(index, item);
        int position = target;
        int count = live.size();
        String label = "\"" + item.name + "\"";
        if (from == target) {
            report.add(() -> "Query " + uid(item) + " " + label + " already was at position " + position + ".");
        } else {
            report.add(() -> "Moved query " + uid(item) + " " + label + " from position " + from + " to " + position + " (of " + count + ").");
        }
    }

    // ---------------------------------------------------------------- helpers

    /** The option changes the query dialog would make, as "engine verifytapn → verifydtapn" and the like. */
    static List<String> optionChanges(SetQueriesCommand.Options before, SetQueriesCommand.Options after) {
        List<String> changes = new ArrayList<>();
        if (before.reduction() != after.reduction()) changes.add("engine " + before.reduction() + " → " + after.reduction());
        if (before.search() != after.search()) changes.add("search " + before.search() + " → " + after.search());
        if (before.trace() != after.trace()) changes.add("trace " + before.trace() + " → " + after.trace());
        if (before.timeDarts() != after.timeDarts()) changes.add("time darts off");
        if (before.stubborn() != after.stubborn()) changes.add("stubborn reduction off");
        if (before.explicitSearch() != after.explicitSearch()) changes.add("explicit search off");
        if (before.symmetry() != after.symmetry()) changes.add("symmetry reduction " + (after.symmetry() ? "on" : "off"));
        if (before.overApproximation() != after.overApproximation()) changes.add("skeleton analysis " + (after.overApproximation() ? "on" : "off"));
        if (before.tar() != after.tar()) changes.add("trace abstraction refinement off");
        return changes;
    }

    private List<Item> live() {
        return items.stream().filter(i -> !i.deleted).toList();
    }

    private String uid(Item item) {
        return tx.ids().ofQuery(item.query);
    }

    /** Resolves a query reference: an "as" name of this call, a uid, or a (current) name. */
    private Item item(String ref) throws ToolException {
        Item as = asNames.get(ref);
        if (as != null) {
            if (as.deleted) throw new ToolException("`" + ref + "` was deleted by an earlier operation of this call.");
            return as;
        }
        List<Item> live = live();
        if (UID.matcher(ref).matches()) {
            for (Item item : items) {
                if (!item.isNew && ref.equals(uid(item))) {
                    if (item.deleted) throw new ToolException("query " + ref + " was deleted by an earlier operation of this call.");
                    return item;
                }
            }
        }
        List<Item> byName = live.stream().filter(i -> i.name.equals(ref)).toList();
        if (byName.size() == 1) return byName.get(0);
        if (byName.size() > 1) {
            List<String> uids = new ArrayList<>();
            for (Item i : byName) uids.add(i.isNew ? "a query added in this call" : uid(i));
            throw new ToolException("`" + ref + "` is ambiguous: queries " + String.join(", ", uids) + " have that name; use the id.");
        }
        List<String> choices = new ArrayList<>();
        for (Item i : live) choices.add(i.isNew ? "\"" + i.name + "\"" : uid(i) + " \"" + i.name + "\"");
        if (choices.isEmpty()) throw new ToolException("there is no query `" + ref + "`; the net has no queries.");
        throw new ToolException("there is no query `" + ref + "`. The queries are " + NetSummary.joinCapped(choices, ElementResolver.MAX_CHOICES) + ".");
    }

    private void defineAs(Map<?, ?> op, Item item) throws ToolException {
        String as = string(op, "as");
        if (as == null) return;
        if (!NAME.matcher(as).matches() || UID.matcher(as).matches()) {
            throw new ToolException("\"as\" name `" + as + "` must be a plain name (letters, digits, _), not an id like q3.");
        }
        if (asNames.containsKey(as)) throw new ToolException("\"as\" name `" + as + "` is already used in this call.");
        for (Item other : live()) {
            if (other.name.equals(as) && other != item) {
                throw new ToolException("\"as\" name `" + as + "` is already the name of query " + (other.isNew ? "\"" + other.name + "\"" : uid(other)) + "; choose another.");
            }
        }
        asNames.put(as, item);
    }

    private TAPNQuery.QueryCategory category(Map<?, ?> op) throws ToolException {
        return category(string(op, "category"), doc.lens());
    }

    /** The query type named by {@code category} (null: the default) for a new query of a net with this lens. */
    static TAPNQuery.QueryCategory category(String category, TAPNLens lens) throws ToolException {
        if (category == null) return lens.isTimed() ? TAPNQuery.QueryCategory.Default : TAPNQuery.QueryCategory.CTL;
        if (lens.isTimed()) {
            throw new ToolException("`category` is only for untimed nets (CTL, LTL or HyperLTL); this net is timed, and its queries have no category.");
        }
        return switch (category) {
            case "CTL" -> TAPNQuery.QueryCategory.CTL;
            case "LTL" -> TAPNQuery.QueryCategory.LTL;
            case "HyperLTL" -> {
                if (lens.isGame()) throw new ToolException("HyperLTL queries are not for games; TAPAAL's query dialog offers only CTL for them.");
                yield TAPNQuery.QueryCategory.HyperLTL;
            }
            default -> throw new ToolException("`category` must be CTL, LTL or HyperLTL.");
        };
    }

    /** Parses and checks query text as the query dialog does. */
    private TCTLAbstractProperty parse(String text, TAPNQuery.QueryCategory category) throws ToolException {
        return parse(doc, text, category);
    }

    /** Parses and checks query text for {@code doc}'s net as the query dialog does. */
    static TCTLAbstractProperty parse(NetDocument doc, String text, TAPNQuery.QueryCategory category) throws ToolException {
        TCTLAbstractProperty property;
        try {
            property = ProblemCollector.parseQuery(doc.lens(), category, text);
        } catch (Throwable e) {
            throw new ToolException("the query text `" + text + "` does not parse: " + message(e) + hyperHint(category) + smcHint(doc.lens()) + negationHint(text));
        }
        if (property == null) throw new ToolException("the query text is empty.");
        List<String> errors = ProblemCollector.queryTextErrors(doc, property, category);
        if (!errors.isEmpty()) {
            throw new ToolException("the query `" + text + "` is refused: " + String.join("; ", errors) + ".");
        }
        return property;
    }

    /** For a HyperLTL query's parse error: a reminder of its names and operators, else "". */
    /** For text with a negation without parentheses (CTL and timed queries need them): how to write it. */
    static String negationHint(String text) {
        return java.util.regex.Pattern.compile("(!|\\bnot\\b)\\s*(?!\\(|=)").matcher(text).find()
            ? " A negation needs parentheses: !(deadlock), not(Sender.Buf > 2)." : "";
    }

    /** For a stochastic net's parse error: the form of an SMC query, and that its bounds are options, else "". */
    static String smcHint(TAPNLens lens) {
        return lens.isStochastic() ? " " + SMC_TEXT : "";
    }

    static String hyperHint(TAPNQuery.QueryCategory category) {
        return category == TAPNQuery.QueryCategory.HyperLTL ? " (in HyperLTL " + HYPER_NAMES + "; " + HYPER_OPERATORS + ")" : "";
    }

    /** A parser's message on one line, without the long list of expected tokens cut short. */
    static String message(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) return e.getClass().getSimpleName();
        String oneLine = message.strip().replaceAll("\\s+", " ");
        return oneLine.length() > 400 ? oneLine.substring(0, 400) + " ..." : oneLine;
    }

    private void checkName(String name) throws ToolException {
        if (name.isBlank()) throw new ToolException("a query name cannot be empty.");
    }

    private String defaultName() {
        int n = live().size() + 1;
        while (true) {
            String name = "Query " + n;
            if (live().stream().noneMatch(i -> i.name.equals(name))) return name;
            n++;
        }
    }

    private static String lowerFirst(String message) {
        if (message.length() > 1 && Character.isUpperCase(message.charAt(0)) && Character.isLowerCase(message.charAt(1))) {
            return Character.toLowerCase(message.charAt(0)) + message.substring(1);
        }
        return message;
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

    private static String string(Map<?, ?> op, String key) {
        Object value = op.get(key);
        return value == null ? null : value.toString().strip();
    }

    private static String required(Map<?, ?> op, String key) throws ToolException {
        String value = string(op, key);
        if (value == null || value.isEmpty()) throw new ToolException("`" + key + "` is missing.");
        return value;
    }
}
