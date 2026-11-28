package net.tapaal.mcp.tools;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolRegistryTest {
    private static final ToolHandler OK = args -> ToolResult.ok("ok");
    private static final String EMPTY = "{\"type\":\"object\"}";

    private static Tool tool(String name, String group, String schema, ThreadMark mark) {
        return new Tool(name, group, "Does " + name + ".", schema, mark, OK);
    }

    @Test
    void registersInOrderAndLooksUp() {
        ToolRegistry r = new ToolRegistry();
        r.register(tool("b", "reading", EMPTY, ThreadMark.EDT));
        r.register(tool("a", "verifying", EMPTY, ThreadMark.ENGINE));
        assertEquals(List.of("b", "a"), r.all().stream().map(Tool::name).toList());
        assertEquals("a", r.get("a").name());
        assertNull(r.get("c"));
        assertEquals("object", r.inputSchema("a").get("type"));
    }

    @Test
    void rejectsBrokenTools() {
        ToolRegistry r = new ToolRegistry();
        r.register(tool("a", "reading", EMPTY, ThreadMark.EDT));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> r.register(tool("a", "reading", EMPTY, ThreadMark.EDT)))
            .getMessage().contains("already registered"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> r.register(tool("b", "drawing", EMPTY, ThreadMark.EDT)))
            .getMessage().contains("group drawing"));
        assertThrows(IllegalArgumentException.class, () -> r.register(tool("b", null, EMPTY, ThreadMark.EDT)));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> r.register(tool("b", "reading", "{type:object}", ThreadMark.EDT)))
            .getMessage().contains("not valid JSON"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> r.register(tool("b", "reading", "{\"type\":\"array\"}", ThreadMark.EDT)))
            .getMessage().contains("\"type\": \"object\""));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> r.register(tool("b", "reading", EMPTY, null)))
            .getMessage().contains("ThreadMark"));
        assertThrows(IllegalArgumentException.class, () -> r.register(tool("bad name", "reading", EMPTY, ThreadMark.EDT)));
        assertThrows(IllegalArgumentException.class, () -> r.register(new Tool("b", "reading", "Does b.", EMPTY, ThreadMark.EDT, null)));
        assertEquals(1, r.all().size());
    }

    /** Guards the real catalog: keeps passing as tools are added to ToolCatalog. */
    @Test
    void everyCatalogToolIsWellFormed() throws Exception {
        ToolRegistry registry = ToolCatalog.build();
        assertNotNull(ToolCatalog.instructions());
        Set<String> names = new HashSet<>();
        for (Tool tool : registry.all()) {
            assertNotNull(tool.mark(), tool.name() + " has no ThreadMark");
            assertTrue(ToolRegistry.GROUPS.contains(tool.group()), tool.name() + " has unknown group " + tool.group());
            assertTrue(names.add(tool.name()), "duplicate tool " + tool.name());
            assertEquals(List.of(), JsonSchema.checkSchema(Json.parse(tool.inputSchemaJson())), tool.name() + " schema");
            assertNotNull(tool.handler(), tool.name() + " has no handler");
        }
    }
}
