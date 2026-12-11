package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.translations.ReductionOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one-off checks of verifyQueries: query text verified without adding a query to the net. Each check becomes a
 * query of its own, named check1, check2, ..., that is never put in the net: its text is parsed and checked as
 * editQueries does, it gets the options TAPAAL's query dialog gives a new query, and its options are then set as
 * setQueryOptions sets them.
 */
public final class CheckQueries {
    /** The name of the {@code i}-th check (0-based) of a run: check1, check2, ... */
    public static String name(int i) {
        return "check" + (i + 1);
    }

    /** Whether {@code ref} is shaped like a check's name. */
    public static boolean isCheckName(String ref) {
        return ref != null && ref.strip().matches("check[1-9][0-9]*");
    }

    public static final String SCHEMA = "\"checks\": {\"type\": \"array\", \"minItems\": 1, \"description\": \"One-off "
        + "checks: query text verified like a query without adding a query to the net (the net, its queries and the undo "
        + "history stay unchanged). They run after the queries, as check1, check2, ...\", \"items\": {\"type\": \"object\", "
        + "\"properties\": {"
        + "\"text\": {\"type\": \"string\", \"description\": \"The query in TAPAAL's syntax, as editQueries takes it, e.g. "
        + "EF Sender.Buf >= 2.\"}, "
        + "\"category\": {\"type\": \"string\", \"enum\": [\"CTL\", \"LTL\", \"HyperLTL\"], \"description\": \"Query type for "
        + "untimed nets; default CTL.\"}, "
        + "\"options\": {\"type\": \"object\", \"additionalProperties\": true, \"description\": \"Verification options, keys "
        + "and values as setQueryOptions takes them, e.g. {\\\"trace\\\": \\\"some\\\"}; default: those TAPAAL's query dialog "
        + "gives a new query.\"}}, \"required\": [\"text\"], \"additionalProperties\": false}}";

    private static final Set<String> FIELDS = Set.of("text", "category", "options");

    private CheckQueries() {}

    /** The checks as queries named check1, check2, ..., in order. Call on the EDT. */
    public static List<TAPNQuery> create(NetDocument doc, List<?> checks) throws ToolException {
        if (checks.isEmpty()) throw new ToolException("checks is empty; leave it out, or give at least one check like {\"text\": \"EF Done >= 1\"}.");
        List<TAPNQuery> queries = new ArrayList<>();
        for (int i = 0; i < checks.size(); i++) {
            String name = name(i);
            try {
                queries.add(create(doc, name, checks.get(i)));
            } catch (ToolException e) {
                String message = e.getMessage().strip();
                throw new ToolException("Check " + (i + 1) + " (" + name + "): " + message + (message.endsWith(".") ? "" : ".")
                    + " Nothing was verified.");
            }
        }
        return queries;
    }

    private static TAPNQuery create(NetDocument doc, String name, Object raw) throws ToolException {
        if (!(raw instanceof Map<?, ?> check)) throw new ToolException("a check is an object, like {\"text\": \"EF Done >= 1\"}.");
        for (Object key : check.keySet()) {
            if (!FIELDS.contains(String.valueOf(key))) {
                throw new ToolException("`" + key + "` is not a field of a check; its fields are text, category and options.");
            }
        }
        Object text = check.get("text");
        if (!(text instanceof String t) || t.isBlank()) throw new ToolException("`text` is missing: the query to check, like EF Done >= 1.");
        Object category = check.get("category");
        if (category != null && !(category instanceof String)) throw new ToolException("`category` must be CTL, LTL or HyperLTL.");
        Object options = check.get("options");
        if (options != null && !(options instanceof Map<?, ?>)) {
            throw new ToolException("`options` must be an object of option keys and values, like {\"trace\": \"some\"}.");
        }
        TAPNQuery.QueryCategory type = EditQueries.category(category == null ? null : ((String) category).strip(), doc.lens());
        TCTLAbstractProperty property = EditQueries.parse(doc, t.strip(), type);
        TAPNQuery query = QueryOptionsTools.checkQuery(doc, name, property, type, options == null ? Map.of() : (Map<?, ?>) options);
        if (!query.isActive()) {
            throw new ToolException("it names a place or transition of a component that is not active, which TAPAAL does not verify.");
        }
        ReductionOption engine = Verifier.convertQuery(query, doc.lens(), doc.network()).getReductionOption();
        if (engine != ReductionOption.VerifyTAPN && engine != ReductionOption.VerifyDTAPN && engine != ReductionOption.VerifyPN) {
            throw new ToolException("its engine is UPPAAL (" + engine + "), which the agent tools do not run; give engine "
                + "verifytapn, verifydtapn or verifypn in its options.");
        }
        return query;
    }
}
