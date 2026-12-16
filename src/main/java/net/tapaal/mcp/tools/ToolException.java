package net.tapaal.mcp.tools;

/** Thrown by a handler for an expected failure. The message is shown to the agent as is, so it must be a plain explanation. */
public class ToolException extends Exception {
    public ToolException(String message) { super(message); }
}
