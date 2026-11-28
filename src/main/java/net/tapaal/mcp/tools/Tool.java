package net.tapaal.mcp.tools;

/**
 * One tool, defined once: this record is the single source for tools/list and tools/call.
 *
 * @param name            MCP tool name, e.g. "getModel"
 * @param group           one of "reading", "workspace", "editing", "verifying", "simulating", "explaining"
 * @param description     what it does, what it answers with, and when to use it
 * @param inputSchemaJson the JSON Schema of the arguments, as JSON text (an object schema)
 * @param mark            where the handler runs
 * @param handler         the implementation
 */
public record Tool(String name, String group, String description, String inputSchemaJson, ThreadMark mark, ToolHandler handler) {
}
