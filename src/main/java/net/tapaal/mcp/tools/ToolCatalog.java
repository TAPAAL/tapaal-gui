package net.tapaal.mcp.tools;

import net.tapaal.mcp.edit.AgentUndo;
import net.tapaal.mcp.edit.EditNet;
import net.tapaal.mcp.edit.EditQueries;
import net.tapaal.mcp.edit.ImportQueries;
import net.tapaal.mcp.edit.QueryOptionsTools;
import net.tapaal.mcp.edit.ReplaceText;
import net.tapaal.mcp.explain.AskUser;
import net.tapaal.mcp.explain.HighlightTools;
import net.tapaal.mcp.explain.Highlights;
import net.tapaal.mcp.explain.ViewTool;
import net.tapaal.mcp.simulate.SimulatingTools;
import net.tapaal.mcp.simulate.TraceFiles;
import net.tapaal.mcp.tools.editing.LayoutAndReplaceTools;
import net.tapaal.mcp.tools.reading.ChangeTracker;
import net.tapaal.mcp.tools.reading.ExportTool;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import net.tapaal.mcp.tools.reading.GuideTool;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.tools.verifying.GetTraceTool;
import net.tapaal.mcp.tools.workspace.WorkspaceTools;
import net.tapaal.mcp.verify.BatchVerifying;
import net.tapaal.mcp.verify.TraceSource;
import net.tapaal.mcp.verify.VerificationRunner;
import net.tapaal.mcp.verify.VerifyingTools;

import java.util.function.Supplier;

/** Every tool the TAPAAL MCP server offers, and the instructions sent to the agent at initialization. */
public final class ToolCatalog {
    private ToolCatalog() {}

    public static ToolRegistry build() {
        return build(new GuiWorkspace());
    }

    /** The catalog with getTrace reading the outcomes of the verifying tools' runs. */
    public static ToolRegistry build(Workspace workspace) {
        VerificationRunner runner = new VerificationRunner(workspace);
        return build(workspace, () -> runner);
    }

    /** @param traces where getTrace finds verification outcomes; supplying null means no query has been verified */
    public static ToolRegistry build(Workspace workspace, Supplier<TraceSource> traces) {
        ToolRegistry registry = new ToolRegistry();
        ChangeTracker changes = new ChangeTracker();
        // Around every call the highlights' notes follow the net (an element deleted or renamed).
        registry.setBeforeCall(() -> {
            changes.collect(workspace);
            Highlights.itemsMayHaveChanged(workspace);
        });
        registry.setAfterCall(() -> {
            changes.snapshot(workspace);
            Highlights.itemsMayHaveChanged(workspace);
        });
        java.util.function.Consumer<Tool> add = tool -> registry.register(onScreen(workspace, tool));
        for (Tool tool : ReadingTools.all(workspace, changes)) add.accept(tool);
        add.accept(ExportTool.tool(workspace));
        add.accept(GuideTool.tool());
        for (Tool tool : WorkspaceTools.all(workspace)) add.accept(tool);
        add.accept(EditNet.tool(workspace));
        for (Tool tool : LayoutAndReplaceTools.all(workspace)) add.accept(tool);
        add.accept(EditQueries.tool(workspace));
        add.accept(ImportQueries.tool(workspace));
        add.accept(ReplaceText.tool(workspace));
        for (Tool tool : AgentUndo.tools(workspace)) add.accept(tool);
        VerificationRunner verifier = new VerificationRunner(workspace);
        for (Tool tool : VerifyingTools.all(workspace, verifier)) add.accept(tool);
        add.accept(BatchVerifying.tool(verifier));
        add.accept(GetTraceTool.tool(workspace, traces));
        for (Tool tool : QueryOptionsTools.all(workspace)) add.accept(tool);
        for (Tool tool : SimulatingTools.all(workspace, traces)) add.accept(tool);
        for (Tool tool : TraceFiles.all(workspace, traces)) add.accept(tool);
        for (Tool tool : HighlightTools.all(workspace)) add.accept(tool);
        add.accept(ViewTool.tool(workspace));
        add.accept(AskUser.tool());
        return registry;
    }

    /**
     * The tools that change the window and not only the net: the simulator (TAPAAL's simulation mode is the window's),
     * the view, and the tools that open a net in a new tab, which is then selected. A chat conversation uses them only
     * while its net is shown
     * ({@link Workspace#requireShown}), so that one answering in the background never takes the user's view.
     */
    public static final java.util.Set<String> NEED_THE_NET_SHOWN = java.util.Set.of("startSimulation", "stopSimulation", "fire",
        "delay", "randomSteps", "goToStep", "importTrace", "setView", "openNet", "newNet", "convertNet", "mergeComponents", "unfoldNet");

    /**
     * The tools that only read: they change neither the net nor the window, so they run while TAPAAL shows a modal
     * dialog (which applies its changes only on OK); every other tool waits for the dialog to close (McpServer).
     */
    public static final java.util.Set<String> READS_ONLY = java.util.Set.of("getContext", "getModel", "getComponent",
        "checkSyntax", "exportNet", "getGuide", "getQueryOptions", "getTrace", "getVerificationResults", "getSimulationState",
        "exportTrace", "askUser");

    /**
     * The tools that change something, but only inside TAPAAL: the open net (every change is an undo step for the user), the
     * window (tabs, view, highlights, simulation mode) or an engine run. None is destructive: no tool writes a file or
     * saves, and closeTab refuses a tab with unsaved changes. None is open-world: they reach no network and no service, only
     * TAPAAL and the engines it starts as local processes (verifyQueries, checkBoundedness, analyzeWorkflow, unfoldNet,
     * batchVerify). openNet (with a path), importQueries, importTrace and batchVerify read local files the user points to;
     * that is the user's own environment, not an open world.
     */
    public static final java.util.Set<String> CHANGE_ONLY_TAPAAL = java.util.Set.of("editNet", "editQueries", "replaceText",
        "replaceComponent", "replaceModel", "improveLayout", "setQueryOptions", "importQueries", "undo", "redo", "verifyQueries",
        "stopVerification", "unfoldNet", "checkBoundedness", "analyzeWorkflow", "batchVerify", "startSimulation",
        "stopSimulation", "fire", "delay", "randomSteps", "goToStep", "importTrace", "highlight", "clearHighlights", "setView",
        "openNet", "newNet", "selectTab", "closeTab", "convertNet", "mergeComponents");

    /** Of {@link #CHANGE_ONLY_TAPAAL}, the tools where a second call with the same arguments changes nothing more. */
    static final java.util.Set<String> IDEMPOTENT = java.util.Set.of("clearHighlights", "setView", "selectTab", "stopSimulation");

    /**
     * The MCP tool annotations of {@code name} for tools/list: {@link #READS_ONLY} tools read only (askUser shows a
     * question and changes nothing), {@link #CHANGE_ONLY_TAPAAL} tools neither destroy nor reach an open world. Clients
     * such as Codex review every call of a tool without them as possibly destructive. Null for a tool in neither set.
     */
    public static java.util.Map<String, Object> annotations(String name) {
        java.util.Map<String, Object> a = new java.util.LinkedHashMap<>();
        if (READS_ONLY.contains(name)) {
            a.put("readOnlyHint", true);
        } else if (CHANGE_ONLY_TAPAAL.contains(name)) {
            a.put("readOnlyHint", false);
            a.put("destructiveHint", false);
            if (IDEMPOTENT.contains(name)) a.put("idempotentHint", true);
        } else {
            return null;
        }
        a.put("openWorldHint", false);
        return a;
    }

    /** {@code tool}, refused first when it is one of {@link #NEED_THE_NET_SHOWN} and its net is not shown. */
    private static Tool onScreen(Workspace workspace, Tool tool) {
        if (!NEED_THE_NET_SHOWN.contains(tool.name())) return tool;
        ToolHandler handler = tool.handler();
        ToolHandler checked = tool.mark() == ThreadMark.EDT
            ? args -> {
                workspace.requireShown(tool.name());
                return handler.call(args);
            }
            : args -> {
                // without the change-tracking hooks: the tool's own EDT parts run them
                OnEdt.callStep(() -> {
                    workspace.requireShown(tool.name());
                    return null;
                });
                return handler.call(args);
            };
        return new Tool(tool.name(), tool.group(), tool.description(), tool.inputSchemaJson(), tool.mark(), checked);
    }

    public static String instructions() {
        return "These tools read and edit the Petri net the user has open in TAPAAL; they always act on the selected tab "
            + "(in TAPAAL's chat panel each net tab has its own conversation: you act only on your conversation's net, also while "
            + "the user looks at another tab; a net you open, create, convert, merge or unfold opens in a new tab that is shown "
            + "with a conversation of its own, while you keep working on yours; you cannot select or close tabs), "
            + "and every answer starts with the name of the net it acted on. Start with getContext, and call it again "
            + "whenever the user says \"this\", \"here\" or \"the selected ...\", or may have changed things: it also "
            + "reports what the user changed since your last call. To work on another net, open a shipped example or a file "
            + "with openNet, or start an empty one with newNet; both open a new tab and select it. selectTab switches to another "
            + "open tab, closeTab closes a tab without unsaved changes, convertNet opens a copy of the net converted to another "
            + "type (untimed, colored, ...) in a new tab, mergeComponents opens the composed net of all active components in a "
            + "new tab, and unfoldNet unfolds a colored net into an equivalent uncolored one in a new tab. You cannot save or write files: saving is the "
            + "user's, so when work should be kept, ask the user to save; exportNet gives TAPAAL's TikZ, PNML and query XML "
            + "exports as text, which the user can save; importQueries adds queries in the MCC XML format (as text, or from a file "
            + "it only reads). Elements are named by ids such as p12 (place), "
            + "t3 (transition), s2 (shared transition), a7 (arc), c1 (component) and q1 (query), shown in every output; "
            + "an id stays the same while the net is open and, once the net is saved, across sessions. Names also work "
            + "where they are unique, and Component.Name works always. The ids are for the tools: TAPAAL does not show them, so when you write to the "
            + "user, name elements by the names shown on the canvas (Component.Name where a name is in several components), "
            + "not by ids. Argument names differ between tools, so call a tool with the names its own schema gives (load the "
            + "schema first if you have not seen it): editNet's operations name an element with target, getComponent takes "
            + "component (an id like c1 or a name). Change the net with editNet and put many operations "
            + "in one call: it is all or none and one undo step for the user (Ctrl+Z), and a new element can get an \"as\" "
            + "name that later operations in the same call use. The undo and redo tools take back only your own last edits; "
            + "the user's own changes are theirs to undo. Every editing answer ends with the problems the net has "
            + "afterwards; fix them. To verify, choose options with getQueryOptions/setQueryOptions, run verifyQueries, fetch "
            + "longer runs with getVerificationResults and read traces with getTrace; checkBoundedness tells whether a "
            + "query's extra tokens are enough for an exact answer; analyzeWorkflow checks a workflow net for soundness, "
            + "strong soundness and its minimum and maximum duration, as TAPAAL's workflow analysis does; a run verifies the "
            + "net as it was when it "
            + "started, and edits are refused while it runs; batchVerify verifies the queries of model files as TAPAAL's batch "
            + "processing does. To show the user how the net behaves, drive TAPAAL's simulator: start with startSimulation (optionally "
            + "loading a verified query's trace; a colored net's trace made on the unfolded net (query option traceNet unfolded) opens "
            + "in a new tab with the unfolded net, as TAPAAL does, while traceNet original plays it in the colored net itself), then fire, delay, randomSteps and goToStep while the user watches, and "
            + "stopSimulation; exportTrace gives a trace in TAPAAL's trace file format as text, and importTrace loads one (entering simulation mode itself when needed). Edits and verification are refused while simulating. " + SimulatingTools.STOP_RULE + " "
            + "When you explain the net, point at what you talk about with highlight (numbered badges with notes on elements, "
            + "queries and passages of query text) instead of only naming it in text, and use setView to zoom, fit the net to "
            + "the window or bring an element into view. When the user must choose before you go on (one of a few ways to change "
            + "the net, which query to verify, ...), ask with askUser, which shows the choices as buttons in TAPAAL's chat panel, "
            + "and then end your turn without writing any text (the user sees the question; do not repeat it): the answer "
            + "comes as the user's next message. When you build or lay out a net, draw it as TAPAAL users do: "
            + "the flow in one direction, every element on the 15-pixel grid, and every name label where it overlaps no arc "
            + "and no other element (check with getComponent format layout). Split a net that is too large for one screen, or made of "
            + "logically different parts, into several components connected by shared places and/or shared transitions "
            + "(share). Before you build a net or change its layout, read getGuide topic=layout. Before you model timing (ages, "
            + "intervals, invariants, urgency), read getGuide topic=time. Before you write or verify queries, read getGuide topic=queries. Before you build or change a colored net, read getGuide topic=colors. When the user asks why something happens or does not happen in the net, what is wrong with it, or what a net, a result or a trace means, first read getGuide topic=debugging, before any other tool. Editing answers end with layout warnings where a label "
            + "(a name, or an arc's weight, interval or expression) or an element is outside the canvas (left of or above its "
            + "edge, so not shown), a label overlaps an arc, an element or another label, or an annotation note is partly "
            + "outside the canvas or covers an element or a name label; fix them. improveLayout gives a first arrangement to refine. While TAPAAL shows a dialog (the user may be "
            + "choosing a file), tools that change something wait until it closes, for up to a minute; reading tools answer at once. "
            + "Never edit a .tapn file on disk while the net is open in TAPAAL: the user would not "
            + "see it and a save from TAPAAL would overwrite it. Use the tools, or ask the user.";
    }
}
