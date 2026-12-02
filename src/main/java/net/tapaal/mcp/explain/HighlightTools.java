package net.tapaal.mcp.explain;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.widgets.QueryPane;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * highlight and clearHighlights: numbered badges the agent puts on elements, components, queries and passages of a
 * query's text while explaining the net, with notes listed beside the canvas. See {@link Highlights}.
 */
public final class HighlightTools {
    public static final String GROUP = "explaining";
    public static final int MAX_ITEMS = 30;
    private static final Pattern QUERY_UID = Pattern.compile("^q[0-9]+$");

    private HighlightTools() {}

    public static List<Tool> all(Workspace ws) {
        return List.of(
            new Tool("highlight", GROUP,
                "Points at things in TAPAAL while you explain the net: each item gets a numbered badge (1, 2, 3, ...) next to "
                    + "its place, transition, arc or note on the canvas, on its query in the query list, or in the canvas corner "
                    + "for a component, and its note is listed in the Agent highlights panel beside the canvas under the "
                    + "item's name and component (the user never sees ids there, except for an arc or an unnamed query), where "
                    + "the user can click it to show the element; so the note need not repeat the name. Write each note for the "
                    + "user as one or two complete sentences saying what the item is or does here, using names, never ids; not "
                    + "a fragment or a question. A target is an element (id like p12, t5, a7, or a name, or "
                    + "Component.Name), an annotation note (n4), a component (c1 or its name), a query (q2 or its name), or a passage of a query's "
                    + "text as {\"query\": \"q2\", \"text\": \"EF\"}. mode=replace (default) removes your earlier highlights, "
                    + "add appends with the next numbers. With replace, when none of the items is on the component shown, "
                    + "the canvas switches to the component of the first item drawn in one; add never switches it. Highlights are "
                    + "not part of the net: no undo step, nothing saved. Remove them with clearHighlights; replaceModel and "
                    + "replaceComponent clear them, since they replace the elements.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"items\": {\"type\": \"array\", \"minItems\": 1, \"maxItems\": " + MAX_ITEMS + ", \"items\": "
                    + "{\"type\": \"object\", \"properties\": {"
                    + "\"target\": {\"oneOf\": ["
                    + "{\"type\": \"string\", \"description\": \"Element, component or query: id or name, or Component.Name.\"}, "
                    + "{\"type\": \"object\", \"properties\": {\"query\": {\"type\": \"string\", \"description\": \"Query id or name.\"}, "
                    + "\"text\": {\"type\": \"string\", \"description\": \"A passage of the query's text, exactly as getModel shows it, starting and ending at whole names (Sender.P, not just P).\"}}, "
                    + "\"required\": [\"query\", \"text\"], \"additionalProperties\": false}]}, "
                    + "\"note\": {\"type\": \"string\", \"description\": \"One or two complete sentences for the user, shown under the item's name: what it is or does here. Use names, never ids; not a fragment or a question; no need to repeat the name.\"}}, "
                    + "\"required\": [\"target\"], \"additionalProperties\": false}}, "
                    + "\"mode\": {\"type\": \"string\", \"enum\": [\"replace\", \"add\"], \"default\": \"replace\"}}, "
                    + "\"required\": [\"items\"], \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    PetriNetTab tab = ws.selectedTab();
                    NetDocument doc = ws.selected();
                    @SuppressWarnings("unchecked")
                    List<Object> items = (List<Object>) args.get("items");
                    return ToolResult.ok(highlight(tab, doc, ws.ids(doc), items, "add".equals(args.get("mode"))));
                }),
            new Tool("clearHighlights", GROUP,
                "Removes all your highlights (badges and notes) from the selected net.",
                "{\"type\": \"object\", \"properties\": {}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    PetriNetTab tab = ws.selectedTab();
                    return ToolResult.ok(clearHighlights(tab, ws.selected()));
                })
        );
    }

    public static String highlight(PetriNetTab tab, NetDocument doc, IdSource ids, List<Object> rawItems, boolean add) throws ToolException {
        String header = ReadingTools.header(doc);
        if (rawItems == null || rawItems.isEmpty()) throw new ToolException(header + "Nothing was highlighted: no items given.");
        Highlights highlights = Highlights.of(tab);
        int number = add ? highlights.nextNumber() : 1;
        ElementResolver resolver = new ElementResolver(doc, ids);
        List<Highlights.Item> items = new ArrayList<>();
        for (int i = 0; i < rawItems.size(); i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) rawItems.get(i);
            Highlights.Item item;
            try {
                item = item(doc, ids, resolver, raw, number + i);
            } catch (ToolException e) {
                throw new ToolException(header + "Nothing was highlighted. Item " + (i + 1) + ": " + e.getMessage());
            }
            items.add(item);
        }
        boolean hadItems = !highlights.items().isEmpty();
        highlights.set(items, add);

        // A replace shows the component of the first item drawn in one, unless an item is on the shown component
        // already; adding never moves the canvas away from what the user (or the agent's last replace) shows.
        TimedArcPetriNet switchedTo = null;
        Highlights.Item firstDrawn = null;
        if (!add) {
            Template before = tab.currentTemplate();
            boolean anyShown = false;
            for (Highlights.Item item : items) {
                List<TimedArcPetriNet> components = highlights.componentsOf(item);
                if (components.isEmpty()) continue;
                if (firstDrawn == null) firstDrawn = item;
                if (before != null && components.contains(before.model())) anyShown = true;
            }
            if (firstDrawn != null && !anyShown) {
                TimedArcPetriNet target = highlights.componentsOf(firstDrawn).get(0);
                if (Highlights.showComponent(tab, target)) switchedTo = target;
            }
        }

        StringBuilder out = new StringBuilder(header);
        List<String> listed = new ArrayList<>();
        for (Highlights.Item item : items) listed.add(item.number() + " " + item.label());
        String count = items.size() + (items.size() == 1 ? " item" : " items");
        if (add) {
            out.append("Added ").append(count).append(" (").append(highlights.items().size()).append(" highlighted in all): ");
        } else {
            out.append("Highlighted ").append(count).append(hadItems ? ", replacing your earlier highlights" : "").append(": ");
        }
        out.append(String.join(", ", listed)).append(".\n");
        out.append("The user sees the numbers as badges next to the elements on the canvas and on the queries in the query list, "
            + "and the notes in the Agent highlights panel right of the canvas.\n");
        if (switchedTo != null) {
            out.append("The canvas now shows component ").append(ids.of(switchedTo)).append(' ').append(switchedTo.name())
                .append(", where item ").append(firstDrawn.number()).append(" is.\n");
        }
        Template shown = tab.currentTemplate();
        Map<String, List<String>> elsewhere = new LinkedHashMap<>();
        for (Highlights.Item item : items) {
            List<TimedArcPetriNet> components = highlights.componentsOf(item);
            if (components.isEmpty() || shown != null && components.contains(shown.model())) continue;
            String where = ids.of(components.get(0)) + " " + components.get(0).name();
            elsewhere.computeIfAbsent(where, k -> new ArrayList<>()).add(String.valueOf(item.number()));
        }
        if (!elsewhere.isEmpty()) {
            List<String> parts = new ArrayList<>();
            elsewhere.forEach((where, numbers) -> parts.add(String.join(", ", numbers) + " in " + where));
            out.append("Not on the shown component: ").append(String.join("; ", parts))
                .append("; their badges show when the user opens that component.\n");
        }
        return out.toString();
    }

    private static Highlights.Item item(NetDocument doc, IdSource ids, ElementResolver resolver, Map<String, Object> raw, int number) throws ToolException {
        Object target = raw.get("target");
        String note = raw.get("note") instanceof String s && !s.isBlank() ? s.strip() : null;
        if (target instanceof Map<?, ?> passage) {
            TAPNQuery query = query(doc, ids, resolver, String.valueOf(passage.get("query")));
            String text = String.valueOf(passage.get("text"));
            if (text.isBlank()) throw new ToolException("The passage of query " + ids.ofQuery(query) + " is empty.");
            if (!QueryPane.containsPassage(query.getQuery(), text)) {
                throw new ToolException("Query " + ids.ofQuery(query) + " \"" + query.getName() + "\" has no passage `" + text
                    + (query.getQuery().contains(text) ? "` as whole names (`" + text + "` is only part of a longer name there)" : "`")
                    + ". Its text is: " + query.getQuery());
            }
            return new Highlights.Item(number, query, null, text, note, Highlights.describe(query, text, ids), ids.ofQuery(query));
        }
        String ref = String.valueOf(target).strip();
        if (QUERY_UID.matcher(ref).matches()) {
            TAPNQuery query = query(doc, ids, resolver, ref);
            return new Highlights.Item(number, query, null, null, note, Highlights.describe(query, null, ids), ids.ofQuery(query));
        }
        ElementResolver.Resolved resolved;
        try {
            resolved = resolver.resolve(ref, ElementResolver.Kind.ELEMENT);
        } catch (ToolException notElement) {
            for (TAPNQuery q : doc.queries()) {
                if (ref.equals(q.getName())) return new Highlights.Item(number, q, null, null, note, Highlights.describe(q, null, ids), ids.ofQuery(q));
            }
            throw new ToolException(notElement.getMessage() + " " + queryChoices(doc, ids));
        }
        return new Highlights.Item(number, resolved.element(), resolved.component(), null, note,
            Highlights.describe(resolved.element(), null, ids), ids.of(resolved.element()));
    }

    private static TAPNQuery query(NetDocument doc, IdSource ids, ElementResolver resolver, String ref) throws ToolException {
        try {
            return (TAPNQuery) resolver.resolve(ref, ElementResolver.Kind.QUERY).element();
        } catch (ToolException e) {
            if (e.getMessage().contains("The queries are")) throw e;
            throw new ToolException(e.getMessage() + " " + queryChoices(doc, ids));
        }
    }

    /** "The queries are q1 "A", q2 "B"." */
    private static String queryChoices(NetDocument doc, IdSource ids) {
        List<String> names = new ArrayList<>();
        for (TAPNQuery q : doc.queries()) names.add(ids.ofQuery(q) + " \"" + q.getName() + "\"");
        return "The queries are " + (names.isEmpty() ? "none" : NetSummary.joinCapped(names, ElementResolver.MAX_CHOICES)) + ".";
    }

    public static String clearHighlights(PetriNetTab tab, NetDocument doc) {
        Highlights highlights = Highlights.existing(tab);
        int count = highlights == null ? 0 : highlights.items().size();
        if (highlights != null) highlights.clear();
        return ReadingTools.header(doc) + (count == 0 ? "There were no highlights." : "Cleared " + count + (count == 1 ? " highlight." : " highlights."));
    }
}
