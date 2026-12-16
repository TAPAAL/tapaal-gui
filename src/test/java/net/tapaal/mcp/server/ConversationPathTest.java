package net.tapaal.mcp.server;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A chat conversation's own address, /mcp/c/&lt;key&gt;: the same token, and its key reaches the tools on every thread. */
class ConversationPathTest {
    private static final String TOKEN = "conversation-path-test-token";
    private static final String KEY = "Abc123def456GHI789jkl012";
    private static McpServer server;
    private static HttpClient client;

    @BeforeAll
    static void startServer() throws Exception {
        System.setProperty("java.awt.headless", "true");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool("edtKey", "reading", "The conversation on the EDT.", "{\"type\":\"object\"}", ThreadMark.EDT,
            args -> ToolResult.ok(SwingUtilities.isEventDispatchThread() + " " + OnEdt.conversation())));
        registry.register(new Tool("engineKey", "verifying", "The conversation off and on the EDT.", "{\"type\":\"object\"}",
            ThreadMark.ENGINE, args -> ToolResult.ok(OnEdt.conversation() + " " + OnEdt.call(() -> SwingUtilities.isEventDispatchThread()
                + " " + OnEdt.conversation()))));
        server = new McpServer(0, TOKEN, registry, "");
        server.start();
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    private static HttpResponse<String> post(String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String call(String path, String tool) throws Exception {
        HttpResponse<String> response = post(path, TOKEN,
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":{}}}");
        assertEquals(200, response.statusCode(), response.body());
        Map<?, ?> result = (Map<?, ?>) ((Map<?, ?>) Json.parse(response.body())).get("result");
        return (String) ((Map<?, ?>) ((List<?>) result.get("content")).get(0)).get("text");
    }

    @Test
    void theKeyReachesTheToolOnEveryThread() throws Exception {
        assertEquals("true " + KEY, call("/mcp/c/" + KEY, "edtKey"), "an EDT tool");
        assertEquals(KEY + " true " + KEY, call("/mcp/c/" + KEY, "engineKey"), "a tool off the EDT, and its EDT part");
        assertEquals("true null", call("/mcp", "edtKey"), "the plain address is of no conversation");
        assertEquals("null true null", call("/mcp", "engineKey"));
        assertNull(OnEdt.conversation(), "never left on this thread");
    }

    @Test
    void aConversationsAddressNeedsTheTokenAndAValidKey() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        assertEquals(200, post("/mcp/c/" + KEY, TOKEN, body).statusCode());
        assertEquals(401, post("/mcp/c/" + KEY, null, body).statusCode(), "the key is no token");
        assertEquals(401, post("/mcp/c/" + KEY, "wrong", body).statusCode());
        for (String path : List.of("/mcp/c/", "/mcp/c/short", "/mcp/c/" + "a".repeat(65), "/mcp/c/" + KEY + "/x",
            "/mcp/c/abc-def-ghi-jkl-mno-pqr", "/mcp/c/%41" + KEY, "/mcp/" + KEY, "/mcpc/" + KEY)) {
            assertEquals(404, post(path, TOKEN, body).statusCode(), path);
        }
        assertEquals(null, McpServer.conversationKey("/mcp"));
        assertEquals(KEY, McpServer.conversationKey("/mcp/c/" + KEY));
    }

    @Test
    void aCallOfAConversationThatHasEndedIsRefusedBeforeAnyToolRuns() throws Exception {
        try {
            server.conversationCheck = key -> key.equals(KEY) ? null : "This conversation has ended.";
            assertEquals("true " + KEY, call("/mcp/c/" + KEY, "edtKey"));
            assertEquals("This conversation has ended.", call("/mcp/c/Ended0123456789abcdef", "engineKey"), "also a tool reading no net");
            assertEquals("true null", call("/mcp", "edtKey"), "the plain address is not checked");
        } finally {
            server.conversationCheck = key -> null;
        }
    }
}
