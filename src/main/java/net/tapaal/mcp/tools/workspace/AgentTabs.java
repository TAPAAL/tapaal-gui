package net.tapaal.mcp.tools.workspace;

import pipe.gui.petrinet.PetriNetTab;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The new, unsaved tabs the agent's tools made: convertNet's converted copies, mergeComponents' composed nets and
 * unfoldNet's unfolded nets. Held weakly, so a closed tab is forgotten.
 */
public final class AgentTabs {
    /** Each tab made, with its {@link PetriNetTab#netChangeCount()} when it was made. */
    private static final Map<PetriNetTab, Integer> MADE = Collections.synchronizedMap(new WeakHashMap<>());

    private AgentTabs() {}

    /** Records that an agent tool made {@code tab}, as it is now (call after marking it changed). */
    public static void add(PetriNetTab tab) {
        MADE.put(tab, tab.netChangeCount());
    }

    /** Whether an agent tool made {@code tab} (an object that is not a tab is not). */
    public static boolean madeByAgent(Object tab) {
        return tab instanceof PetriNetTab t && MADE.containsKey(t);
    }

    /**
     * Whether {@code tab} was made by an agent tool and nobody has changed it since: it has no undo or redo steps, and
     * it was not marked changed again (as changes without an undo step do, such as editing a query or resizing a note).
     * The agent may close such a tab although it was never saved, which takes back what the tool did.
     */
    public static boolean isUntouched(PetriNetTab tab) {
        Integer made = MADE.get(tab);
        return made != null && made == tab.netChangeCount() && tab.getUndoManager() != null
            && tab.getUndoManager().undoableCount() == 0 && tab.getUndoManager().redoableCount() == 0;
    }
}
