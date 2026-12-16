package net.tapaal.mcp.server;

import java.awt.Dialog;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.swing.SwingUtilities;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import net.tapaal.TAPAAL;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;

/**
 * The MCP endpoint: JSON-RPC over streamable HTTP, stateless, answering every POST /mcp with application/json. A
 * conversation of TAPAAL's chat panel uses its own address, POST /mcp/c/&lt;key&gt; with the same token: its tool calls
 * then act on that conversation's net ({@link OnEdt#conversation}) instead of the selected tab.
 * <p>
 * It listens on 127.0.0.1 only, requires the bearer token, rejects foreign Origin and Host headers
 * (DNS rebinding), never sends CORS headers, and runs one tool call at a time.
 */
public final class McpServer {
    public static final String PATH = "/mcp";
    /** The start of a chat conversation's address: {@code /mcp/c/<key>}. */
    public static final String CONVERSATION_PATH = PATH + "/c/";
    private static final java.util.regex.Pattern CONVERSATION_KEY = java.util.regex.Pattern.compile("[A-Za-z0-9]{16,64}");
    public static final List<String> PROTOCOL_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");
    public static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    public static final long DEFAULT_BUSY_WAIT_MILLIS = 5000;
    public static final String BUSY_MESSAGE = "TAPAAL is busy with another tool call; try again in a moment.";
    public static final String STOPPED_MESSAGE = "The user stopped the agent in TAPAAL. Do not retry; ask the user how to continue.";

    private static final InetAddress LOOPBACK = loopback();
    private static final int THREADS = 4;

    private final ToolRegistry registry;
    private final byte[] expectedAuthorization;
    private final String instructions;
    private final HttpServer http;
    private final ExecutorService executor;
    private final ReentrantLock callLock = new ReentrantLock(true);
    private final AgentActivity activity;
    private final String token;
    /** The activity of the tool call running on this thread, for {@link #stopRequested()}. */
    private static final ThreadLocal<AgentActivity> CALLING = new ThreadLocal<>();
    private volatile long busyWaitMillis = DEFAULT_BUSY_WAIT_MILLIS;
    /**
     * For the key of a chat conversation's address: why its calls are refused (it has ended), or null. Set by
     * {@link McpServerController}; by default every key is taken.
     */
    volatile java.util.function.Function<String, String> conversationCheck = key -> null;
    /** Returns the title of a visible modal dialog, or null when there is none. Replaceable for tests. */
    volatile Supplier<String> modalDialogProbe = McpServer::visibleModalDialog;
    /** How long a call that may change something waits for TAPAAL's modal dialog to close before it is refused. */
    public static final long DIALOG_WAIT_MILLIS = 60_000;
    /** {@link #DIALOG_WAIT_MILLIS}; shorter in tests. */
    volatile long dialogWaitMillis = DIALOG_WAIT_MILLIS;
    /**
     * Whether a tool only reads (neither the net nor the window changes), so that it runs while TAPAAL shows a modal
     * dialog, which applies its changes only on OK. Set by {@link McpServerController}; by default no tool.
     */
    volatile java.util.function.Predicate<Tool> readsOnly = tool -> false;
    /** An EDT step that did not run because a modal dialog showed again: the call waits once more. */
    private static final ToolResult DIALOG_SHOWN = ToolResult.error("a dialog showed");

    /** Binds 127.0.0.1:{@code port} (0 picks a free port). Call {@link #start()} to begin serving. */
    public McpServer(int port, String token, ToolRegistry registry, String instructions) throws IOException {
        this(LOOPBACK, port, token, registry, instructions, new AgentActivity());
    }

    /** Like {@link #McpServer(int, String, ToolRegistry, String)}, recording the calls in {@code activity}. */
    public McpServer(int port, String token, ToolRegistry registry, String instructions, AgentActivity activity) throws IOException {
        this(LOOPBACK, port, token, registry, instructions, activity);
    }

    /**
     * Like {@link #McpServer(int, String, ToolRegistry, String)} but with an explicit address, which must be 127.0.0.1.
     *
     * @throws IllegalArgumentException for any other address, or an empty token
     * @throws java.net.BindException   if the port is in use
     */
    public McpServer(InetAddress bindAddress, int port, String token, ToolRegistry registry, String instructions) throws IOException {
        this(bindAddress, port, token, registry, instructions, new AgentActivity());
    }

    private McpServer(InetAddress bindAddress, int port, String token, ToolRegistry registry, String instructions,
                      AgentActivity activity) throws IOException {
        if (!LOOPBACK.equals(bindAddress)) {
            throw new IllegalArgumentException("The agent endpoint only listens on 127.0.0.1; refusing to bind to "
                + (bindAddress == null ? "null" : bindAddress.getHostAddress()) + ".");
        }
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("The agent endpoint needs a non-empty token.");
        }
        this.registry = registry;
        this.activity = activity;
        this.token = token;
        this.expectedAuthorization = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        this.instructions = instructions == null ? "" : instructions;
        this.http = HttpServer.create(new InetSocketAddress(bindAddress, port), 16);
        AtomicInteger threadCount = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(THREADS, r -> {
            Thread t = new Thread(r, "tapaal-mcp-" + threadCount.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        http.setExecutor(executor);
        http.createContext("/", this::handle);
    }

    public void start() {
        http.start();
    }

    public void stop() {
        http.stop(0);
        executor.shutdownNow();
    }

    /** The port actually bound. */
    public int port() {
        return http.getAddress().getPort();
    }

    /** While set, every tools/call answers {@link #STOPPED_MESSAGE} without running anything. */
    public AtomicBoolean stopped() {
        return activity.stoppedFlag();
    }

    /** The calls this endpoint answered, the call running now, and the stop flag. */
    public AgentActivity activity() {
        return activity;
    }

    /**
     * Whether the user stopped the agent while the tool call running on this thread goes on; a long tool (randomSteps)
     * checks it between its steps. False outside a tool call.
     */
    public static boolean stopRequested() {
        AgentActivity a = CALLING.get();
        return a != null && a.isStopped();
    }

    /** How long a tools/call waits for the running one to finish before answering {@link #BUSY_MESSAGE}. */
    public void setBusyWaitMillis(long millis) {
        this.busyWaitMillis = millis;
    }

    // ---- HTTP ----

    private void handle(HttpExchange exchange) {
        try {
            Headers headers = exchange.getRequestHeaders();
            if (!hostAllowed(headers.getFirst("Host"))) {
                sendText(exchange, 403, "Forbidden: the Host header must be 127.0.0.1:" + port() + " or localhost:" + port() + ".");
                return;
            }
            String origin = headers.getFirst("Origin");
            if (origin != null && !originAllowed(origin)) {
                sendText(exchange, 403, "Forbidden: requests from origin " + origin + " are not allowed.");
                return;
            }
            String path = exchange.getRequestURI().getRawPath();
            String conversation = conversationKey(path);
            if (!PATH.equals(path) && conversation == null) {
                sendText(exchange, 404, "Not found. The TAPAAL agent endpoint is POST " + PATH + ".");
                return;
            }
            if (!authorized(headers.getFirst("Authorization"))) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                sendText(exchange, 401, "Missing or wrong bearer token. Copy the connection setup from Tools > Connect an AI agent in TAPAAL.");
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "POST");
                sendText(exchange, 405, "Method not allowed. Use POST " + PATH + ".");
                return;
            }
            String body = readBody(exchange);
            if (body == null) {
                sendText(exchange, 413, "Request body is larger than " + MAX_BODY_BYTES + " bytes.");
                return;
            }
            Reply reply = OnEdt.inConversation(conversation, () -> process(body));
            if (reply.json == null) {
                exchange.sendResponseHeaders(reply.status, -1);
            } else {
                send(exchange, reply.status, "application/json", reply.json);
            }
        } catch (Exception e) {
            e.printStackTrace();
            try {
                sendText(exchange, 500, "Internal error in TAPAAL's agent endpoint.");
            } catch (IOException | RuntimeException ignored) {
                // The response may already have been started; nothing more can be sent.
            }
        } finally {
            exchange.close();
        }
    }

    /** The conversation key of {@code /mcp/c/<key>}, or null for any other path. */
    static String conversationKey(String path) {
        if (path == null || !path.startsWith(CONVERSATION_PATH)) return null;
        String key = path.substring(CONVERSATION_PATH.length());
        return CONVERSATION_KEY.matcher(key).matches() ? key : null;
    }

    /** Whether {@code key} can be a conversation's key in the endpoint's address. */
    public static boolean isConversationKey(String key) {
        return key != null && CONVERSATION_KEY.matcher(key).matches();
    }

    private boolean hostAllowed(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("127.0.0.1:" + port()) || h.equals("localhost:" + port());
    }

    static boolean originAllowed(String origin) {
        try {
            URI uri = new URI(origin);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null && host != null
                && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1"));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private boolean authorized(String authorization) {
        if (authorization == null) return false;
        return MessageDigest.isEqual(expectedAuthorization, authorization.getBytes(StandardCharsets.UTF_8));
    }

    /** The body as UTF-8, or null when it exceeds {@link #MAX_BODY_BYTES}. */
    private static String readBody(HttpExchange exchange) throws IOException {
        String length = exchange.getRequestHeaders().getFirst("Content-Length");
        if (length != null) {
            try {
                if (Long.parseLong(length.trim()) > MAX_BODY_BYTES) return null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        InputStream in = exchange.getRequestBody();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            if (out.size() > MAX_BODY_BYTES) return null;
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static void sendText(HttpExchange exchange, int status, String text) throws IOException {
        send(exchange, status, "text/plain; charset=utf-8", text);
    }

    private static void send(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    // ---- JSON-RPC ----

    /** HTTP status and JSON body; a null body means 202 Accepted with no body. */
    private static final class Reply {
        final int status;
        final String json;

        Reply(int status, String json) {
            this.status = status;
            this.json = json;
        }
    }

    private static final Reply ACCEPTED = new Reply(202, null);

    private Reply process(String body) {
        Object message;
        try {
            message = Json.parse(body);
        } catch (Json.ParseException e) {
            return error(400, null, -32700, "Parse error: " + e.getMessage());
        }
        if (message instanceof List) {
            return error(400, null, -32600, "Batch requests are not supported. Send one JSON-RPC message per HTTP request.");
        }
        if (!(message instanceof Map)) {
            return error(400, null, -32600, "Invalid request: expected a JSON-RPC 2.0 object.");
        }
        Map<?, ?> m = (Map<?, ?>) message;
        Object method = m.get("method");
        if (method == null && (m.containsKey("result") || m.containsKey("error"))) {
            return ACCEPTED; // a response from the client; nothing to answer
        }
        Object id = m.get("id");
        if (id != null && !(id instanceof String) && !(id instanceof Long)) {
            return error(400, null, -32600, "Invalid request: \"id\" must be a string or an integer.");
        }
        if (m.containsKey("id") && id == null) {
            return error(400, null, -32600, "Invalid request: \"id\" must not be null.");
        }
        if (!"2.0".equals(m.get("jsonrpc")) || !(method instanceof String)) {
            return error(400, id, -32600, "Invalid request: a JSON-RPC 2.0 message needs \"jsonrpc\": \"2.0\" and a string \"method\".");
        }
        if (!m.containsKey("id")) {
            return ACCEPTED; // notification, e.g. notifications/initialized
        }
        Object params = m.get("params");
        if (params != null && !(params instanceof Map)) {
            return error(200, id, -32602, "Invalid params: \"params\" must be an object.");
        }
        Map<?, ?> p = params == null ? Map.of() : (Map<?, ?>) params;
        if (!"initialize".equals(method) || !isConnectionTest(p)) {
            activity.contact("initialize".equals(method) ? clientName(p) : null);
        }
        switch ((String) method) {
            case "initialize":
                return result(id, initialize(p));
            case "ping":
                return result(id, new LinkedHashMap<>());
            case "tools/list":
                return result(id, listTools());
            case "tools/call":
                Object name = p.get("name");
                if (!(name instanceof String)) {
                    return error(200, id, -32602, "Invalid params: tools/call needs a string \"name\".");
                }
                Object arguments = p.get("arguments");
                ToolResult r = callTool((String) name, arguments == null ? new LinkedHashMap<String, Object>() : arguments);
                return result(id, toolResult(r));
            default:
                return error(200, id, -32601, "Method not found: " + method + ".");
        }
    }

    private Map<String, Object> initialize(Map<?, ?> params) {
        Object requested = params.get("protocolVersion");
        String version = requested instanceof String && PROTOCOL_VERSIONS.contains(requested) ? (String) requested : PROTOCOL_VERSIONS.get(0);
        Map<String, Object> tools = new LinkedHashMap<>();
        tools.put("listChanged", false);
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("tools", tools);
        Map<String, Object> serverInfo = new LinkedHashMap<>();
        serverInfo.put("name", "tapaal");
        serverInfo.put("version", TAPAAL.VERSION);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", version);
        result.put("capabilities", capabilities);
        result.put("serverInfo", serverInfo);
        if (!instructions.isEmpty()) {
            result.put("instructions", instructions);
        }
        return result;
    }

    Map<String, Object> listTools() {
        List<Object> list = new ArrayList<>();
        for (Tool tool : registry.all()) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("name", tool.name());
            t.put("description", tool.description());
            t.put("inputSchema", registry.inputSchema(tool.name()));
            Map<String, Object> annotations = ToolCatalog.annotations(tool.name());
            if (annotations != null) t.put("annotations", annotations);
            list.add(t);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tools", list);
        return result;
    }

    private static Map<String, Object> toolResult(ToolResult r) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "text");
        content.put("text", r.text() == null ? "" : r.text());
        List<Object> blocks = new ArrayList<>();
        blocks.add(content);
        for (ToolResult.Image image : r.images()) {
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("type", "image");
            block.put("data", java.util.Base64.getEncoder().encodeToString(image.data()));
            block.put("mimeType", image.mimeType());
            blocks.add(block);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", blocks);
        result.put("isError", r.isError());
        return result;
    }

    private static Reply result(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return new Reply(200, Json.write(response));
    }

    private static Reply error(int status, Object id, int code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return new Reply(status, Json.write(response));
    }

    /** The client name an initialize request gives, or null. */
    private static String clientName(Map<?, ?> params) {
        Object info = params.get("clientInfo");
        Object name = info instanceof Map ? ((Map<?, ?>) info).get("name") : null;
        return name instanceof String ? (String) name : null;
    }

    /** The Connect an AI agent dialog's Test connection, which must not show as an agent having connected. */
    private static boolean isConnectionTest(Map<?, ?> params) {
        return CONNECTION_TEST_CLIENT.equals(clientName(params));
    }

    /** The client name of the Connect an AI agent dialog's Test connection. */
    public static final String CONNECTION_TEST_CLIENT = "tapaal-connection-test";

    // ---- Tool calls ----

    /**
     * Runs the tool call and records it in the activity log (with no token in what is recorded); an error answer has the
     * token masked too.
     */
    ToolResult callTool(String name, Object arguments) {
        long startedAt = System.currentTimeMillis();
        long[] began = {0};
        AgentActivity outer = CALLING.get();
        CALLING.set(activity);
        ToolResult result = null;
        try {
            result = runTool(name, arguments, began);
            // an error may quote what it was given, e.g. a path or text holding the token: never send the token back
            if (result != null && result.isError() && result.text() != null && result.text().contains(token)) {
                result = ToolResult.error(redact(result.text()));
            }
            return result;
        } finally {
            if (outer == null) CALLING.remove(); else CALLING.set(outer);
            // A call turned away before it ran (busy, stopped, unknown) is logged with no duration.
            long millis = began[0] == 0 ? 0 : (System.nanoTime() - began[0]) / 1_000_000;
            String text = result == null ? "The call failed unexpectedly." : result.text() == null ? "" : result.text();
            String net = "";
            List<String> lines = text.lines().collect(Collectors.toList());
            int first = 0;
            if (!lines.isEmpty() && lines.get(0).startsWith("Net: ")) {
                net = lines.get(0).substring("Net: ".length());
                first = 1;
            }
            String line = lines.stream().skip(first).filter(l -> !l.isBlank()).findFirst().orElse("");
            activity.end(new AgentActivity.Call(startedAt, name, redact(net), summary(arguments),
                millis, redact(shorten(line, AgentActivity.RESULT_CHARS)), result == null || result.isError()), began[0] != 0);
        }
    }

    /** The arguments as one line of JSON, shortened, without the token. */
    private String summary(Object arguments) {
        String json;
        try {
            json = arguments == null ? "{}" : Json.write(arguments);
        } catch (RuntimeException e) {
            json = String.valueOf(arguments);
        }
        return shorten(redact(json.replaceAll("\\s+", " ")), AgentActivity.ARGUMENTS_CHARS);
    }

    private String redact(String text) {
        return text.replace(token, "••••");
    }

    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    /** Runs the call; {@code began[0]} is set to its start (nanoTime) once it holds the call lock and runs. */
    private ToolResult runTool(String name, Object arguments, long[] began) {
        if (stopped().get()) {
            return ToolResult.ok(STOPPED_MESSAGE);
        }
        String conversation = OnEdt.conversation();
        String ended = conversation == null ? null : conversationCheck.apply(conversation);
        if (ended != null) return ToolResult.error(ended);
        Tool tool = registry.get(name);
        if (tool == null) {
            List<Tool> all = registry.all();
            if (all.isEmpty()) {
                return ToolResult.error("Unknown tool `" + name + "`. TAPAAL offers no tools right now.");
            }
            String names = all.stream().map(t -> "`" + t.name() + "`").collect(Collectors.joining(", "));
            return ToolResult.error("Unknown tool `" + name + "`. The tools are " + names + ".");
        }
        List<String> errors = JsonSchema.validateArguments(registry.inputSchema(name), arguments);
        if (!errors.isEmpty()) {
            return ToolResult.error(String.join("\n", errors));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> args = (Map<String, Object>) arguments;

        boolean locked;
        try {
            locked = callLock.tryLock(busyWaitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.error(BUSY_MESSAGE);
        }
        if (!locked) {
            return ToolResult.error(BUSY_MESSAGE);
        }
        try {
            if (stopped().get()) {
                return ToolResult.ok(STOPPED_MESSAGE);
            }
            began[0] = System.nanoTime();
            activity.begin(name);
            OnEdt.DialogGate gate = gate(tool);
            if (tool.mark() == ThreadMark.EDT) {
                return runOnEdt(tool, args, gate);
            }
            // The user may edit while this tool runs, so their changes are kept before it. Afterwards a tool that
            // changes the net itself (simulating, editing) takes the snapshot, so its own changes are not reported as
            // the user's; any other tool (verifying) keeps the user's changes made while it ran. A tool whose EDT part
            // goes through OnEdt.call (importQueries, importTrace) runs both hooks again in that same EDT task, so no
            // user edit can come between them and its change.
            onEdt(this::beforeCall);
            Runnable after = changesTheNet(tool) ? () -> afterCall(tool) : this::beforeCall;
            OnEdt.Hooks hooks = new OnEdt.Hooks(this::beforeCall, after);
            ToolResult result = OnEdt.withHooks(hooks, gate, () -> invoke(tool, args));
            if (!hooks.used()) onEdt(after);
            return result;
        } finally {
            callLock.unlock();
        }
    }

    /** Runs {@code hook} on the EDT, in this call's conversation, and waits for it, unless this thread is interrupted. */
    private static void onEdt(Runnable hook) {
        if (SwingUtilities.isEventDispatchThread()) {
            hook.run();
        } else if (!Thread.currentThread().isInterrupted()) {
            String key = OnEdt.conversation();
            try {
                SwingUtilities.invokeAndWait(() -> OnEdt.inConversation(key, () -> {
                    hook.run();
                    return null;
                }));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (InvocationTargetException e) {
                e.getCause().printStackTrace(); // the hooks catch everything; never fail the call
            }
        }
    }

    /** Runs the registry's before-call hook (keeping the user's changes); on the EDT, never failing the call. */
    private void beforeCall() {
        try {
            registry.beforeCall().run();
        } catch (Throwable t) {
            System.err.println("Keeping the user's changes failed:");
            t.printStackTrace();
        }
    }

    /** Whether a tool can change the net or the simulation, so that its own changes must not count as the user's. */
    private static boolean changesTheNet(Tool tool) {
        return "simulating".equals(tool.group()) || "editing".equals(tool.group());
    }

    /**
     * Runs the registry's after-call hook (the snapshot of the user's changes); on the EDT, never failing the call. Not
     * after a reading tool: it cannot change the net, and no user edit can come between the before-call hook and it.
     */
    private void afterCall(Tool tool) {
        if (ReadingTools.GROUP.equals(tool.group())) return;
        try {
            registry.afterCall().run();
        } catch (Throwable t) {
            System.err.println("Taking the snapshot for tracking the user's changes failed:");
            t.printStackTrace();
        }
    }

    private static final int PENDING = 0;
    private static final int RUNNING = 1;
    private static final int ABANDONED = 2;

    /**
     * Runs an EDT tool and then the after-call hook in one EDT task, so no user edit can slip in between. A caller that
     * is interrupted while the task is still queued abandons it (it then never runs) and answers "interrupted"; once the
     * EDT has claimed the task, the caller waits for its result, so a call that ran is never reported as interrupted.
     */
    private ToolResult runOnEdt(Tool tool, Map<String, Object> args, OnEdt.DialogGate gate) {
        if (SwingUtilities.isEventDispatchThread()) {
            String dialog = gate.dialogNow(); // on the EDT nothing can wait
            if (dialog != null) return ToolResult.error("TAPAAL is showing a " + dialog + ". Close it and try again.");
            beforeCall();
            ToolResult result = invoke(tool, args);
            afterCall(tool);
            return result;
        }
        while (true) {
            try {
                gate.awaitNoDialog();
            } catch (ToolException e) {
                return ToolResult.error(e.getMessage());
            }
            ToolResult result = runOnEdtOnce(tool, args, gate);
            if (result != DIALOG_SHOWN) return result;
        }
    }

    /**
     * For a call that may change something: waits, off the EDT, while TAPAAL shows a modal dialog (the user may be
     * choosing a file), noting it in the activity log, then checks again on the EDT in the same task that runs the tool.
     * Reading tools run at once.
     */
    private OnEdt.DialogGate gate(Tool tool) {
        if (readsOnly.test(tool)) return OnEdt.DialogGate.NONE;
        long waitMillis = dialogWaitMillis;
        long end = System.currentTimeMillis() + waitMillis;
        return new OnEdt.DialogGate() {
            @Override
            public void awaitNoDialog() throws ToolException {
                String dialog = modalDialogProbe.get();
                if (dialog == null) return;
                activity.waiting(tool.name(), "waiting for TAPAAL's " + dialog + " to close");
                try {
                    while (dialog != null) {
                        if (stopped().get()) throw new ToolException(STOPPED_MESSAGE);
                        if (System.currentTimeMillis() >= end) throw new ToolException(dialogStayedOpen(dialog, waitMillis));
                        Thread.sleep(Math.max(1, Math.min(100, end - System.currentTimeMillis())));
                        dialog = modalDialogProbe.get();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ToolException("The call to `" + tool.name() + "` was interrupted.");
                } finally {
                    activity.waiting(tool.name(), null);
                }
            }

            @Override
            public String dialogNow() {
                return modalDialogProbe.get();
            }
        };
    }

    /** The refusal of a call after TAPAAL's {@code dialog} stayed open for {@code millis}. */
    public static String dialogStayedOpen(String dialog, long millis) {
        return "TAPAAL is showing a " + dialog + " and it stayed open for " + Math.round(millis / 1000.0) + " s; ask the user to "
            + "close it, then try again.";
    }

    /** One try of {@link #runOnEdt}: {@link #DIALOG_SHOWN} when a modal dialog showed again before the tool ran. */
    private ToolResult runOnEdtOnce(Tool tool, Map<String, Object> args, OnEdt.DialogGate gate) {
        AtomicInteger state = new AtomicInteger(PENDING);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ToolResult> out = new AtomicReference<>();
        String key = OnEdt.conversation();
        SwingUtilities.invokeLater(() -> {
            if (!state.compareAndSet(PENDING, RUNNING)) return;
            try {
                OnEdt.inConversation(key, () -> {
                    if (gate.dialogNow() != null) { // it showed meanwhile: wait again, nothing ran
                        out.set(DIALOG_SHOWN);
                        return null;
                    }
                    beforeCall();
                    out.set(invoke(tool, args));
                    afterCall(tool);
                    return null;
                });
            } catch (Throwable t) {
                out.set(unexpected(tool, t));
            } finally {
                done.countDown();
            }
        });
        try {
            done.await();
        } catch (InterruptedException e) {
            if (state.compareAndSet(PENDING, ABANDONED)) {
                Thread.currentThread().interrupt();
                return ToolResult.error("The call to `" + tool.name() + "` was interrupted.");
            }
            awaitUninterruptibly(done);
            Thread.currentThread().interrupt();
        }
        return out.get();
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static ToolResult invoke(Tool tool, Map<String, Object> args) {
        try {
            ToolResult r = tool.handler().call(args);
            if (r == null) {
                return ToolResult.error("The tool `" + tool.name() + "` returned no result. This is a bug in TAPAAL.");
            }
            return r;
        } catch (ToolException e) {
            return ToolResult.error(e.getMessage() == null ? "The tool `" + tool.name() + "` failed." : e.getMessage());
        } catch (Throwable t) {
            return unexpected(tool, t);
        }
    }

    private static ToolResult unexpected(Tool tool, Throwable t) {
        System.err.println("Agent tool " + tool.name() + " failed:");
        t.printStackTrace();
        String detail = t.getClass().getSimpleName();
        if (t.getMessage() != null && !t.getMessage().isBlank()) {
            detail += ": " + t.getMessage().strip().lines().findFirst().orElse("");
        }
        return ToolResult.error("The tool `" + tool.name() + "` failed unexpectedly (" + detail
            + "). This is a bug in TAPAAL; the details are in TAPAAL's log.");
    }

    /**
     * The visible modal dialog of TAPAAL, as the answers name it after "a": "file dialog (Open or Save)" for the file
     * chooser (its title is blank on macOS), "dialog" for another one without a title, else "dialog ("<title>")"; null when
     * none is shown (always null headless).
     */
    public static String visibleModalDialog() {
        if (GraphicsEnvironment.isHeadless()) {
            return null;
        }
        for (Window w : Window.getWindows()) {
            if (w instanceof Dialog d && w.isVisible() && d.isModal()) return describe(d);
        }
        return null;
    }

    /** How {@link #visibleModalDialog} names {@code dialog}. */
    static String describe(Dialog dialog) {
        if (dialog instanceof java.awt.FileDialog) return "file dialog (Open or Save)";
        String title = dialog.getTitle();
        return title == null || title.isBlank() ? "dialog" : "dialog (\"" + title + "\")";
    }

    private static InetAddress loopback() {
        try {
            return InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The only address the endpoint listens on. */
    public static InetAddress loopbackAddress() {
        return LOOPBACK;
    }
}
