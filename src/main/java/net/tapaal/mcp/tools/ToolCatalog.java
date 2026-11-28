package net.tapaal.mcp.tools;

import net.tapaal.mcp.tools.editing.LayoutAndReplaceTools;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;

/** Every tool the TAPAAL MCP server offers, and the instructions sent to the agent at initialization. */
public final class ToolCatalog {
    private ToolCatalog() {}

    public static ToolRegistry build() {
        return build(new GuiWorkspace());
    }

    public static ToolRegistry build(Workspace workspace) {
        ToolRegistry registry = new ToolRegistry();
        for (Tool tool : ReadingTools.all(workspace)) registry.register(tool);
        for (Tool tool : LayoutAndReplaceTools.all(workspace)) registry.register(tool);
        return registry;
    }

    public static String instructions() {
        return "These tools read the Petri net the user has open in TAPAAL; they always act on the selected tab, "
            + "and every answer starts with the name of the net it acted on. Start with getContext, and call it again "
            + "whenever the user says \"this\", \"here\" or \"the selected ...\", since the user may have switched tabs or "
            + "selected other elements. Elements are named by ids such as p12 (place), t3 (transition), "
            + "s2 (shared transition), a7 (arc), c1 (component) and q1 (query), shown in every output; an id stays the same "
            + "while the net is open and, once the net is saved, across sessions. Names also work where they are unique, and "
            + "Component.Name works always.";
    }
}
