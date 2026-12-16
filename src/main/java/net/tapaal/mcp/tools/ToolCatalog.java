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
import net.tapaal.mcp.tools.reading.PdfTool;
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
        add.accept(PdfTool.tool());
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
        "checkSyntax", "exportNet", "getGuide", "readPdf", "getQueryOptions", "getTrace", "getVerificationResults", "getSimulationState",
        "exportTrace", "askUser");

    /**
     * The tools that change something, but only inside TAPAAL: the open net (every change is an undo step for the user), the
     * window (tabs, view, highlights, simulation mode) or an engine run. None is destructive: no tool writes a file or
     * saves, and closeTab refuses a tab with unsaved changes. None is open-world: they reach no network and no service, only
     * TAPAAL and the engines it starts as local processes (verifyQueries, checkBoundedness, analyzeWorkflow, unfoldNet,
     * batchVerify). openNet (with a path), importQueries, importTrace and batchVerify read local files the user points to,
     * as readPdf (which changes nothing) reads those the agent downloaded; that is the user's own environment, not an open world.
     */
    public static final java.util.Set<String> CHANGE_ONLY_TAPAAL = java.util.Set.of("editNet", "editQueries", "replaceText",
        "replaceComponent", "replaceModel", "improveLayout", "setQueryOptions", "importQueries", "undo", "redo", "verifyQueries",
        "stopVerification", "unfoldNet", "checkBoundedness", "analyzeWorkflow", "batchVerify", "startSimulation",
        "stopSimulation", "fire", "delay", "randomSteps", "goToStep", "importTrace", "highlight", "clearHighlights", "setView",
        "openNet", "newNet", "selectTab", "closeTab", "convertNet", "mergeComponents", "handOver");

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

    /**
     * Claude Code keeps only about the first 4,000 characters of a server's instructions and drops the rest without a
     * word (a trial agent's copy ended after the highlight sentence of a 6,108-character text). So they stay under
     * {@link #MAX_INSTRUCTIONS}, with what no tool description says first; details belong in the tools' descriptions.
     */
    public static final int MAX_INSTRUCTIONS = 3500;

    public static String instructions() {
        return "These tools read and edit the Petri net the user has open in TAPAAL, always in the selected tab (in TAPAAL's "
            + "chat panel: your conversation's net); every answer starts with the net's name. Start with getContext, and "
            + "call it again when the user says \"this\" or \"here\" or may have changed things: it reports what the user "
            + "changed since your last call. "
            + GuideTool.WHEN_TO_READ + " "
            + "When a PDF you fetch is only saved as a file, read it with readPdf. "
            + "Never edit a .tapn file on disk while the net is open in TAPAAL: the user would not see it and a save from "
            + "TAPAAL would overwrite it. You cannot save or write files: when work should be kept, ask the user to save. "
            + "Ids such as p12, t3, s2, a7, c1 and q1 name elements in every output and stay the same while the net is open; "
            + "names work where unique, Component.Name always. TAPAAL does not show ids: write to the user with the names on "
            + "the canvas. Argument names differ between tools: use each tool's own schema. Change the net with editNet, "
            + "many operations in one call (all or none, one undo step for the user), and fix the problems and layout "
            + "warnings its answer ends with; undo and redo take back only your own edits. Draw nets as TAPAAL users do: "
            + "the flow in one direction, every element on the 15-pixel grid, every name label where it overlaps no arc and "
            + "no other element (getComponent format layout; improveLayout for a first arrangement). Split a net too large "
            + "for one screen, or made of logically different parts, into several components connected by shared places "
            + "and/or shared transitions (share). When you explain, point at things with highlight (numbered badges with "
            + "notes) and setView, and show behavior in TAPAAL's simulator (startSimulation, fire, goToStep; importTrace and "
            + "exportTrace for trace text). When the user must choose before you go on, ask with askUser (buttons in "
            + "TAPAAL's chat panel) and then end your turn without writing any text: the answer comes as the user's next "
            + "message. Verify with verifyQueries (options with getQueryOptions and setQueryOptions, traces with getTrace, "
            + "enough extra tokens with checkBoundedness, workflow soundness with analyzeWorkflow). openNet, newNet, "
            + "convertNet, mergeComponents and unfoldNet open a net in a new tab. While TAPAAL shows a dialog, tools that "
            + "change something wait until it closes.";
    }
}
