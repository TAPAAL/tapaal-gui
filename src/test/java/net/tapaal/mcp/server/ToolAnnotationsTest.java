package net.tapaal.mcp.server;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.tools.ToolCatalog;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * tools/list annotates every tool of the catalog, so that clients such as Codex do not review each call as possibly
 * destructive: the {@link ToolCatalog#READS_ONLY} tools read only, every other tool is neither destructive nor open-world.
 * A new tool without a classification fails here.
 */
class ToolAnnotationsTest {
    @Test
    void everyToolIsClassified() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        McpServer server = new McpServer(0, "token", ToolCatalog.build(TestTabs.workspace(tab)), "");
        try {
            Set<String> readOnly = new HashSet<>();
            int count = 0;
            for (Object o : (List<?>) server.listTools().get("tools")) {
                Map<?, ?> tool = (Map<?, ?>) o;
                String name = (String) tool.get("name");
                Map<?, ?> annotations = (Map<?, ?>) tool.get("annotations");
                assertNotNull(annotations, name + " has no annotations: classify it in ToolCatalog");
                assertEquals(false, annotations.get("openWorldHint"), name);
                if (Boolean.TRUE.equals(annotations.get("readOnlyHint"))) {
                    readOnly.add(name);
                } else {
                    assertEquals(false, annotations.get("readOnlyHint"), name);
                    assertEquals(false, annotations.get("destructiveHint"), name);
                }
                count++;
            }
            assertEquals(ToolCatalog.READS_ONLY, readOnly);
            assertEquals(ToolCatalog.READS_ONLY.size() + ToolCatalog.CHANGE_ONLY_TAPAAL.size(), count,
                "every classified tool is in the catalog, and in one set only");
        } finally {
            server.stop();
        }
    }
}
