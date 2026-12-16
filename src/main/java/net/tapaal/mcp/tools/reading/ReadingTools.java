package net.tapaal.mcp.tools.reading;

import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.mcp.edit.LayoutWarnings;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The phase-1 reading tools. The logic takes a {@link NetDocument} (or an {@link Workspace.EditorContext}) so it
 * runs headless; the handlers only fetch the selected tab from the {@link Workspace}. Every answer starts with
 * "Net: name", naming the tab it read.
 */
public final class ReadingTools {
    public static final String GROUP = "reading";
    public static final String NO_NET = "No net is open in TAPAAL. Open one with openNet or create one with newNet.";
    /** getContext's answer while no net is open: a state to act on, not an error. */
    static final String NO_NET_CONTEXT = "Open tabs: none. No net is open in TAPAAL yet: open an example or a file with "
        + "openNet, or create a new net with newNet (it opens in a new tab and is selected).";

    private static final String FORMAT_SCHEMA = "\"format\": {\"type\": \"string\", \"enum\": [\"summary\", \"statistics\", \"xml\"], \"default\": \"summary\","
        + " \"description\": \"summary (default): compact text with element ids. statistics: the counts of TAPAAL's Tools > Net statistics. "
        + "xml: the .tapn file text, only when you need layout or exact file content.\"}";

    private static final String COMPONENT_FORMAT_SCHEMA = "\"format\": {\"type\": \"string\", \"enum\": [\"summary\", \"layout\", \"xml\"], \"default\": \"summary\","
        + " \"description\": \"summary (default): compact text with element ids. layout: where each element is drawn (positions, "
        + "angles, bends, label offsets), for moving elements and placing bends. xml: the .tapn file text, only when you need exact file content.\"}";

    private ReadingTools() {}

    /** The reading tools; getContext reports the user's changes since the last snapshot {@code changes} took. */
    public static List<Tool> all(Workspace ws, ChangeTracker changes) {
        return List.of(
            new Tool("getContext", GROUP,
                "Tells what the user is looking at in TAPAAL: the open tabs and which one is selected, the selected net's type, "
                    + "whether it is in editor or simulation mode, the component shown on the canvas, and the elements selected on "
                    + "the canvas (ids and names), and what the user changed since your last call. Call it first, and again "
                    + "whenever the user says \"this\", \"here\" or \"the selected ...\". All tools act on the selected tab.",
                "{\"type\": \"object\", \"properties\": {}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    Workspace.EditorContext ctx;
                    try {
                        ctx = ws.context();
                    } catch (ToolException noNet) {
                        // No net open is a normal state, not a failed call: the agent's first call says what to do.
                        if (!NO_NET.equals(noNet.getMessage())) throw noNet;
                        return ToolResult.ok(NO_NET_CONTEXT + "\n" + changes.report(ws) + GuideTool.WHEN_TO_READ + "\n");
                    }
                    return ToolResult.ok(getContext(ctx, ws.ids(ctx.document()), selectedMark(ws)) + changes.report(ws) + GuideTool.WHEN_TO_READ + "\n");
                }),
            new Tool("getModel", GROUP,
                "Reads the selected net. format=summary (default) answers with the net type, components with element counts, "
                    + "shared places and transitions, constants, color types and variables, and queries, each with its id "
                    + "(like p12, t3, q1); for nets up to " + NetSummary.DETAIL_LIMIT + " places, transitions and arcs it also lists every "
                    + "component's places, transitions, arcs and notes (n4), otherwise call getComponent for them. format=statistics answers "
                    + "with what TAPAAL's Tools > Net statistics shows, for the shown component, the active components and all "
                    + "components: numbers of places, transitions, arcs by kind, tokens, untimed arcs, shared elements, whether the net "
                    + "is untimed, weighted, a game, colored or stochastic, and the orphan places and transitions (without arcs; "
                    + "editNet removeOrphans removes them). format=xml answers with "
                    + "the whole .tapn file as TAPAAL saves it (large; includes layout).",
                "{\"type\": \"object\", \"properties\": {" + FORMAT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    if ("statistics".equals(format(args))) {
                        Workspace.EditorContext ctx = ws.context();
                        return ToolResult.ok(statistics(ctx.document(), ctx.shownComponent()));
                    }
                    NetDocument doc = ws.selected();
                    return ToolResult.ok(getModel(doc, ws.ids(doc), format(args)));
                }),
            new Tool("getComponent", GROUP,
                "Reads one component of the selected net. format=summary (default) lists its places (marking, invariant, "
                    + "color type), transitions (urgency, guard, ...), arcs (kind, source -> target, interval, weight, "
                    + "expression) and annotation notes (text boxes on the canvas, text shortened), each with its id. format=layout lists, one "
                    + "line per element, where it is drawn: positions (x, y) of places and transitions, angles, hidden names and moved "
                    + "labels, arc bends, and notes, then \"Layout problems now:\" with every problem of the drawing as it is "
                    + "(labels over arcs, elements or other labels, labels touching or crossing their own arc or element or far from it, "
                    + "anything off the canvas, notes over elements; up to 40 and a count), or none; editing answers report only what "
                    + "the edit laid out. format=xml answers with the component's <net> element from the .tapn "
                    + "file; shared place and transition declarations are in getModel's xml.",
                "{\"type\": \"object\", \"properties\": {\"component\": {\"type\": \"string\", "
                    + "\"description\": \"Component id (like c1) or name.\"}, " + COMPONENT_FORMAT_SCHEMA + "}, "
                    + "\"required\": [\"component\"], \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    NetDocument doc = ws.selected();
                    return ToolResult.ok(getComponent(doc, ws.ids(doc), (String) args.get("component"), format(args)));
                }),
            new Tool("checkSyntax", GROUP,
                "Checks the selected net the way TAPAAL does: names, constant references, urgent-transition and shared-element "
                    + "rules, colored guards and arc expressions, and every query (parses, uses existing places, transitions "
                    + "and colors, is supported by an engine). Answers \"No problems.\" or one line per problem with its "
                    + "severity and the element's id. Use it after changing the net and before verifying.",
                "{\"type\": \"object\", \"properties\": {}, \"additionalProperties\": false}",
                ThreadMark.EDT,
                args -> {
                    NetDocument doc = ws.selected();
                    return ToolResult.ok(checkSyntax(doc, ws.ids(doc)));
                })
        );
    }

    private static String format(Map<String, Object> args) {
        Object format = args == null ? null : args.get("format");
        return format == null ? "summary" : format.toString();
    }

    public static String header(NetDocument doc) {
        return "Net: " + doc.name() + "\n";
    }

    /** How a tab list marks the tab the tools act on: " (selected)", or in a chat conversation " (this conversation's net)". */
    public static String selectedMark(Workspace ws) throws ToolException {
        return ws.ownTab() != null ? " (this conversation's net)" : " (selected)";
    }

    public static String getContext(Workspace.EditorContext ctx, IdSource ids) {
        return getContext(ctx, ids, " (selected)");
    }

    public static String getContext(Workspace.EditorContext ctx, IdSource ids, String mark) {
        NetDocument doc = ctx.document();
        StringBuilder out = new StringBuilder(header(doc));
        List<String> tabs = new ArrayList<>();
        for (int i = 0; i < ctx.tabNames().size(); i++) {
            tabs.add(ctx.tabNames().get(i) + (i == ctx.selectedIndex() ? mark : ""));
        }
        out.append("Open tabs: ").append(String.join(", ", tabs)).append('\n');
        out.append("Type: ").append(NetSummary.netType(doc.lens())).append('\n');
        out.append("Mode: ").append(doc.inSimulation() ? "simulation" : "editor").append('\n');
        if (ctx.shownComponent() != null) {
            out.append("Shown component: ").append(ids.of(ctx.shownComponent())).append(' ').append(ctx.shownComponent().name()).append('\n');
        }
        List<String> selection = new ArrayList<>();
        for (Object element : ctx.selection()) selection.add(describe(element, ids));
        out.append("Selection: ").append(selection.isEmpty() ? "none" : NetSummary.joinCapped(selection, ElementResolver.MAX_CHOICES)).append('\n');
        return out.toString();
    }

    /** "p3 Start", "t5 T0", "a8 (Start -> T0)". */
    public static String describe(Object element, IdSource ids) {
        String uid = ids.of(element);
        if (element instanceof TimedPlace p) return uid + " " + p.name();
        if (element instanceof TimedTransition t) return uid + " " + t.name();
        if (element instanceof SharedTransition t) return uid + " " + t.name();
        if (element instanceof TimedArcPetriNet c) return uid + " " + c.name();
        if (element instanceof TransportArc a) return uid + " (" + a.source().name() + " -> " + a.transition().name() + " -> " + a.destination().name() + ")";
        if (element instanceof TimedInputArc a) return uid + " (" + a.source().name() + " -> " + a.destination().name() + ")";
        if (element instanceof TimedOutputArc a) return uid + " (" + a.source().name() + " -> " + a.destination().name() + ")";
        if (element instanceof AnnotationNote n) return uid + " \"" + NetSummary.noteText(n.getText()) + "\"";
        return uid;
    }

    public static String getModel(NetDocument doc, IdSource ids, String format) throws ToolException {
        if ("xml".equals(format)) {
            try {
                return header(doc) + doc.toXml();
            } catch (Exception e) {
                throw new ToolException(header(doc) + "TAPAAL could not write the net as XML: " + e.getMessage());
            }
        }
        return header(doc) + NetSummary.model(doc, ids);
    }

    /**
     * What TAPAAL's Tools > Net statistics dialog shows (TimedArcPetriNet.getStatistics, for the shown component, the active
     * components and all components), one line per row; "-" where the dialog leaves a cell empty.
     */
    public static String statistics(NetDocument doc, TimedArcPetriNet shown) {
        TimedArcPetriNet component = shown != null ? shown : doc.components().get(0);
        StringBuilder out = new StringBuilder(header(doc));
        out.append("Net statistics (shown component ").append(component.name()).append(" | active components | all components):\n");
        for (Object[] row : component.getStatistics()) {
            List<String> cells = new ArrayList<>();
            for (int i = 1; i < row.length; i++) cells.add(row[i] == null ? "-" : row[i].toString());
            out.append(row[0].toString().strip()).append(' ').append(String.join(" | ", cells)).append('\n');
        }
        return out.toString();
    }

    public static String getComponent(NetDocument doc, IdSource ids, String component, String format) throws ToolException {
        TimedArcPetriNet c;
        try {
            c = new ElementResolver(doc, ids).resolveComponent(component);
        } catch (ToolException e) {
            throw new ToolException(header(doc) + e.getMessage());
        }
        if ("xml".equals(format)) {
            try {
                return header(doc) + doc.componentXml(c) + "\n";
            } catch (Exception e) {
                throw new ToolException(header(doc) + "TAPAAL could not write the component as XML: " + e.getMessage());
            }
        }
        if ("layout".equals(format)) return header(doc) + NetSummary.layout(doc, ids, c) + LayoutWarnings.problemsNow(doc, c, ids);
        return header(doc) + NetSummary.component(doc, ids, c);
    }

    public static String checkSyntax(NetDocument doc, IdSource ids) {
        return header(doc) + ProblemCollector.render(ProblemCollector.collect(doc, ids), doc.components().size() > 1);
    }
}
