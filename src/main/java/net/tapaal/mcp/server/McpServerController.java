package net.tapaal.mcp.server;

import java.io.IOException;
import java.net.BindException;

import net.tapaal.Preferences;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.verify.VerificationRunner;

/**
 * Owns the one agent endpoint of the running TAPAAL. The GUI starts and stops it through here.
 */
public final class McpServerController {
    private static final McpServerController INSTANCE = new McpServerController();

    private McpServer server;
    private volatile boolean stopped;

    McpServerController() {
    }

    public static McpServerController getInstance() {
        return INSTANCE;
    }

    /**
     * Starts the endpoint on 127.0.0.1:{@code port}, replacing a running one.
     *
     * @throws IOException with a message fit for the user, e.g. when the port is in use
     */
    public synchronized void start(int port, String token, ToolRegistry registry, String instructions) throws IOException {
        stopServer();
        if (port < 0 || port > 65535) {
            throw new IOException("Port " + port + " is not valid; choose a number from 1 to 65535.");
        }
        McpServer s;
        try {
            s = new McpServer(port, token, registry, instructions);
        } catch (BindException e) {
            throw new IOException("Port " + port + " is already in use by another program. Choose a different port and try again.", e);
        }
        s.stopped().set(stopped);
        s.start();
        server = s;
    }

    /** Starts the endpoint with the saved port and token and the full tool catalog. */
    public void startFromPreferences() throws IOException {
        Preferences prefs = Preferences.getInstance();
        start(prefs.getAgentPort(), prefs.getAgentToken(), ToolCatalog.build(), ToolCatalog.instructions());
    }

    /**
     * Stops the endpoint, and the agent's verification run if one is going, killing its engine (as on app exit, so
     * no engine is left running for an agent that can no longer reach TAPAAL).
     */
    public synchronized void stop() {
        stopServer();
        VerificationRunner.active().ifPresent(VerificationRunner::stop);
    }

    private void stopServer() {
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    public synchronized boolean isRunning() {
        return server != null;
    }

    /** The port in use, or -1 when not running. */
    public synchronized int port() {
        return server == null ? -1 : server.port();
    }

    /** The endpoint URL, e.g. {@code http://127.0.0.1:7347/mcp}, or null when not running. */
    public synchronized String url() {
        return server == null ? null : "http://127.0.0.1:" + server.port() + McpServer.PATH;
    }

    /**
     * Sets the stop flag: while set, every tool call tells the agent the user stopped it. Kept across restarts.
     */
    public synchronized void setStopped(boolean value) {
        stopped = value;
        if (server != null) {
            server.stopped().set(value);
        }
    }

    public boolean isStopped() {
        return stopped;
    }
}
