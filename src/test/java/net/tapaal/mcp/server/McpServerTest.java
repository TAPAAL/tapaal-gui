package net.tapaal.mcp.server;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class McpServerTest {
    private static final String TOKEN = "test-token-not-a-secret";
    private static final String EDT_SCHEMA = "{\"type\":\"object\",\"properties\":{"
        + "\"format\":{\"type\":\"string\",\"enum\":[\"summary\",\"xml\"]},"
        + "\"count\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"format\"]}";

    private static McpServer server;
    private static HttpClient client;
    private static URI uri;
    private static volatile CountDownLatch slowStarted = new CountDownLatch(1);
    private static volatile CountDownLatch slowRelease = new CountDownLatch(1);

    @BeforeAll
    static void startServer() throws Exception {
        // The EDT tool runs via invokeAndWait; never let that bring up the real windowing system in a test.
        // Takes effect when AWT is not yet initialised in this JVM, as in an ordinary test run.
        System.setProperty("java.awt.headless", "true");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool("edtTool", "reading", "Runs on the EDT.", EDT_SCHEMA, ThreadMark.EDT,
            args -> ToolResult.ok("edt=" + SwingUtilities.isEventDispatchThread() + " format=" + args.get("format"))));
        registry.register(new Tool("imageTool", "reading", "Answers with an image.", "{\"type\":\"object\"}", ThreadMark.ENGINE,
            args -> ToolResult.ok("a picture", java.util.List.of(new ToolResult.Image("image/png", new byte[] {1, 2, 3})))));
        registry.register(new Tool("engineTool", "verifying", "Runs on the server thread.", "{\"type\":\"object\"}", ThreadMark.ENGINE,
            args -> ToolResult.ok("edt=" + SwingUtilities.isEventDispatchThread())));
        registry.register(new Tool("slowTool", "simulating", "Waits until released.", "{\"type\":\"object\"}", ThreadMark.ENGINE,
            args -> {
                slowStarted.countDown();
                try {
                    slowRelease.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return ToolResult.ok("slow done");
            }));
        registry.register(new Tool("failingTool", "editing", "Fails.",
            "{\"type\":\"object\",\"properties\":{\"expected\":{\"type\":\"boolean\"},\"quote\":{\"type\":\"string\"}}}", ThreadMark.EDT,
            args -> {
                if (args.get("quote") instanceof String quoted) {
                    throw new ToolException("There is no file " + quoted + ".");
                }
                if (Boolean.TRUE.equals(args.get("expected"))) {
                    throw new ToolException("No net is open.");
                }
                throw new IllegalStateException("boom\nsecond line");
            }));

        server = new McpServer(0, TOKEN, registry, "Use the tools.");
        server.setBusyWaitMillis(200);
        server.start();
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        uri = URI.create("http://127.0.0.1:" + server.port() + "/mcp");
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    @AfterEach
    void reset() {
        server.stopped().set(false);
        server.modalDialogProbe = McpServer::visibleModalDialog;
        server.readsOnly = tool -> false;
        server.dialogWaitMillis = McpServer.DIALOG_WAIT_MILLIS;
    }

    // ---- helpers ----

    private static HttpRequest.Builder request(String body) {
        return HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("Authorization", "Bearer " + TOKEN)
            .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertNoCors(response.headers().map());
        return response;
    }

    private static void assertNoCors(Map<String, List<String>> headers) {
        for (String name : headers.keySet()) {
            assertFalse(name.toLowerCase(Locale.ROOT).startsWith("access-control-"), "CORS header sent: " + name);
        }
    }

    private static Map<?, ?> rpc(String method, String paramsJson) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\"" + (paramsJson == null ? "" : ",\"params\":" + paramsJson) + "}";
        HttpResponse<String> response = send(request(body).build());
        assertEquals(200, response.statusCode(), response.body());
        assertEquals("application/json", response.headers().firstValue("Content-Type").orElse(""));
        Map<?, ?> m = (Map<?, ?>) Json.parse(response.body());
        assertEquals("2.0", m.get("jsonrpc"));
        assertEquals(1L, m.get("id"));
        return m;
    }

    private static String callBody(String tool, String argsJson) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + argsJson + "}}";
    }

    /** Calls a tool and returns {text, isError}. */
    private static Object[] call(String tool, String argsJson) throws Exception {
        Map<?, ?> m = rpc("tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + argsJson + "}");
        return toolResult(m);
    }

    private static Object[] toolResult(Map<?, ?> response) {
        Map<?, ?> result = (Map<?, ?>) response.get("result");
        List<?> content = (List<?>) result.get("content");
        assertEquals(1, content.size());
        Map<?, ?> c = (Map<?, ?>) content.get(0);
        assertEquals("text", c.get("type"));
        return new Object[]{c.get("text"), result.get("isError")};
    }

    /** Sends raw bytes (for headers HttpClient will not let us set) and returns the whole response. */
    private static String raw(String head) throws Exception {
        return raw(head, new byte[0]);
    }

    /** {@link #raw(String)}, with {@code body} written after the head. */
    private static String raw(String head, byte[] body) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", server.port())) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.ISO_8859_1));
            out.write(body);
            out.flush();
            socket.shutdownOutput();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            in.transferTo(buffer);
            String response = buffer.toString(StandardCharsets.ISO_8859_1);
            assertFalse(response.toLowerCase(Locale.ROOT).contains("access-control-"), "CORS header sent");
            return response;
        }
    }

    // ---- protocol ----

    @Test
    void initializeEchoesKnownProtocolVersion() throws Exception {
        Map<?, ?> result = (Map<?, ?>) rpc("initialize",
            "{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}").get("result");
        assertEquals("2025-03-26", result.get("protocolVersion"));
        assertEquals(Map.of("tools", Map.of("listChanged", false)), result.get("capabilities"));
        Map<?, ?> info = (Map<?, ?>) result.get("serverInfo");
        assertEquals("tapaal", info.get("name"));
        assertTrue(info.get("version") instanceof String);
        assertEquals("Use the tools.", result.get("instructions"));
    }

    @Test
    void initializeFallsBackToLatestProtocolVersion() throws Exception {
        Map<?, ?> result = (Map<?, ?>) rpc("initialize", "{\"protocolVersion\":\"1999-01-01\"}").get("result");
        assertEquals("2025-06-18", result.get("protocolVersion"));
        result = (Map<?, ?>) rpc("initialize", "{}").get("result");
        assertEquals("2025-06-18", result.get("protocolVersion"));
    }

    @Test
    void ping() throws Exception {
        assertEquals(Map.of(), rpc("ping", null).get("result"));
    }

    @Test
    void notificationGets202WithoutBody() throws Exception {
        HttpResponse<String> response = send(request("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").build());
        assertEquals(202, response.statusCode());
        assertEquals("", response.body());
        response = send(request("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":3}}").build());
        assertEquals(202, response.statusCode());
    }

    @Test
    void unknownMethodIsMethodNotFound() throws Exception {
        Map<?, ?> error = (Map<?, ?>) rpc("resources/list", null).get("error");
        assertEquals(-32601L, error.get("code"));
    }

    @Test
    void nullIdIsInvalidRequest() throws Exception {
        HttpResponse<String> response = send(request("{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"ping\"}").build());
        assertEquals(400, response.statusCode());
        Map<?, ?> m = (Map<?, ?>) Json.parse(response.body());
        assertEquals(-32600L, ((Map<?, ?>) m.get("error")).get("code"));
        assertTrue(m.containsKey("id") && m.get("id") == null);
    }

    @Test
    void parseErrorAndBatchAreRejected() throws Exception {
        HttpResponse<String> response = send(request("{\"jsonrpc\":").build());
        assertEquals(400, response.statusCode());
        assertEquals(-32700L, ((Map<?, ?>) ((Map<?, ?>) Json.parse(response.body())).get("error")).get("code"));

        response = send(request("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]").build());
        assertEquals(400, response.statusCode());
        Map<?, ?> error = (Map<?, ?>) ((Map<?, ?>) Json.parse(response.body())).get("error");
        assertEquals(-32600L, error.get("code"));
        assertTrue(((String) error.get("message")).startsWith("Batch requests are not supported"));
    }

    @Test
    void toolsListShape() throws Exception {
        Map<?, ?> result = (Map<?, ?>) rpc("tools/list", null).get("result");
        List<?> tools = (List<?>) result.get("tools");
        assertEquals(List.of("edtTool", "imageTool", "engineTool", "slowTool", "failingTool"), tools.stream().map(t -> ((Map<?, ?>) t).get("name")).toList());
        for (Object t : tools) {
            Map<?, ?> tool = (Map<?, ?>) t;
            assertEquals(List.of("name", "description", "inputSchema"), List.copyOf(tool.keySet()));
            assertEquals("object", ((Map<?, ?>) tool.get("inputSchema")).get("type"));
        }
        assertEquals(Json.parse(EDT_SCHEMA), ((Map<?, ?>) tools.get(0)).get("inputSchema"));
    }

    // ---- tool calls ----

    @Test
    void edtToolRunsOnEdtAndEngineToolDoesNot() throws Exception {
        Object[] r = call("edtTool", "{\"format\":\"xml\"}");
        assertEquals("edt=true format=xml", r[0]);
        assertEquals(false, r[1]);
        r = call("engineTool", "{}");
        assertEquals("edt=false", r[0]);
        assertEquals(false, r[1]);
    }

    @Test
    void missingArgumentsMeansEmptyObject() throws Exception {
        Object[] r = toolResult(rpc("tools/call", "{\"name\":\"engineTool\"}"));
        assertEquals("edt=false", r[0]);
    }

    @Test
    void unknownToolListsValidNames() throws Exception {
        Map<?, ?> response = rpc("tools/call", "{\"name\":\"getModle\",\"arguments\":{}}");
        assertFalse(response.containsKey("error"));
        Object[] r = toolResult(response);
        assertEquals(true, r[1]);
        assertEquals("Unknown tool `getModle`. The tools are `edtTool`, `imageTool`, `engineTool`, `slowTool`, `failingTool`.", r[0]);
    }

    @Test
    void schemaViolationsAreToolErrors() throws Exception {
        Object[] r = call("edtTool", "{\"format\":\"xml\",\"forma\":\"x\"}");
        assertEquals(true, r[1]);
        assertEquals("Unknown argument `forma`. The arguments are `format`, `count`.", r[0]);

        r = call("edtTool", "{\"format\":\"xml\",\"count\":\"3\"}");
        assertEquals(true, r[1]);
        assertEquals("Argument `count` must be an integer; got \"3\".", r[0]);

        r = call("edtTool", "{\"format\":\"text\"}");
        assertEquals(true, r[1]);
        assertEquals("Argument `format` must be one of \"summary\", \"xml\"; got \"text\".", r[0]);

        r = call("edtTool", "{}");
        assertEquals("Missing required argument `format`.", r[0]);

        r = call("edtTool", "[]");
        assertEquals("The arguments must be a JSON object; got an array.", r[0]);
    }

    @Test
    void handlerFailuresBecomeToolErrors() throws Exception {
        Object[] r = call("failingTool", "{\"expected\":true}");
        assertEquals(true, r[1]);
        assertEquals("No net is open.", r[0]);

        r = call("failingTool", "{}");
        assertEquals(true, r[1]);
        String text = (String) r[0];
        assertTrue(text.contains("IllegalStateException: boom"), text);
        assertFalse(text.contains("\n"), text);
        assertFalse(text.contains("second line"), text);
        assertFalse(text.contains("\tat "), text);

        // an error quoting what it was given never sends the token back
        r = call("failingTool", "{\"quote\":\"/tmp/" + TOKEN + ".tapn\"}");
        assertEquals(true, r[1]);
        assertEquals("There is no file /tmp/••••.tapn.", r[0]);
    }

    @Test
    void secondCallWhileBusyGetsBusyMessage() throws Exception {
        slowStarted = new CountDownLatch(1);
        slowRelease = new CountDownLatch(1);
        CompletableFuture<HttpResponse<String>> first = client.sendAsync(request(callBody("slowTool", "{}")).build(), HttpResponse.BodyHandlers.ofString());
        try {
            assertTrue(slowStarted.await(5, TimeUnit.SECONDS));
            Object[] r = call("engineTool", "{}");
            assertEquals(true, r[1]);
            assertEquals("TAPAAL is busy with another tool call; try again in a moment.", r[0]);
            // The turned-away call is logged with no duration and does not take over the indicator.
            AgentActivity.Call busy = server.activity().recent().get(0);
            assertEquals("engineTool", busy.tool());
            assertEquals(0, busy.durationMillis());
            assertTrue(busy.error());
            assertEquals("slowTool", server.activity().running());
            assertEquals("Agent: working — slowTool", server.activity().status(System.currentTimeMillis()));
            // Calls that do not take the lock still work.
            assertEquals(Map.of(), rpc("ping", null).get("result"));
        } finally {
            slowRelease.countDown();
        }
        Object[] r = toolResult((Map<?, ?>) Json.parse(first.get(10, TimeUnit.SECONDS).body()));
        assertEquals("slow done", r[0]);
        assertEquals(null, server.activity().running());
        assertEquals("edt=false", call("engineTool", "{}")[0]);
    }

    @Test
    void stoppedFlagAnswersEveryCallWithoutError() throws Exception {
        server.stopped().set(true);
        for (String tool : List.of("edtTool", "engineTool", "noSuchTool")) {
            Object[] r = call(tool, "{\"format\":\"xml\"}");
            assertEquals(false, r[1]);
            assertEquals("The user stopped the agent in TAPAAL. Do not retry; ask the user how to continue.", r[0]);
        }
        server.stopped().set(false);
        assertEquals(false, call("edtTool", "{\"format\":\"xml\"}")[1]);
    }

    @Test
    void aCallThatMayChangeSomethingIsRefusedWhenTheDialogStaysOpen() throws Exception {
        server.dialogWaitMillis = 1000;
        server.modalDialogProbe = () -> "file dialog (Open or Save)"; // the user is choosing a file
        Object[] r = call("edtTool", "{\"format\":\"xml\"}");
        assertEquals(true, r[1]);
        assertEquals("TAPAAL is showing a file dialog (Open or Save) and it stayed open for 1 s; ask the user to close it, then try "
            + "again.", r[0]);
        assertEquals("edt=false", call("engineTool", "{}")[0], "a tool with no EDT part does not wait");
    }

    @Test
    void aReadingToolRunsWhileADialogShows() throws Exception {
        server.readsOnly = tool -> tool.name().equals("edtTool");
        server.modalDialogProbe = () -> "dialog";
        assertEquals("edt=true format=xml", call("edtTool", "{\"format\":\"xml\"}")[0]);
    }

    @Test
    void aCallThatMayChangeSomethingWaitsUntilTheDialogCloses() throws Exception {
        server.dialogWaitMillis = 30_000;
        java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();
        server.modalDialogProbe = () -> probes.incrementAndGet() <= 3 ? "dialog (\"Open\")" : null; // closes after a few looks
        List<String> statuses = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        Runnable listener = () -> statuses.add(server.activity().status(System.currentTimeMillis()));
        server.activity().addListener(listener);
        try {
            Object[] r = call("edtTool", "{\"format\":\"xml\"}");
            assertEquals("edt=true format=xml", r[0]);
            assertTrue(statuses.contains("Agent: edtTool: waiting for TAPAAL's dialog (\"Open\") to close"), statuses.toString());
            assertNull(server.activity().waitingFor(), "no longer waiting");
        } finally {
            server.activity().removeListener(listener);
        }
    }

    @Test
    void stoppingTheAgentEndsTheWait() throws Exception {
        server.modalDialogProbe = () -> "dialog";
        Thread stopper = new Thread(() -> {
            long end = System.currentTimeMillis() + 10_000;
            while (server.activity().waitingFor() == null && System.currentTimeMillis() < end) Thread.onSpinWait();
            server.stopped().set(true);
        });
        stopper.start();
        Object[] r = call("edtTool", "{\"format\":\"xml\"}");
        stopper.join();
        assertEquals(McpServer.STOPPED_MESSAGE, r[0], "the user's Stop ends the wait at once, not after a minute");
    }

    @Test
    void imagesOfAnAnswerFollowItsTextAsImageBlocks() throws Exception {
        Map<?, ?> result = (Map<?, ?>) rpc("tools/call", "{\"name\":\"imageTool\"}").get("result");
        assertEquals(java.util.List.of(Map.of("type", "text", "text", "a picture"),
            Map.of("type", "image", "data", "AQID", "mimeType", "image/png")), result.get("content"));
    }

    @Test
    void edtCallAbandonedByItsThreadNeverRuns() throws Exception {
        AtomicBoolean ran = new AtomicBoolean(false);
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool("mark", "reading", "Records that it ran.", "{\"type\":\"object\"}", ThreadMark.EDT,
            args -> {
                ran.set(true);
                return ToolResult.ok("ran");
            }));
        McpServer local = new McpServer(0, TOKEN, registry, "");
        CountDownLatch edtBlocked = new CountDownLatch(1);
        CountDownLatch releaseEdt = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            edtBlocked.countDown();
            try {
                releaseEdt.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTrue(edtBlocked.await(5, TimeUnit.SECONDS));
            ToolResult[] result = new ToolResult[1];
            Thread caller = new Thread(() -> result[0] = local.callTool("mark", new java.util.LinkedHashMap<String, Object>()));
            caller.start();
            long deadline = System.currentTimeMillis() + 5000;
            while (caller.getState() != Thread.State.WAITING && System.currentTimeMillis() < deadline) {
                Thread.onSpinWait();
            }
            assertEquals(Thread.State.WAITING, caller.getState(), "the call waits for the EDT");
            caller.interrupt(); // what stop() does to the server's threads
            caller.join(5000);
            assertEquals(true, result[0].isError());
            assertEquals("The call to `mark` was interrupted.", result[0].text());
        } finally {
            releaseEdt.countDown();
            local.stop();
        }
        SwingUtilities.invokeAndWait(() -> { });
        assertFalse(ran.get(), "the queued call is skipped once its caller gave up");
    }

    @Test
    void edtCallInterruptedWhileRunningWaitsForItsResult() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool("work", "editing", "Runs until released.", "{\"type\":\"object\"}", ThreadMark.EDT,
            args -> {
                started.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return ToolResult.ok("worked");
            }));
        McpServer local = new McpServer(0, TOKEN, registry, "");
        try {
            ToolResult[] result = new ToolResult[1];
            boolean[] interruptedAfter = new boolean[1];
            Thread caller = new Thread(() -> {
                result[0] = local.callTool("work", new java.util.LinkedHashMap<String, Object>());
                interruptedAfter[0] = Thread.currentThread().isInterrupted();
            });
            caller.start();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            caller.interrupt(); // the EDT already claimed the call: the caller must not report it as interrupted
            // the caller took the interrupt (its flag is cleared) and waits again, for the running call
            long end = System.currentTimeMillis() + 10_000;
            while (caller.isInterrupted() || caller.getState() != Thread.State.WAITING) {
                assertTrue(System.currentTimeMillis() < end, "the caller never waited again: " + caller.getState());
                Thread.sleep(5);
            }
            assertTrue(caller.isAlive(), "the caller waits for the running call");
            assertNull(result[0], "no answer before the call ends");
            release.countDown();
            caller.join(5000);
            assertFalse(result[0].isError());
            assertEquals("worked", result[0].text());
            assertTrue(interruptedAfter[0], "the interrupt is kept for the caller");
        } finally {
            release.countDown();
            local.stop();
        }
    }

    @Test
    void theHooksRunOnTheEdtAroundEveryCallAndNeverFailIt() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool("edt", "editing", "On the EDT.", "{\"type\":\"object\"}", ThreadMark.EDT, args -> ToolResult.ok("edt")));
        registry.register(new Tool("engine", "verifying", "Off the EDT.", "{\"type\":\"object\"}", ThreadMark.ENGINE, args -> ToolResult.ok("engine")));
        registry.register(new Tool("read", "reading", "Reads on the EDT.", "{\"type\":\"object\"}", ThreadMark.EDT, args -> ToolResult.ok("read")));
        registry.register(new Tool("fails", "editing", "Fails.", "{\"type\":\"object\"}", ThreadMark.EDT,
            args -> { throw new ToolException("No."); }));
        List<Boolean> onEdt = new java.util.concurrent.CopyOnWriteArrayList<>();
        AtomicBoolean throwInHook = new AtomicBoolean(false);
        List<String> hooks = new java.util.concurrent.CopyOnWriteArrayList<>();
        registry.setAfterCall(() -> {
            onEdt.add(SwingUtilities.isEventDispatchThread());
            hooks.add("after");
            if (throwInHook.get()) throw new IllegalStateException("snapshot failed");
        });
        registry.setBeforeCall(() -> {
            onEdt.add(SwingUtilities.isEventDispatchThread());
            hooks.add("before");
            if (throwInHook.get()) throw new IllegalStateException("collecting failed");
        });
        McpServer local = new McpServer(0, TOKEN, registry, "");
        try {
            var noArgs = new java.util.LinkedHashMap<String, Object>();
            assertEquals("edt", local.callTool("edt", noArgs).text());
            assertEquals("engine", local.callTool("engine", noArgs).text());
            assertEquals("No.", local.callTool("fails", noArgs).text());
            assertEquals("read", local.callTool("read", noArgs).text());
            // an EDT tool: before and after; a tool off the EDT: before, before again (the user may have edited meanwhile);
            // a reading tool: only before (it cannot change the net, so the snapshot taken before it still holds)
            assertEquals(List.of("before", "after", "before", "before", "before", "after", "before"), hooks);
            assertEquals(List.of(true, true, true, true, true, true, true), onEdt);

            throwInHook.set(true);
            ToolResult edt = local.callTool("edt", noArgs);
            ToolResult engine = local.callTool("engine", noArgs);
            assertEquals("edt", edt.text());
            assertFalse(edt.isError());
            assertEquals("engine", engine.text());
            assertFalse(engine.isError());
            assertEquals(11, onEdt.size());
        } finally {
            local.stop();
        }
    }

    @Test
    void getContextReportsTheUsersChangesSinceTheLastCallEndToEnd() throws Exception {
        NetDocument doc = net.tapaal.mcp.model.TestNets.introExample();
        IdSource ids = new net.tapaal.mcp.model.TestNets.SequentialIds(doc);
        Workspace ws = new Workspace() {
            @Override
            public NetDocument selected() {
                return doc;
            }

            @Override
            public IdSource ids(NetDocument d) {
                return ids;
            }

            @Override
            public EditorContext context() {
                return new EditorContext(List.of(doc.name()), 0, doc, null, List.of());
            }
        };
        var component = doc.components().get(0);
        ToolRegistry registry = ToolCatalog.build(ws);
        registry.register(new Tool("agentEdit", "editing", "Makes T1 urgent, as an agent edit.", "{\"type\":\"object\"}", ThreadMark.EDT,
            args -> {
                component.getTransitionByName("T1").setUrgent(true);
                return ToolResult.ok("done");
            }));
        McpServer local = new McpServer(0, TOKEN, registry, "");
        try {
            var noArgs = new java.util.LinkedHashMap<String, Object>();
            String first = local.callTool("getContext", noArgs).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", "");
            assertFalse(first.contains("since your last call"), first);

            SwingUtilities.invokeAndWait(() -> component.getTransitionByName("T0").setUrgent(true)); // the user
            String t0 = ids.of(component.getTransitionByName("T0"));
            String second = local.callTool("getContext", noArgs).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", "");
            assertTrue(second.endsWith("Selection: none\n"
                + "Changes by the user since your last call:\n"
                + "  changed transition " + t0 + " T0: urgent no → yes\n"), second);

            assertEquals("done", local.callTool("agentEdit", noArgs).text());
            String third = local.callTool("getContext", noArgs).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", "");
            assertTrue(third.endsWith("Selection: none\nNo changes by the user since your last call.\n"), third);
        } finally {
            local.stop();
        }
    }

    @Test
    void anEngineToolsOwnChangesAreNotReportedButTheUsersChangesDuringItAre() throws Exception {
        NetDocument doc = net.tapaal.mcp.model.TestNets.introExample();
        IdSource ids = new net.tapaal.mcp.model.TestNets.SequentialIds(doc);
        Workspace ws = new Workspace() {
            @Override
            public NetDocument selected() {
                return doc;
            }

            @Override
            public IdSource ids(NetDocument d) {
                return ids;
            }

            @Override
            public EditorContext context() {
                return new EditorContext(List.of(doc.name()), 0, doc, null, List.of());
            }
        };
        var component = doc.components().get(0);
        ToolRegistry registry = ToolCatalog.build(ws);
        // Like randomSteps: runs off the EDT and changes the net in EDT tasks
        registry.register(new Tool("agentSteps", "simulating", "Changes T1, as agent simulation steps.", "{\"type\":\"object\"}",
            ThreadMark.ENGINE, args -> {
                try {
                    SwingUtilities.invokeAndWait(() -> component.getTransitionByName("T1").setUrgent(true));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return ToolResult.ok("stepped");
            }));
        // Like verifyQueries: runs off the EDT and does not change the net; the user edits meanwhile
        registry.register(new Tool("agentWaits", "verifying", "Waits while the user changes T0.", "{\"type\":\"object\"}",
            ThreadMark.ENGINE, args -> {
                try {
                    SwingUtilities.invokeAndWait(() -> component.getTransitionByName("T0").setUrgent(true)); // the user
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return ToolResult.ok("waited");
            }));
        McpServer local = new McpServer(0, TOKEN, registry, "");
        try {
            var noArgs = new java.util.LinkedHashMap<String, Object>();
            local.callTool("getContext", noArgs);

            assertEquals("stepped", local.callTool("agentSteps", noArgs).text());
            String afterSteps = local.callTool("getContext", noArgs).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", "");
            assertTrue(afterSteps.endsWith("No changes by the user since your last call.\n"), afterSteps);

            assertEquals("waited", local.callTool("agentWaits", noArgs).text());
            String t0 = ids.of(component.getTransitionByName("T0"));
            String afterWait = local.callTool("getContext", noArgs).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", "");
            assertTrue(afterWait.contains("changed transition " + t0 + " T0: urgent no → yes"), afterWait);
        } finally {
            local.stop();
        }
    }

    @Test
    void noTabOpenIsAToolErrorEndToEndExceptForGetContext() throws Exception {
        Workspace empty = new Workspace() {
            @Override
            public NetDocument selected() throws ToolException {
                throw new ToolException(ReadingTools.NO_NET);
            }

            @Override
            public PetriNetTab selectedTab() throws ToolException {
                throw new ToolException(ReadingTools.NO_NET);
            }

            @Override
            public IdSource ids(NetDocument doc) {
                throw new AssertionError("no document");
            }

            @Override
            public EditorContext context() throws ToolException {
                throw new ToolException(ReadingTools.NO_NET);
            }
        };
        McpServer local = new McpServer(0, TOKEN, ToolCatalog.build(empty), ToolCatalog.instructions());
        local.start();
        try {
            URI localUri = URI.create("http://127.0.0.1:" + local.port() + "/mcp");
            for (String tool : List.of("getContext", "getModel")) {
                HttpResponse<String> response = send(HttpRequest.newBuilder(localUri)
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + TOKEN)
                    .POST(HttpRequest.BodyPublishers.ofString(callBody(tool, "{}"))).build());
                assertEquals(200, response.statusCode(), response.body());
                Object[] r = toolResult((Map<?, ?>) Json.parse(response.body()));
                if (tool.equals("getContext")) {
                    // no net open is a state to act on: getContext answers, and says to open or create one
                    assertEquals(false, r[1], tool);
                    assertTrue(String.valueOf(r[0]).startsWith("Open tabs: none."), String.valueOf(r[0]));
                } else {
                    assertEquals(true, r[1], tool);
                    assertEquals(ReadingTools.NO_NET, r[0], tool);
                }
            }
        } finally {
            local.stop();
        }
    }

    // ---- security ----

    @Test
    void missingOrWrongTokenIs401() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString(body)).build());
        assertEquals(401, response.statusCode());
        assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElse(""));

        response = send(HttpRequest.newBuilder(uri).header("Authorization", "Bearer wrong").POST(HttpRequest.BodyPublishers.ofString(body)).build());
        assertEquals(401, response.statusCode());
        assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElse(""));

        response = send(HttpRequest.newBuilder(uri).header("Authorization", TOKEN).POST(HttpRequest.BodyPublishers.ofString(body)).build());
        assertEquals(401, response.statusCode());
    }

    @Test
    void foreignOriginIs403AndLocalOriginsAreAccepted() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        for (String origin : List.of("http://evil.example.com", "http://localhost.evil.com", "null", "file://", "http://127.0.0.2:80")) {
            assertEquals(403, send(request(body).header("Origin", origin).build()).statusCode(), origin);
        }
        for (String origin : List.of("http://localhost:5173", "https://localhost", "http://127.0.0.1:" + server.port())) {
            assertEquals(200, send(request(body).header("Origin", origin).build()).statusCode(), origin);
        }
    }

    @Test
    void badHostIs403() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        String good = raw("POST /mcp HTTP/1.1\r\nHost: localhost:" + server.port() + "\r\nAuthorization: Bearer " + TOKEN
            + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body);
        assertTrue(good.startsWith("HTTP/1.1 200"), good);
        String bad = raw("POST /mcp HTTP/1.1\r\nHost: attacker.example:" + server.port() + "\r\nAuthorization: Bearer " + TOKEN
            + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body);
        assertTrue(bad.startsWith("HTTP/1.1 403"), bad);
        String wrongPort = raw("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:1\r\nAuthorization: Bearer " + TOKEN
            + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        assertTrue(wrongPort.startsWith("HTTP/1.1 403"), wrongPort);
    }

    @Test
    void getIs405WithAllowPost() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri).header("Authorization", "Bearer " + TOKEN).GET().build());
        assertEquals(405, response.statusCode());
        assertEquals("POST", response.headers().firstValue("Allow").orElse(""));
    }

    @Test
    void otherPathsAre404() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/other"))
            .header("Authorization", "Bearer " + TOKEN).POST(HttpRequest.BodyPublishers.ofString("{}")).build());
        assertEquals(404, response.statusCode());
    }

    @Test
    void bodyOver4MiBIs413() throws Exception {
        String response = raw("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:" + server.port() + "\r\nAuthorization: Bearer " + TOKEN
            + "\r\nContent-Type: application/json\r\nContent-Length: " + (McpServer.MAX_BODY_BYTES + 1) + "\r\nConnection: close\r\n\r\n");
        assertTrue(response.startsWith("HTTP/1.1 413"), response);
    }

    @Test
    void chunkedBodyOver4MiBIs413() throws Exception {
        // One chunk just over the limit, all of whose bytes the server reads before it answers: nothing is left unread
        // that would make the server's close reset the connection before the answer arrives.
        int size = McpServer.MAX_BODY_BYTES + 1;
        byte[] chunk = new byte[size + 2];
        java.util.Arrays.fill(chunk, (byte) ' ');
        chunk[size] = '\r'; // the chunk's end; no last (empty) chunk follows
        chunk[size + 1] = '\n';
        String response = raw("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:" + server.port() + "\r\nAuthorization: Bearer " + TOKEN
            + "\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
            + Integer.toHexString(size) + "\r\n", chunk);
        assertTrue(response.startsWith("HTTP/1.1 413"), response);
    }

    @Test
    void noCorsHeadersOnAnyStatus() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        String origin = "http://localhost:5173";
        // send() and raw() fail on any Access-Control-* header; this covers every status the endpoint answers with
        assertEquals(200, send(request(body).header("Origin", origin).build()).statusCode());
        assertEquals(401, send(HttpRequest.newBuilder(uri).header("Origin", origin).POST(HttpRequest.BodyPublishers.ofString(body)).build()).statusCode());
        assertEquals(403, send(request(body).header("Origin", "http://evil.example.com").build()).statusCode());
        assertEquals(404, send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/other"))
            .header("Origin", origin).header("Authorization", "Bearer " + TOKEN).POST(HttpRequest.BodyPublishers.ofString(body)).build()).statusCode());
        assertEquals(405, send(HttpRequest.newBuilder(uri).header("Origin", origin).header("Authorization", "Bearer " + TOKEN).GET().build()).statusCode());
        String tooLarge = raw("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:" + server.port() + "\r\nOrigin: " + origin + "\r\nAuthorization: Bearer " + TOKEN
            + "\r\nContent-Type: application/json\r\nContent-Length: " + (McpServer.MAX_BODY_BYTES + 1) + "\r\nConnection: close\r\n\r\n");
        assertTrue(tooLarge.startsWith("HTTP/1.1 413"), tooLarge);
    }

    @Test
    void refusesToBindAnythingButLoopback() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        for (String address : List.of("0.0.0.0", "::", "192.168.1.10")) {
            InetAddress a = InetAddress.getByName(address);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new McpServer(a, 0, TOKEN, registry, ""));
            assertTrue(e.getMessage().contains("only listens on 127.0.0.1"), e.getMessage());
        }
        McpServer loopback = new McpServer(InetAddress.getByName("127.0.0.1"), 0, TOKEN, registry, "");
        loopback.stop();
    }

    @Test
    void emptyTokenIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new McpServer(0, "", new ToolRegistry(), ""));
    }
}
