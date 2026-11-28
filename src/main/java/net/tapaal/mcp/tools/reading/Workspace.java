package net.tapaal.mcp.tools.reading;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;

import java.util.List;

/** What the reading tools need from TAPAAL. Production: {@link GuiWorkspace}; tests: a fake over loaded files. Call on the EDT. */
public interface Workspace {
    /** The document of the selected tab; throws {@link ReadingTools#NO_NET} when no tab is open. */
    NetDocument selected() throws ToolException;

    /** The selected tab, for the editing tools; throws {@link ReadingTools#NO_NET} when no tab is open. */
    PetriNetTab selectedTab() throws ToolException;

    /** The uids of a document's elements. */
    IdSource ids(NetDocument doc);

    /** The editor state around the selected tab; throws {@link ReadingTools#NO_NET} when no tab is open. */
    EditorContext context() throws ToolException;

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
