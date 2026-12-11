package net.tapaal.mcp.tools;

import java.util.Map;

/**
 * Runs a tool. {@code args} has already been validated against the tool's input schema.
 * JSON values arrive as String, Long (integral numbers), Double, Boolean, List&lt;Object&gt;, Map&lt;String,Object&gt; or null.
 */
@FunctionalInterface
public interface ToolHandler {
    ToolResult call(Map<String, Object> args) throws ToolException;
}
