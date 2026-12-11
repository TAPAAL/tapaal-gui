package net.tapaal.mcp.tools.reading;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;

import java.util.List;

/** What the tools need from TAPAAL. Production: {@link GuiWorkspace}; tests: a fake over loaded files. Call on the EDT. */
public interface Workspace {
    /** The document of the selected tab; throws {@link ReadingTools#NO_NET} when no tab is open. */
    NetDocument selected() throws ToolException;

    /**
     * The selected tab itself, for the editing tools; throws {@link ReadingTools#NO_NET} when no tab is open.
     * Workspaces without real tabs (reading-only fakes) keep the default.
     */
    default PetriNetTab selectedTab() throws ToolException {
        throw new ToolException(ReadingTools.NO_NET);
    }

    /**
     * Refuses {@code tool} when the net it would act on is not the one shown: a chat conversation's net while the user
     * looks at another one. For the tools that change the window and not only the net (simulation, the view, opening,
     * selecting and closing tabs). Workspaces that show what they act on keep the default (never refused).
     */
    default void requireShown(String tool) throws ToolException {
    }

    /**
     * The net of the chat conversation whose call runs, when it has one: its tools act only on it, the tabs they open get
     * conversations of their own and are not selected, and it cannot select or close tabs. Null otherwise (the terminal
     * agent, external clients, the chat while no net is open, and workspaces without a chat). Asking may give the chat's
     * conversation of no net its net: the first open net that has no conversation and holds no saved one.
     *
     * @throws ToolException when that conversation's net was closed
     */
    default PetriNetTab ownTab() throws ToolException {
        return null;
    }

    /** The uids of a document's elements. */
    IdSource ids(NetDocument doc);

    /** The editor state around the selected tab; throws {@link ReadingTools#NO_NET} when no tab is open. */
    EditorContext context() throws ToolException;

    /**
     * Every open tab in tab order, with an object that stays the same for the tab while it is open, for tracking the
     * user's changes. The default gives only the selected tab, keyed by its network; none when no tab is open.
     */
    default List<OpenTab> openTabs() {
        try {
            NetDocument doc = selected();
            return List.of(new OpenTab(doc.network(), doc, true));
        } catch (ToolException e) {
            return List.of();
        }
    }

    /** Every open tab in tab order, for openNet and newNet. Workspaces without real tabs keep the default (none). */
    default List<PetriNetTab> allTabs() {
        return List.of();
    }

    /**
     * Adds a new tab and selects it, as TAPAAL does for a net the user opens or creates.
     *
     * @param sidePanelsAsPreferred show the side panels as the user's preferences say (as TAPAAL's Example nets menu does)
     */
    default void open(PetriNetTab tab, boolean sidePanelsAsPreferred) throws ToolException {
        throw new ToolException("TAPAAL cannot open tabs here.");
    }

    /** Selects an open tab. */
    default void select(PetriNetTab tab) throws ToolException {
        throw new ToolException("TAPAAL cannot select tabs here.");
    }

    /** Closes an open tab that has no unsaved changes, without asking anything. */
    default void close(PetriNetTab tab) throws ToolException {
        throw new ToolException("TAPAAL cannot close tabs here.");
    }

    /** An open tab: {@code key} identifies it (compared with ==), {@code selected} when it is the selected tab. */
    record OpenTab(Object key, NetDocument document, boolean selected) {
    }

    /**
     * @param tabNames       names of the open tabs, in tab order
     * @param selectedIndex  index of the selected tab in {@code tabNames}
     * @param document       the selected tab's document
     * @param shownComponent the component shown on the canvas, or null
     * @param selection      model objects selected on the canvas (places, transitions, arcs), without duplicates
     */
    record EditorContext(List<String> tabNames, int selectedIndex, NetDocument document, TimedArcPetriNet shownComponent, List<Object> selection) {
    }
}
