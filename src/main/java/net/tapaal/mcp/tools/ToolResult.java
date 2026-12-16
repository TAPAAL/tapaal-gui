package net.tapaal.mcp.tools;

import java.util.List;

/**
 * What an agent gets as a tool's answer: a text, and after it any images. {@code isError} maps to MCP's {@code isError}.
 */
public record ToolResult(String text, boolean isError, List<Image> images) {
    /** An image in an answer, e.g. of type image/png. */
    public record Image(String mimeType, byte[] data) {
    }

    public ToolResult(String text, boolean isError) {
        this(text, isError, List.of());
    }

    public static ToolResult ok(String text) { return new ToolResult(text, false); }
    public static ToolResult ok(String text, List<Image> images) { return new ToolResult(text, false, List.copyOf(images)); }
    public static ToolResult error(String text) { return new ToolResult(text, true); }
}
