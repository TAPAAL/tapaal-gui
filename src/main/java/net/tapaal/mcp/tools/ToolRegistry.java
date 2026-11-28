package net.tapaal.mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The tools the server offers, by name, in registration order. */
public final class ToolRegistry {
    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public void register(Tool tool) {
        if (tools.containsKey(tool.name())) throw new IllegalArgumentException("tool registered twice: " + tool.name());
        tools.put(tool.name(), tool);
    }

    public List<Tool> all() {
        return Collections.unmodifiableList(new ArrayList<>(tools.values()));
    }

    public Tool get(String name) {
        return tools.get(name);
    }
}
