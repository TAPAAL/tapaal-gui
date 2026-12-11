package net.tapaal.mcp.tools;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The tools that run while TAPAAL shows a modal dialog (ToolCatalog.READS_ONLY) only read: run on a loaded net, they leave
 * it as it was, and the window's simulation mode too.
 */
class ReadsOnlyToolsTest {
    @Test
    void theToolsThatRunDuringADialogOnlyRead() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        String before = TestTabs.snapshot(tab);
        int undo = TestTabs.onEdt(() -> tab.getUndoManager().undoableCount());
        for (String name : ToolCatalog.READS_ONLY) {
            Tool tool = registry.get(name);
            assertNotNull(tool, name + " is a tool");
            Map<String, Object> args = switch (name) {
                case "getComponent" -> Map.of("component", "c1");
                case "exportNet" -> Map.of("format", "pnml");
                case "getQueryOptions", "getTrace" -> Map.of("query", "q1");
                case "getGuide" -> Map.of("topic", "layout");
                default -> Map.of();
            };
            try {
                if (tool.mark() == ThreadMark.EDT) TestTabs.onEdt(() -> tool.handler().call(args));
                else tool.handler().call(args);
            } catch (ToolException refused) {
                // a refusal (no trace, no simulation) changes nothing either
            }
            assertEquals(before, TestTabs.snapshot(tab), name + " changed the net");
            assertEquals(undo, (int) TestTabs.onEdt(() -> tab.getUndoManager().undoableCount()), name + " added an undo step");
            assertFalse(TestTabs.onEdt(tab::isInAnimationMode), name + " entered simulation mode");
        }
        assertFalse(ToolCatalog.READS_ONLY.contains("editNet"), "editing waits");
        assertFalse(List.copyOf(ToolCatalog.READS_ONLY).stream().anyMatch(ToolCatalog.NEED_THE_NET_SHOWN::contains),
            "none changes the window either");
    }
}
