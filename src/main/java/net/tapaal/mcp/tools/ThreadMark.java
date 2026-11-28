package net.tapaal.mcp.tools;

/** Where a tool's handler runs. Every tool must declare one. */
public enum ThreadMark {
    /** Handler runs on the Swing EDT (via invokeAndWait from the server thread). Must not block on an engine. */
    EDT,
    /** Handler runs on the server thread and may wait on an engine; it must hop to the EDT itself for Swing or model access. */
    ENGINE
}
