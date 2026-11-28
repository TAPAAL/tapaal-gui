package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;

/**
 * One agent edit of one tab: all or none, one undo step, and an answer that ends with the problems the net has afterwards.
 * Every editing tool (editNet, editQueries, replaceText, improveLayout, replaceModel, replaceComponent) runs its changes
 * through {@link #run}. Contract for phase 2; implemented by the edit-core task. Call on the EDT.
 *
 * <p>Answer format (the tool result text):
 * <pre>
 * Net: &lt;tab title&gt;
 * &lt;one line per {@link #changed} call, in order&gt;
 * Added: Buffer → p40, Move → t41          (only when {@link #added} was called; "as" name or element name → uid)
 * Problems (2):                            (or "No problems.", rendered by ProblemCollector)
 *   error t5 Send: ...
 * </pre>
 * When the body throws, nothing of the edit remains (model and undo history are as before) and the tool result is an
 * error whose text is the exception's message, prefixed by "Nothing was changed: ".
 */
public final class EditTransaction {

    /** The work of one edit. Make changes through the GuiModelManager of {@link #tab()} or by executing commands and passing them to {@link #record}. */
    @FunctionalInterface
    public interface Body {
        void run(EditTransaction tx) throws ToolException;
    }

    private EditTransaction() {}

    /**
     * Runs {@code body} as one undo step on {@code tab}.
     * Refuses (ToolException, nothing run) when the tab is in simulation mode ("The net is in simulation mode; stop the
     * simulation (stopSimulation, or the user leaves it) before editing.") or a verification is running on it.
     */
    public static ToolResult run(PetriNetTab tab, Body body) throws ToolException {
        throw new UnsupportedOperationException("implemented by the edit-core task");
    }

    public PetriNetTab tab() { throw new UnsupportedOperationException(); }

    /** The document as it is now (reflects changes made so far in this transaction). */
    public NetDocument document() { throw new UnsupportedOperationException(); }

    public IdSource ids() { throw new UnsupportedOperationException(); }

    /** Adds a command that has already been executed (redo() called) to this edit's undo step. */
    public void record(Command executed) { throw new UnsupportedOperationException(); }

    /** A line for the answer describing one change, e.g. "Deleted place p7 Buf and its 2 arcs." */
    public void changed(String line) { throw new UnsupportedOperationException(); }

    /** Reports a new element in the "Added:" line, under {@code label} (the "as" name if given, else the element's name). */
    public void added(String label, Object element) { throw new UnsupportedOperationException(); }
}
