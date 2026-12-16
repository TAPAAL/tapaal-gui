package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The undo and redo tools: the agent may take back only its own edits. Every undo step an {@link EditTransaction}
 * commits is remembered (weakly, by identity) with its change lines. {@code undo} undoes the selected tab's next undo
 * step only when it is such a step, so nothing the user did came after it (empty undo steps TAPAAL leaves on top are
 * skipped); {@code redo} redoes the next redo step only when it is an agent step that the undo tool undid and the undo
 * history has not changed since (a step the user undid or redid with Ctrl+Z or Ctrl+Y stays the user's decision).
 * Both refuse like edits (simulation mode, running verification, unfinished edit) and cancel a half-drawn arc.
 * Call on the EDT.
 */
public final class AgentUndo {
    public static final String GROUP = EditNet.GROUP;
    public static final String NOTHING_TO_UNDO = "There is nothing to undo.";
    public static final String NOTHING_TO_REDO = "There is nothing to redo.";

    /** An agent's undo step: its change lines, and the undo history's modification count right after the undo tool undid it (else -1). */
    private static final class Step {
        final List<String> lines;
        int undoneByAgentAt = -1;
        /**
         * The history under the step once the undo tool undid it: how many steps can be undone, and how many commands
         * the step below has. A user edit right after can go into an empty step below without counting as a
         * modification (UndoManager.newEdit keeps an empty step), and only these tell.
         */
        int undoableAfterUndo = -1;
        int commandsBelowAfterUndo = -1;

        Step(List<String> lines) {
            this.lines = lines;
        }
    }

    /** CompundCommand does not override equals, so this is by identity; dropped once the undo history forgets it. */
    private static final Map<Command, Step> STEPS = new WeakHashMap<>();

    private AgentUndo() {}

    /** Remembers {@code step} (the undo step an agent edit committed; null when it changed nothing) as the agent's. */
    static synchronized void committed(Command step, List<String> lines) {
        if (step != null) STEPS.put(step, new Step(List.copyOf(lines)));
    }

    private static synchronized Step agentStep(List<Command> commands) {
        return commands.size() == 1 ? STEPS.get(commands.get(0)) : null;
    }

    public static List<Tool> tools(Workspace ws) {
        String schema = "{\"type\": \"object\", \"properties\": {}, \"additionalProperties\": false}";
        return List.of(
            new Tool("undo", GROUP,
                "Undoes the last change of the selected net, but only when it is an edit made by an agent tool call and the "
                    + "user changed nothing after it (otherwise it refuses: the user's changes are theirs to undo with Ctrl+Z). "
                    + "Call it again to undo earlier agent edits. Answers with what was undone, then the net's problems.",
                schema, ThreadMark.EDT, args -> undo(ws.selectedTab())),
            new Tool("redo", GROUP,
                "Redoes the agent edit that undo took back last, as long as nobody changed the net since. Answers with what "
                    + "was redone, then the net's problems.",
                schema, ThreadMark.EDT, args -> redo(ws.selectedTab())));
    }

    static ToolResult undo(PetriNetTab tab) throws ToolException {
        EditTransaction.checkEditable(tab);
        UndoManager undoManager = tab.getUndoManager();
        if (undoManager.undoableCount() == 0) throw new ToolException(EditTransaction.header(tab) + NOTHING_TO_UNDO);
        // An empty step (TAPAAL started an edit that changed nothing) is no one's change: look past it
        int skipped = 0;
        while (undoManager.nextUndoStep().isEmpty() && undoManager.undoableCount() > 1) {
            tab.undo();
            skipped++;
        }
        Step step = agentStep(undoManager.nextUndoStep());
        if (step == null) {
            for (int i = 0; i < skipped; i++) tab.redo();
            throw new ToolException(EditTransaction.header(tab) + "The last change in " + tab.getTabTitle()
                + " was made by the user, not by an agent; the user can undo it with Ctrl+Z in TAPAAL if they want to.");
        }
        tab.undo();
        step.undoneByAgentAt = undoManager.editorModificationCount();
        step.undoableAfterUndo = undoManager.undoableCount();
        step.commandsBelowAfterUndo = commandsBelow(undoManager);
        return answer(tab, "Undid", step);
    }

    static ToolResult redo(PetriNetTab tab) throws ToolException {
        EditTransaction.checkEditable(tab);
        UndoManager undoManager = tab.getUndoManager();
        if (undoManager.redoableCount() == 0) throw new ToolException(EditTransaction.header(tab) + NOTHING_TO_REDO);
        Step step = agentStep(undoManager.nextRedoStep());
        if (step == null || step.undoneByAgentAt != undoManager.editorModificationCount()
            || step.undoableAfterUndo != undoManager.undoableCount() || step.commandsBelowAfterUndo != commandsBelow(undoManager)) {
            throw new ToolException(EditTransaction.header(tab) + "The next change to redo in " + tab.getTabTitle()
                + " was not undone by an agent, or the user has undone or redone changes since; the user can redo it with "
                + "Ctrl+Y in TAPAAL if they want to.");
        }
        tab.redo();
        // put back the empty steps undo looked past
        while (undoManager.redoableCount() > 0 && undoManager.nextRedoStep().isEmpty()) tab.redo();
        step.undoneByAgentAt = -1;
        return answer(tab, "Redid", step);
    }

    /** How many commands the step that undo would take next has (-1 when there is none). */
    private static int commandsBelow(UndoManager undoManager) {
        return undoManager.undoableCount() == 0 ? -1 : undoManager.nextUndoStep().size();
    }

    private static ToolResult answer(PetriNetTab tab, String verb, Step step) {
        if (tab.drawingSurface() != null) tab.drawingSurface().repaint();
        NetDocument doc = NetDocument.fromTab(tab);
        StringBuilder out = new StringBuilder(EditTransaction.header(tab));
        if (step.lines.size() == 1) {
            out.append(verb).append(": ").append(step.lines.get(0)).append('\n');
        } else {
            out.append(verb).append(':').append('\n');
            for (String line : step.lines) out.append("  ").append(line).append('\n');
        }
        out.append(ProblemCollector.render(ProblemCollector.collect(doc, IdSource.forNetwork(tab.network())), doc.components().size() > 1));
        return ToolResult.ok(out.toString());
    }
}
