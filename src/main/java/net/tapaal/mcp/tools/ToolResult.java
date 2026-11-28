package net.tapaal.mcp.tools;

/** The text an agent sees as a tool's answer. {@code isError} maps to MCP's {@code isError}. */
public record ToolResult(String text, boolean isError) {
    public static ToolResult ok(String text) { return new ToolResult(text, false); }
    public static ToolResult error(String text) { return new ToolResult(text, true); }
}
