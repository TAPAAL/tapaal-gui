package net.tapaal.mcp.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import net.tapaal.Preferences;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class McpServerControllerTest {
    private static final String TOKEN = "controller-test-token";

    private static ToolRegistry registry() {
        ToolRegistry r = new ToolRegistry();
        r.register(new Tool("hello", "reading", "Says hello.", "{\"type\":\"object\"}", ThreadMark.ENGINE, args -> ToolResult.ok("hello")));
        return r;
    }

    private static String callHello(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + TOKEN)
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"hello\"}}"))
            .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        Map<?, ?> result = (Map<?, ?>) ((Map<?, ?>) Json.parse(response.body())).get("result");
        return (String) ((Map<?, ?>) ((java.util.List<?>) result.get("content")).get(0)).get("text");
    }

    @Test
    void startStopAndUrl() throws Exception {
        McpServerController c = new McpServerController();
        assertFalse(c.isRunning());
        assertNull(c.url());
        c.start(0, TOKEN, registry(), "");
        try {
            assertTrue(c.isRunning());
            assertTrue(c.port() > 0);
            assertEquals("http://127.0.0.1:" + c.port() + "/mcp", c.url());
            assertEquals("hello", callHello(c.url()));
        } finally {
            c.stop();
        }
        assertFalse(c.isRunning());
        assertNull(c.url());
        assertEquals(-1, c.port());
        c.stop(); // stopping twice is harmless
    }

    @Test
    void portInUseGivesClearError() throws Exception {
        try (ServerSocket taken = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            McpServerController c = new McpServerController();
            IOException e = assertThrows(IOException.class, () -> c.start(taken.getLocalPort(), TOKEN, registry(), ""));
            assertEquals("Port " + taken.getLocalPort() + " is already in use by another program. Choose a different port and try again.", e.getMessage());
            assertFalse(c.isRunning());
        }
    }

    @Test
    void aPortInUseIsWarnedAboutOnceUntilTheEndpointRuns() throws Exception {
        try (ServerSocket taken = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int port = taken.getLocalPort();
            McpServerController c = new McpServerController();
            IOException failure = assertThrows(IOException.class, () -> c.start(port, TOKEN, registry(), ""));
            assertEquals(port, ((McpServerController.PortInUseException) failure).port());

            assertNull(c.portConflictWarning(new IOException("Port -1 is not valid")), "only a port in use is warned about");
            String warning = c.portConflictWarning(failure);
            assertTrue(warning.contains("another program uses port " + port + "."), warning);
            assertTrue(warning.contains("AI agents configured for port " + port + " may be talking to that program"), warning);
            assertTrue(warning.contains("Change the port in Tools > Connect an AI agent"), warning);
            assertTrue(warning.contains("close the other program"), warning);
            assertNull(c.portConflictWarning(failure), "once per failure");
            assertNull(c.portConflictWarning(assertThrows(IOException.class, () -> c.start(port, TOKEN, registry(), ""))),
                "failing again on the same port is not warned about again");

            IOException other = new McpServerController.PortInUseException(port + 1, new java.net.BindException());
            assertTrue(c.portConflictWarning(other).contains("port " + (port + 1) + "."), "another port is");

            c.start(0, TOKEN, registry(), "");
            c.stop();
            assertTrue(c.portConflictWarning(failure) != null, "after the endpoint ran, a new conflict is warned about");
        }
    }

    @Test
    void warnIfPortInUseShowsTheWarningThroughTheHookOnTheEdt() throws Exception {
        java.util.List<String> shown = new java.util.ArrayList<>();
        java.util.function.Consumer<String> dialog = McpServerController.portConflictDialog;
        McpServerController.portConflictDialog = warning -> {
            assertTrue(javax.swing.SwingUtilities.isEventDispatchThread());
            shown.add(warning);
        };
        try {
            McpServerController c = new McpServerController();
            IOException failure = new McpServerController.PortInUseException(7347, new java.net.BindException());
            c.warnIfPortInUse(new IOException("not a port conflict"));
            c.warnIfPortInUse(failure);
            c.warnIfPortInUse(failure);
            javax.swing.SwingUtilities.invokeAndWait(() -> { });
            assertEquals(1, shown.size(), shown.toString());
            assertTrue(shown.get(0).contains("another program uses port 7347."), shown.get(0));
        } finally {
            McpServerController.portConflictDialog = dialog;
        }
    }

    @Test
    void stoppedFlagSurvivesRestart() throws Exception {
        McpServerController c = new McpServerController();
        c.setStopped(true);
        c.start(0, TOKEN, registry(), "");
        try {
            assertEquals(McpServer.STOPPED_MESSAGE, callHello(c.url()));
            c.setStopped(false);
            assertEquals("hello", callHello(c.url()));
            assertFalse(c.isStopped());
        } finally {
            c.stop();
        }
    }

    private static int status(String url, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void regeneratedTokenIsSavedAndLocksOutTheOldOneOnTheSamePort() throws Exception {
        Preferences prefs = Preferences.getInstance();
        String old = prefs.getAgentToken();
        McpServerController c = new McpServerController();
        c.start(0, old, registry(), "");
        try {
            int port = c.port();
            assertEquals(200, status(c.url(), old));
            String fresh = c.regenerateToken();
            assertNotEquals(old, fresh);
            assertEquals(fresh, prefs.getAgentToken(), "the new token is saved");
            assertTrue(c.isRunning());
            assertEquals(port, c.port(), "restarted on the same port");
            assertEquals(401, status(c.url(), old));
            assertEquals(200, status(c.url(), fresh));
        } finally {
            c.stop();
            // the saved token as it was (the test preferences node, see Preferences.NODE_PROPERTY)
            java.util.prefs.Preferences.userRoot().node(System.getProperty(Preferences.NODE_PROPERTY, "tapaal-test")).node("agent")
                .put("agentEndpoint.token", old);
        }
    }

    @Test
    void activityAndStopSurviveRestartsAndStopNotifies() throws Exception {
        McpServerController c = new McpServerController();
        int[] changes = {0};
        c.activity().addListener(() -> changes[0]++);
        c.start(0, TOKEN, registry(), "");
        try {
            assertTrue(changes[0] > 0, "starting is shown");
            assertEquals("hello", callHello(c.url()));
            assertEquals("hello", c.activity().recent().get(0).result());
            assertTrue(c.activity().connected(System.currentTimeMillis()));
            c.start(0, TOKEN, registry(), "");
            assertEquals(1, c.activity().recent().size(), "the log is kept across a restart");
        } finally {
            int before = changes[0];
            c.stop();
            assertTrue(changes[0] > before, "stopping is shown");
        }
    }
}
