package net.tapaal.mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;

/**
 * The tools the agent endpoint offers, in registration order. tools/list and tools/call are served from here.
 * Registration checks each tool up front so a broken tool fails at startup, not when an agent calls it.
 */
public final class ToolRegistry {
    public static final List<String> GROUPS = List.of("reading", "workspace", "editing", "verifying", "simulating", "explaining");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final Map<String, Tool> tools = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> schemas = new LinkedHashMap<>();
    private Runnable afterCall = () -> { };
    private Runnable beforeCall = () -> { };

    /**
     * Adds a tool.
     *
     * @throws IllegalArgumentException if the name is taken or invalid, the group is unknown, the mark or handler
     *                                  is missing, or the input schema does not parse or is not an object schema
     */
    public synchronized void register(Tool tool) {
        if (tool == null) {
            throw new IllegalArgumentException("Tool must not be null.");
        }
        String name = tool.name();
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Tool name " + name + " must be 1-64 letters, digits, '_' or '-'.");
        }
        if (tools.containsKey(name)) {
            throw new IllegalArgumentException("A tool named " + name + " is already registered.");
        }
        if (tool.group() == null || !GROUPS.contains(tool.group())) {
            throw new IllegalArgumentException("Tool " + name + " has group " + tool.group() + "; it must be one of " + GROUPS + ".");
        }
        if (tool.description() == null || tool.description().isBlank()) {
            throw new IllegalArgumentException("Tool " + name + " has no description.");
        }
        if (tool.mark() == null) {
            throw new IllegalArgumentException("Tool " + name + " has no ThreadMark.");
        }
        if (tool.handler() == null) {
            throw new IllegalArgumentException("Tool " + name + " has no handler.");
        }
        Object schema;
        try {
            schema = Json.parse(tool.inputSchemaJson() == null ? "" : tool.inputSchemaJson());
        } catch (Json.ParseException e) {
            throw new IllegalArgumentException("Tool " + name + " has an input schema that is not valid JSON: " + e.getMessage());
        }
        List<String> problems = JsonSchema.checkSchema(schema);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Tool " + name + " has an invalid input schema: " + String.join(" ", problems));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) schema;
        tools.put(name, tool);
        schemas.put(name, parsed);
    }

    /** Sets what the server runs on the EDT after every tool call, e.g. the snapshot for tracking the user's changes. */
    public synchronized void setAfterCall(Runnable afterCall) {
        this.afterCall = afterCall;
    }

    public synchronized Runnable afterCall() {
        return afterCall;
    }

    /**
     * Sets what the server runs on the EDT before every tool call (for an EDT tool in the same EDT task), and after a
     * tool that does not run on the EDT instead of {@link #afterCall}: e.g. keeping the user's changes made meanwhile.
     */
    public synchronized void setBeforeCall(Runnable beforeCall) {
        this.beforeCall = beforeCall;
    }

    public synchronized Runnable beforeCall() {
        return beforeCall;
    }

    /** All tools in registration order. */
    public synchronized List<Tool> all() {
        return new ArrayList<>(tools.values());
    }

    /** The tool with this name, or null. */
    public synchronized Tool get(String name) {
        return tools.get(name);
    }

    /** The parsed input schema of a registered tool, or null. Do not modify it. */
    public synchronized Map<String, Object> inputSchema(String name) {
        return schemas.get(name);
    }
}
