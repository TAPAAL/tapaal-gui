package net.tapaal.mcp.ui;

import java.net.InetAddress;
import java.net.ServerSocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import net.tapaal.mcp.server.McpServer;
import net.tapaal.mcp.tools.ToolRegistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The headless parts of the Connect an AI agent dialog and the activity log window. */
@Timeout(60)
class ConnectAgentDialogTest {
    private static final String TOKEN = "dialog-test-token-abcdef";

    @Test
    void commandAndMaskedCommand() {
        assertEquals("claude mcp add --scope user --transport http tapaal http://127.0.0.1:7347/mcp --header \"Authorization: Bearer abc\"",
            ConnectAgentDialog.claudeCommand(7347, "abc"));
        String masked = ConnectAgentDialog.maskedCommand(8000);
        assertEquals("claude mcp add --scope user --transport http tapaal http://127.0.0.1:8000/mcp --header \"Authorization: Bearer ••••••••\"", masked);
    }

    @Test
    void everyAgentGetsItsOwnSetupWithTheUrlAndToken() throws Exception {
        assertEquals(ConnectAgentDialog.claudeCommand(7347, "abc"), AgentSetup.CLAUDE_CODE.snippet(7347, "abc"));
        // The token is in the header, not in an environment variable that the agent's shell may lack.
        assertEquals("[mcp_servers.tapaal]\n"
            + "url = \"http://127.0.0.1:7347/mcp\"\n"
            + "http_headers = { Authorization = \"Bearer abc\" }",
            AgentSetup.CODEX.snippet(7347, "abc"));
        assertTrue(AgentSetup.GEMINI_CLI.snippet(7347, "abc").contains("\"httpUrl\": \"http://127.0.0.1:7347/mcp\""));
        assertTrue(AgentSetup.CURSOR.snippet(7347, "abc").contains("\"mcpServers\""));
        String vscode = AgentSetup.VS_CODE.snippet(7347, "abc");
        assertTrue(vscode.contains("\"servers\"") && vscode.contains("\"type\": \"http\""), vscode);
        assertEquals("URL:    http://127.0.0.1:7347/mcp\nHeader: Authorization: Bearer abc", AgentSetup.OTHER.snippet(7347, "abc"));
        for (AgentSetup agent : AgentSetup.values()) {
            String snippet = agent.snippet(7347, "abc");
            assertTrue(snippet.contains("http://127.0.0.1:7347/mcp") && snippet.contains("abc"), agent + ": " + snippet);
            String masked = agent.masked(7347);
            assertFalse(masked.contains("abc"), agent + ": " + masked);
            assertTrue(masked.contains(AgentSetup.MASK), agent + ": " + masked);
            assertFalse(agent.instructions().isBlank(), agent.toString());
            if (snippet.startsWith("{")) {
                // the JSON snippets parse, so they can be pasted as they are
                assertTrue(net.tapaal.mcp.json.Json.parse(snippet) instanceof java.util.Map, agent.toString());
            }
        }
    }

    @Test
    void portValidation() {
        assertEquals(7347, ConnectAgentDialog.parsePort(" 7347 "));
        assertEquals(1, ConnectAgentDialog.parsePort("1"));
        assertEquals(65535, ConnectAgentDialog.parsePort("65535"));
        assertEquals(-1, ConnectAgentDialog.parsePort("0"));
        assertEquals(-1, ConnectAgentDialog.parsePort("65536"));
        assertEquals(-1, ConnectAgentDialog.parsePort("-5"));
        assertEquals(-1, ConnectAgentDialog.parsePort("http"));
        assertEquals(-1, ConnectAgentDialog.parsePort(""));
        assertEquals(-1, ConnectAgentDialog.parsePort(null));
    }

    @Test
    void testConnectionReportsOkWrongTokenAndNoEndpoint() throws Exception {
        McpServer server = new McpServer(0, TOKEN, new ToolRegistry(), "");
        server.start();
        try {
            String ok = ConnectAgentDialog.testConnection(server.port(), TOKEN);
            assertTrue(ok.startsWith("OK: TAPAAL "), ok);
            assertTrue(ok.contains(" answers on http://127.0.0.1:" + server.port() + "/mcp. An agent set up with a different port or token must be updated."), ok);
            assertFalse(ok.contains(TOKEN), ok);
            assertFalse(server.activity().connected(System.currentTimeMillis()), "a test is not an agent connecting");

            String wrong = ConnectAgentDialog.testConnection(server.port(), "not-the-token");
            assertTrue(wrong.startsWith("Error: ") && wrong.contains("refused the token (401)"), wrong);
            assertFalse(wrong.contains("not-the-token"), wrong);
        } finally {
            server.stop();
        }

        int free;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            free = socket.getLocalPort();
        }
        String none = ConnectAgentDialog.testConnection(free, TOKEN);
        assertEquals("Error: nothing answers at http://127.0.0.1:" + free + "/mcp. Is the endpoint on?", none);
    }

    @Test
    void anErrorAnswerThatEchoesTheTokenIsShownWithTheTokenMasked() throws Exception {
        // a stub that is not TAPAAL: it answers 500 with the request's Authorization header in its body
        com.sun.net.httpserver.HttpServer stub = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        stub.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = ("bad request with " + exchange.getRequestHeaders().getFirst("Authorization") + "\nmore")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        try {
            int port = stub.getAddress().getPort();
            String shown = ConnectAgentDialog.testConnection(port, TOKEN);
            assertEquals("Error: the endpoint at http://127.0.0.1:" + port + "/mcp answered HTTP 500: bad request with Bearer "
                + ConnectAgentDialog.MASK, shown);
            assertFalse(shown.contains(TOKEN), shown);
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void durations() {
        assertEquals("850 ms", AgentActivityWindow.duration(850));
        assertEquals("2.4 s", AgentActivityWindow.duration(2400));
        assertEquals("3 min 5 s", AgentActivityWindow.duration(185_000));
    }
}
