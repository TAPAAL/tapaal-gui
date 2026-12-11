package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.model.GuiModelManager;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * One agent edit of one tab: all or none, one undo step, and an answer that ends with the problems the net has afterwards.
 * Every editing tool (editNet, editQueries, replaceText, improveLayout, replaceModel, replaceComponent) runs its changes
 * through {@link #run}. Call on the EDT.
 *
 * <p>Answer format (the tool result text):
 * <pre>
 * Net: &lt;tab title&gt;
 * &lt;one line per {@link #changed} call, in order&gt;
 * Added: Buffer → p40, Move → t41          (only when {@link #added} was called; "as" name or element name → uid)
 * Problems (2):                            (or "No problems.", rendered by ProblemCollector)
 *   error t5 Send: ...
 * Layout warnings (1; ...):                (only for what the edit laid out; see LayoutWarnings)
 *   Label of Flush (t4) is above the canvas edge and not visible: ...
 * </pre>
 * When the body throws, nothing of the edit remains (model and undo history are as before) and the tool result is an
 * error whose text is the "Net:" line, then the exception's message prefixed by "Nothing was changed: ".
 * The committed undo step is remembered with its change lines, so the undo tool can take back agent edits only.
 */
public final class EditTransaction {
    public static final String IN_SIMULATION_BY_AGENT = "The net is in simulation mode, which you started: call stopSimulation first (it discards the run).";
    public static final String IN_SIMULATION_BY_USER = "The net is in simulation mode, which the user started: ask the user whether to stop the simulation; stopping discards the run.";

    /** Why the tab, in simulation mode, refuses edits and verification: who started the simulation decides who stops it. */
    public static String inSimulation(PetriNetTab tab) {
        return tab.simulationStartedByAgent() ? IN_SIMULATION_BY_AGENT : IN_SIMULATION_BY_USER;
    }
    public static final String VERIFYING = "An agent verification run is going on in this net; wait for it with getVerificationResults, "
        + "or stop it with stopVerification, before editing.";
    public static final String UNFINISHED_EDIT = "TAPAAL has an unfinished edit of this net; finish or cancel it in TAPAAL and try again.";

    private static volatile Predicate<PetriNetTab> verificationRunning = tab -> false;

    /** The work of one edit. Make changes through the GuiModelManager of {@link #tab()} or by executing commands and passing them to {@link #record}. */
    @FunctionalInterface
    public interface Body {
        void run(EditTransaction tx) throws ToolException;
    }

    private final PetriNetTab tab;
    private final List<String> lines = new ArrayList<>();
    private final List<String> added = new ArrayList<>();
    /** The drawing of each component before the edit, to tell which ones it laid out. */
    private LayoutWarnings.Layouts layoutBefore;

    private EditTransaction(PetriNetTab tab) {
        this.tab = tab;
    }

    /** Sets how to tell whether a verification is running on a tab (the verifying tools set it); by default none is. */
    public static void setVerificationRunningCheck(Predicate<PetriNetTab> check) {
        verificationRunning = check == null ? tab -> false : check;
    }

    /**
     * Runs {@code body} as one undo step on {@code tab}.
     * Refuses (ToolException, nothing run) when the tab is in simulation mode ({@link #inSimulation}) or a verification
     * is running on it ({@link #VERIFYING}); see {@link #checkEditable}.
     */
    public static ToolResult run(PetriNetTab tab, Body body) throws ToolException {
        checkEditable(tab);
        GuiModelManager manager = tab.guiModelManager;
        Template shown = tab.currentTemplate();
        EditTransaction tx = new EditTransaction(tab);
        manager.startTransaction();
        boolean done = false;
        try {
            tx.layoutBefore = LayoutWarnings.keys(tab);
            body.run(tx);
            AgentUndo.committed(manager.commit(), tx.lines);
            done = true;
        } catch (ToolException e) {
            return ToolResult.error(header(tab) + "Nothing was changed: " + e.getMessage());
        } catch (RuntimeException e) {
            System.err.println("The agent edit of " + tab.getTabTitle() + " failed:");
            e.printStackTrace();
            return ToolResult.error(header(tab) + "Nothing was changed: TAPAAL failed while making the edit (" + oneLine(e) + ").");
        } finally {
            if (!done) abort(tab, shown);
        }
        try {
            tab.network().buildConstraints();
            if (tab.drawingSurface() != null) tab.drawingSurface().repaint();
            return ToolResult.ok(tx.answer());
        } catch (RuntimeException e) {
            // the edit is committed; an error here would make the agent apply it again
            System.err.println("Writing the answer to the agent edit of " + tab.getTabTitle() + " failed:");
            e.printStackTrace();
            StringBuilder out = new StringBuilder(ReadingTools.header(NetDocument.fromTab(tab)));
            for (String line : tx.lines) out.append(line).append('\n');
            return ToolResult.ok(out.append("Done.\n").toString());
        }
    }

    /**
     * Refuses an agent change of {@code tab} (ToolException with the "Net:" line) in simulation mode, while a
     * verification runs on it, or during an unfinished edit of the user; otherwise cancels the user's half-drawn arc,
     * which would otherwise connect to elements the change may remove or replace. It is cancelled even when the change
     * is then refused and nothing else changes: the user draws it again.
     */
    static void checkEditable(PetriNetTab tab) throws ToolException {
        if (tab.isInAnimationMode()) throw new ToolException(header(tab) + inSimulation(tab));
        if (verificationRunning.test(tab)) throw new ToolException(header(tab) + VERIFYING);
        if (tab.guiModelManager.inTransaction()) throw new ToolException(header(tab) + UNFINISHED_EDIT);
        tab.cancelPendingGesture();
    }

    /** The "Net: name" line that starts every answer about {@code tab}. */
    static String header(PetriNetTab tab) {
        return ReadingTools.header(NetDocument.fromTab(tab));
    }

    /** Undoes the open transaction and shows the component that was shown before it. */
    private static void abort(PetriNetTab tab, Template shown) {
        try {
            tab.guiModelManager.abort();
        } catch (RuntimeException e) {
            System.err.println("Undoing a failed agent edit failed too:");
            e.printStackTrace();
        }
        try {
            Template now = tab.currentTemplate();
            if (shown == null || now != null && now.model() == shown.model()) return;
            for (Template t : tab.allTemplates()) {
                if (t.model() == shown.model()) {
                    tab.selectTemplate(t);
                    tab.getTemplateExplorer().openSelectedTemplate();
                }
            }
        } catch (RuntimeException e) {
            System.err.println("Showing the component shown before a failed agent edit failed:");
            e.printStackTrace();
        }
    }

    private static String oneLine(Throwable e) {
        String message = e.getMessage();
        String text = e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline);
    }

    private String answer() {
        NetDocument doc = document();
        StringBuilder out = new StringBuilder(ReadingTools.header(doc));
        for (String line : lines) out.append(line).append('\n');
        if (lines.isEmpty()) out.append("Nothing needed changing.\n");
        if (!added.isEmpty()) out.append("Added: ").append(String.join(", ", added)).append('\n');
        out.append(ProblemCollector.render(ProblemCollector.collect(doc, ids()), doc.components().size() > 1));
        out.append(LayoutWarnings.render(LayoutWarnings.collect(tab, layoutBefore)));
        out.append(LayoutWarnings.remaining(tab, layoutBefore));
        return out.toString();
    }

    public PetriNetTab tab() { return tab; }

    /** The document as it is now (reflects changes made so far in this transaction). */
    public NetDocument document() { return NetDocument.fromTab(tab); }

    public IdSource ids() { return IdSource.forNetwork(tab.network()); }

    /** Adds a command that has already been executed (redo() called) to this edit's undo step. */
    public void record(Command executed) { tab.guiModelManager.addToTransaction(executed); }

    /**
     * Executes {@code command} (redo()) as part of this edit's undo step. It is recorded first, so a command that throws
     * halfway through redo() is undone with the rest when the edit is aborted.
     */
    public void execute(Command command) {
        record(command);
        command.redo();
    }

    /** A line for the answer describing one change, e.g. "Deleted place p7 Buf and its 2 arcs." */
    public void changed(String line) { lines.add(line); }

    /** Reports a new element in the "Added:" line, under {@code label} (the "as" name if given, else the element's name). */
    public void added(String label, Object element) { added.add(label + " \u2192 " + ids().of(element)); }
}
