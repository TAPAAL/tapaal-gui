package net.tapaal.mcp.acp;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.tapaal.mcp.acp.ChatModel.AuthMethod;
import net.tapaal.mcp.acp.ChatModel.Note;
import net.tapaal.mcp.acp.ChatModel.Option;
import net.tapaal.mcp.acp.ChatModel.Permission;
import net.tapaal.mcp.acp.ChatModel.State;

/**
 * One conversation with an Agent Client Protocol agent, shown in a {@link ChatModel}: starts the agent, initializes
 * (with no file system or terminal capabilities), opens a session that gives the agent TAPAAL's MCP endpoint, sends the
 * user's prompts, cancels, answers permission requests (refusing file changes and commands when so set) and asks the
 * user to log in when the agent needs it.
 * <p>
 * The endpoint's bearer token goes to the agent only inside session/new, over its stdin. It is masked in everything
 * the model shows, including the agent's stderr.
 * <p>
 * All methods and all changes of the model run on the {@code events} executor (the EDT in TAPAAL).
 */
public final class AcpSession {
    /** The ACP version TAPAAL speaks. */
    public static final long PROTOCOL_VERSION = 1;
    /** JSON-RPC error code of an agent that needs the user to log in first. */
    public static final long AUTH_REQUIRED = -32000;
    /** Tool call kinds that change files or run commands, refused while {@link Launch#refuseChanges()} is set. */
    public static final Set<String> CHANGING_KINDS = Set.of("edit", "delete", "move", "execute");
    public static final String REFUSED_SUFFIX = " (TAPAAL does not let the agent change files or run commands)";
    /** How long the agent may take to start and to open a session (npx may first download the adapter). */
    public static final long STARTUP_TIMEOUT_MILLIS = 120_000;
    /** How long the agent may take to answer initialize: a first start through npx may download the adapter. */
    public static final long INITIALIZE_TIMEOUT_MILLIS = 300_000;
    /** After how long without an answer to initialize the user is told the agent is still starting. */
    public static final long STILL_STARTING_MILLIS = 15_000;
    /** The title of a tool call of TAPAAL's own MCP server, as an agent names it; group 1 is the tool's name. */
    private static final Pattern TAPAAL_TOOL = Pattern.compile("^mcp__tapaal__([A-Za-z_]+)$");

    /**
     * How to start the agent.
     *
     * @param command       the program and its arguments
     * @param folder        the agent's working folder (also the session's cwd)
     * @param label         the agent's name until it tells its own
     * @param mcpUrl        TAPAAL's MCP endpoint, or null when it is off
     * @param token         the endpoint's bearer token
     * @param refuseChanges whether to refuse the agent's requests to edit, delete or move files or run commands
     * @param tapaalTools   the names of the tools TAPAAL's endpoint offers (their edits of the net are not refused)
     */
    public record Launch(List<String> command, File folder, String label, String mcpUrl, String token, boolean refuseChanges,
                         Set<String> tapaalTools) {
        public Launch(List<String> command, File folder, String label, String mcpUrl, String token, boolean refuseChanges) {
            this(command, folder, label, mcpUrl, token, refuseChanges, Set.of());
        }

        public Launch {
            tapaalTools = tapaalTools == null ? Set.of() : Set.copyOf(tapaalTools);
        }

        @Override
        public String toString() {
            return "Launch" + command + " in " + folder; // never the token
        }
    }

    /** Starts the agent; replaceable in tests. */
    public interface Starter {
        AcpConnection start(List<String> command, File folder, AcpConnection.Handler handler, List<String> secrets) throws IOException;
    }

    private final ChatModel model;
    private final Executor events;
    private final Starter starter;
    private final Map<Object, AcpConnection.Incoming> permissionRequests = new HashMap<>();
    private Launch launch;
    private AcpConnection connection;
    private boolean closing;
    private boolean initialized;
    private boolean mcpHttp;
    private List<AuthMethod> authMethods = List.of();
    private String sessionId;
    private String queuedPrompt;
    private boolean turnRunning;
    private int nextPermissionKey;
    private boolean refuseChanges = true;
    private long startupTimeoutMillis = STARTUP_TIMEOUT_MILLIS;
    private long initializeTimeoutMillis = INITIALIZE_TIMEOUT_MILLIS;
    private long stillStartingMillis = STILL_STARTING_MILLIS;
    /** The names of the agent's session modes, by id, as session/new listed them. */
    private Map<String, String> modeNames = Map.of();

    public AcpSession(ChatModel model, Executor events) {
        this(model, events, AcpConnection::start);
    }

    public AcpSession(ChatModel model, Executor events, Starter starter) {
        this.model = model;
        this.events = events;
        this.starter = starter;
    }

    public ChatModel model() {
        return model;
    }

    /** What the agent was started with, or null before {@link #start}. */
    public Launch launch() {
        return launch;
    }

    /** Whether the agent process runs (it may still be starting). */
    public boolean isAlive() {
        return connection != null && !closing && connection.isAlive();
    }

    /** Changes the refusal of file changes and commands for the requests still to come. */
    public void setRefuseChanges(boolean refuse) {
        refuseChanges = refuse;
    }

    /** For tests: shorter waits for the agent to start (initialize, its still-starting note, and session/new). */
    void setStartupTimeouts(long initializeMillis, long stillStartingMillis, long sessionMillis) {
        this.initializeTimeoutMillis = initializeMillis;
        this.stillStartingMillis = stillStartingMillis;
        this.startupTimeoutMillis = sessionMillis;
    }

    public boolean isTurnRunning() {
        return turnRunning;
    }

    public String sessionId() {
        return sessionId;
    }

    /** Starts the agent and opens a session; the model shows how it goes. Ends a running agent first. */
    public void start(Launch launch) {
        if (connection != null) close();
        this.launch = launch;
        refuseChanges = launch.refuseChanges();
        closing = false;
        initialized = false;
        sessionId = null;
        turnRunning = false;
        String token = launch.token();
        model.setRedactor(text -> token == null || token.isEmpty() ? text : text.replace(token, AcpConnection.MASK));
        model.setAgentName(launch.label());
        model.setState(State.STARTING);
        AcpConnection started;
        Bound handler = new Bound();
        try {
            started = starter.start(launch.command(), launch.folder(), handler,
                token == null || token.isEmpty() ? List.of() : List.of(token));
        } catch (IOException | RuntimeException e) {
            model.addNote(Note.Level.ERROR, "TAPAAL could not start the agent: " + message(e), null);
            model.setState(State.ERROR);
            return;
        }
        handler.mine = started;
        started.addSecret(token);
        connection = started;
        Map<String, Object> clientInfo = new LinkedHashMap<>();
        clientInfo.put("name", "tapaal");
        clientInfo.put("title", "TAPAAL");
        clientInfo.put("version", version());
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        // No fs and no terminal: the agent must not read or write the user's files or run commands through TAPAAL.
        params.put("clientCapabilities", new LinkedHashMap<>());
        params.put("clientInfo", clientInfo);
        call(started, "initialize", params, initializeTimeoutMillis, this::initialized, e -> failed("The agent did not start", e));
        java.util.concurrent.CompletableFuture.delayedExecutor(stillStartingMillis, TimeUnit.MILLISECONDS).execute(() -> {
            try {
                events.execute(() -> {
                    if (connection == started && !closing && !initialized) {
                        model.addNote(Note.Level.INFO, "Still starting the agent… (a first start may download it)", null);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException gone) {
                // the events executor ended (TAPAAL never ends the EDT; tests do)
            }
        });
    }

    private static String version() {
        try {
            return net.tapaal.TAPAAL.VERSION;
        } catch (Throwable notAvailable) {
            return "unknown";
        }
    }

    /**
     * Passes the connection's events to the events executor, dropping those of a connection that is no longer the
     * current one. The events run after {@link #start} returned (both on the executor), so {@code mine} is set by then.
     */
    private final class Bound implements AcpConnection.Handler {
        AcpConnection mine;

        private boolean current() {
            return mine != null && mine == connection;
        }

        @Override
        public void notification(String method, Map<String, Object> params) {
            events.execute(() -> {
                if (current()) onNotification(method, params);
            });
        }

        @Override
        public void request(AcpConnection.Incoming request) {
            events.execute(() -> {
                if (current()) onRequest(request);
                else request.error(-32603, "This conversation ended.");
            });
        }

        @Override
        public void closed(Integer exitCode) {
            events.execute(() -> {
                if (current()) onClosed(exitCode);
            });
        }
    }

    /** Sends a request; its answer is handled on the events executor, if the connection is still the current one. */
    private void call(AcpConnection on, String method, Map<String, Object> params, Consumer<Object> ok, Consumer<Throwable> failed) {
        call(on, method, params, 0, ok, failed);
    }

    /** {@link #call} that gives up after {@code timeoutMillis} (0: waits as long as it takes), saying so with stderr. */
    private void call(AcpConnection on, String method, Map<String, Object> params, long timeoutMillis, Consumer<Object> ok,
                      Consumer<Throwable> failed) {
        var answer = on.request(method, params);
        if (timeoutMillis > 0) answer = answer.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS);
        answer.whenComplete((result, error) -> events.execute(() -> {
            if (on != connection || closing) return;
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            // The agent ended: onClosed tells the user, with its last output.
            if (cause instanceof IOException && !on.isAlive()) return;
            if (cause instanceof TimeoutException) {
                String stderr = on.stderrTail();
                model.addNote(Note.Level.ERROR, "The agent did not answer " + method + " within " + timeoutMillis / 1000
                    + " seconds, so TAPAAL stopped it. Check the ACP command in Tools > Connect an AI agent.",
                    stderr.isBlank() ? null : stderr);
                endWith(State.ERROR);
                return;
            }
            if (cause != null) failed.accept(cause);
            else ok.accept(result);
        }));
    }

    private void initialized(Object result) {
        Map<?, ?> r = result instanceof Map<?, ?> m ? m : Map.of();
        Object version = r.get("protocolVersion");
        if (!(version instanceof Number n) || n.longValue() != PROTOCOL_VERSION) {
            model.addNote(Note.Level.ERROR, "The agent speaks version " + version + " of the Agent Client Protocol; TAPAAL "
                + "speaks version " + PROTOCOL_VERSION + ". Update the agent or its ACP adapter, or run it in a terminal "
                + "(Tools > Connect an AI agent).", null);
            endWith(State.ERROR);
            return;
        }
        initialized = true;
        if (r.get("agentInfo") instanceof Map<?, ?> info) {
            Object name = info.get("title") instanceof String t && !t.isBlank() ? t : info.get("name");
            if (name instanceof String s && !s.isBlank()) model.setAgentName(s);
        }
        mcpHttp = r.get("agentCapabilities") instanceof Map<?, ?> caps
            && caps.get("mcpCapabilities") instanceof Map<?, ?> mcp && Boolean.TRUE.equals(mcp.get("http"));
        List<AuthMethod> methods = new ArrayList<>();
        if (r.get("authMethods") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && m.get("id") instanceof String id) {
                    String name = m.get("name") instanceof String s ? s : id;
                    String description = m.get("description") instanceof String s ? s : "";
                    methods.add(new AuthMethod(id, name, description, "terminal".equals(m.get("type"))));
                }
            }
        }
        authMethods = List.copyOf(methods);
        if (!mcpHttp) {
            model.addNote(Note.Level.INFO, "This agent cannot be handed TAPAAL's endpoint (it does not take HTTP MCP "
                + "servers over ACP). Connect it once with the setup in Tools > Connect an AI agent, so it finds TAPAAL's tools.", null);
        }
        newSession();
    }

    private void newSession() {
        if (connection == null) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("cwd", launch.folder().getAbsolutePath());
        params.put("mcpServers", mcpServers(mcpHttp, launch.mcpUrl(), launch.token()));
        model.setState(State.STARTING);
        call(connection, "session/new", params, startupTimeoutMillis, result -> {
            Object id = result instanceof Map<?, ?> m ? m.get("sessionId") : null;
            if (!(id instanceof String s)) {
                model.addNote(Note.Level.ERROR, "The agent did not open a session.", null);
                endWith(State.ERROR);
                return;
            }
            sessionId = s;
            modes(((Map<?, ?>) result).get("modes"));
            model.setState(State.READY);
            if (queuedPrompt != null) {
                String text = queuedPrompt;
                queuedPrompt = null;
                sendPrompt(text);
            }
        }, error -> {
            if (error instanceof AcpConnection.RpcException rpc && rpc.code() == AUTH_REQUIRED) {
                askToLogIn();
            } else {
                failed("The agent could not open a session", error);
            }
        });
    }

    /**
     * The mcpServers of session/new: TAPAAL's endpoint as an HTTP server with the bearer header, when the agent takes
     * HTTP servers and the endpoint is on; else none.
     */
    static List<Object> mcpServers(boolean agentTakesHttp, String url, String token) {
        if (!agentTakesHttp || url == null) return List.of();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("name", "Authorization");
        header.put("value", "Bearer " + token);
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("type", "http");
        server.put("name", "tapaal");
        server.put("url", url);
        server.put("headers", List.of(header));
        return List.of(server);
    }

    private void askToLogIn() {
        model.setState(State.READY);
        if (authMethods.isEmpty()) {
            model.addNote(Note.Level.ERROR, "The agent needs you to log in, but offers no way to do it here. Log in with "
                + "the agent in a terminal (Tools > Connect an AI agent: Run the agent In a terminal), then try again.", null);
            endWith(State.ERROR);
            return;
        }
        model.addAuthRequest(authMethods);
    }

    /** Logs in with an agent-handled method, then opens the session. */
    public void authenticate(ChatModel.AuthRequest request, AuthMethod method) {
        if (connection == null || method.terminal()) return;
        model.authDone(request);
        model.setState(State.STARTING);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("methodId", method.id());
        call(connection, "authenticate", params, result -> newSession(), error -> failed("Logging in failed", error));
    }

    /**
     * Sends the user's message. Before the session is open it waits for it (one message); while a turn runs it is
     * not sent.
     *
     * @return whether it was sent or queued
     */
    public boolean prompt(String text) {
        if (text == null || text.isBlank() || turnRunning || connection == null || closing) return false;
        if (sessionId == null) {
            if (queuedPrompt != null) return false;
            queuedPrompt = text;
            model.addUserMessage(text);
            return true;
        }
        model.addUserMessage(text);
        sendPrompt(text);
        return true;
    }

    private void sendPrompt(String text) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "text");
        block.put("text", text);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", sessionId);
        params.put("prompt", List.of(block));
        turnRunning = true;
        model.setState(State.WORKING);
        String forSession = sessionId;
        call(connection, "session/prompt", params, result -> {
            if (!forSession.equals(sessionId)) return;
            turnRunning = false;
            Object reason = result instanceof Map<?, ?> m ? m.get("stopReason") : null;
            String note = stopNote(reason instanceof String s ? s : "end_turn");
            if (note != null) model.addNote(Note.Level.INFO, note, null);
            model.setState(State.READY);
        }, error -> {
            if (!forSession.equals(sessionId)) return;
            turnRunning = false;
            cancelPermissions();
            if (isAlive()) {
                model.addNote(Note.Level.ERROR, "The agent could not answer: " + message(error), null);
                model.setState(State.READY);
            }
        });
    }

    /** What to tell the user when a turn ends for {@code stopReason}; null for a normal end. */
    static String stopNote(String stopReason) {
        return switch (stopReason) {
            case "end_turn" -> null;
            case "cancelled" -> "Stopped.";
            case "max_tokens" -> "The agent stopped: its answer reached the maximum length.";
            case "max_turn_requests" -> "The agent stopped: it made the most requests allowed in one turn.";
            case "refusal" -> "The agent refused to continue.";
            default -> "The agent stopped (" + stopReason + ").";
        };
    }

    /** Stops the running turn: session/cancel, and every open permission request is answered cancelled. */
    public void cancel() {
        if (connection == null || sessionId == null) return;
        cancelPermissions();
        if (!turnRunning) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", sessionId);
        connection.notify("session/cancel", params);
    }

    private void cancelPermissions() {
        for (Permission p : model.openPermissions()) {
            AcpConnection.Incoming request = permissionRequests.remove(p.key());
            if (request != null) request.respond(Map.of("outcome", Map.of("outcome", "cancelled")));
            model.answered(p, "Cancelled");
        }
    }

    /** The user's answer to a permission request. */
    public void answer(Permission permission, Option option) {
        AcpConnection.Incoming request = permissionRequests.remove(permission.key());
        if (request == null || permission.answer() != null) return;
        request.respond(selected(option.id()));
        model.answered(permission, option.name());
    }

    /** Answers a permission request cancelled (for one that offers no options). */
    public void dismiss(Permission permission) {
        AcpConnection.Incoming request = permissionRequests.remove(permission.key());
        if (request == null || permission.answer() != null) return;
        request.respond(Map.of("outcome", Map.of("outcome", "cancelled")));
        model.answered(permission, "Dismissed");
    }

    private static Map<String, Object> selected(String optionId) {
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("outcome", "selected");
        outcome.put("optionId", optionId);
        return Map.of("outcome", outcome);
    }

    /** Starts a new conversation with the same agent; the transcript is emptied. */
    public void newConversation() {
        if (turnRunning) cancel();
        turnRunning = false;
        queuedPrompt = null;
        sessionId = null;
        permissionRequests.clear();
        model.clear();
        if (connection != null && !closing && connection.isAlive() && initialized) {
            newSession();
        } else if (launch != null) {
            start(launch);
        }
    }

    /** Ends the agent (in the background) and the conversation. */
    public void close() {
        AcpConnection ending = connection;
        cancelPermissions();
        closing = true;
        connection = null;
        sessionId = null;
        turnRunning = false;
        queuedPrompt = null;
        permissionRequests.clear();
        if (model.state() != State.ERROR) model.setState(State.STOPPED);
        if (ending != null) {
            Thread closer = new Thread(() -> ending.close(1500), "tapaal-acp-agent-close");
            closer.setDaemon(true);
            closer.start();
        }
    }

    private void onNotification(String method, Map<String, Object> params) {
        if (!"session/update".equals(method)) return;
        if (sessionId == null || !sessionId.equals(params.get("sessionId"))) return;
        if (params.get("update") instanceof Map<?, ?> update) {
            if ("current_mode_update".equals(update.get("sessionUpdate"))) {
                Object mode = update.get("currentModeId");
                if (mode instanceof String id) warnIfUnasked(id, "now");
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> u = (Map<String, Object>) update;
            model.apply(u);
        }
    }

    /** Keeps the names of the session's modes, and warns when it starts in a mode that does not ask. */
    private void modes(Object modes) {
        Map<String, String> names = new HashMap<>();
        if (modes instanceof Map<?, ?> m) {
            if (m.get("availableModes") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> mode && mode.get("id") instanceof String id) {
                        names.put(id, mode.get("name") instanceof String n ? n : id);
                    }
                }
            }
            modeNames = names;
            if (m.get("currentModeId") instanceof String current) warnIfUnasked(current, "started");
        } else {
            modeNames = names;
        }
    }

    /**
     * Warns that the agent's mode lets it change files or run commands without asking, so TAPAAL's refusal (which
     * answers only what the agent asks) does not cover it. TAPAAL does not change the mode itself.
     */
    private void warnIfUnasked(String modeId, String when) {
        String name = modeNames.getOrDefault(modeId, modeId);
        if (!doesNotAsk(modeId, name)) return;
        String ask = modeNames.entrySet().stream().filter(e -> asks(e.getKey(), e.getValue())).map(Map.Entry::getValue)
            .findFirst().orElse(null);
        model.addNote(Note.Level.WARNING, "Warning: the agent " + (when.equals("now") ? "is now" : "started") + " in mode \""
            + name + "\", in which it may change files or run commands without asking. TAPAAL can only refuse what the agent "
            + "asks about." + (ask == null ? "" : " Switch the agent back to \"" + ask + "\" to be asked."), null);
    }

    /** Whether a session mode lets the agent act without asking: bypass, accept-edits, auto-edit, yolo, full access. */
    static boolean doesNotAsk(String id, String name) {
        for (String s : new String[] {id, name}) {
            if (s == null) continue;
            String k = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
            if (k.contains("bypass") || k.contains("accept") || k.contains("yolo") || k.contains("fullaccess")
                || k.contains("autoedit") || k.contains("dontask") || k.contains("dangerous") || k.equals("auto")) {
                return true;
            }
        }
        return false;
    }

    /** Whether a session mode is one where the agent asks: default, ask or read-only. */
    static boolean asks(String id, String name) {
        String k = (id + " " + name).toLowerCase(Locale.ROOT);
        return !doesNotAsk(id, name) && (k.contains("default") || k.contains("ask") || k.contains("read-only") || k.contains("readonly"));
    }

    private void onRequest(AcpConnection.Incoming request) {
        if (!"session/request_permission".equals(request.method())) {
            // fs/* and terminal/* were not offered; nothing else is a client method TAPAAL implements.
            request.error(-32601, "TAPAAL does not offer " + request.method() + ".");
            return;
        }
        Map<String, Object> params = request.params();
        if (sessionId == null || !sessionId.equals(params.get("sessionId")) || !turnRunning) {
            request.respond(Map.of("outcome", Map.of("outcome", "cancelled")));
            return;
        }
        Map<?, ?> toolCall = params.get("toolCall") instanceof Map<?, ?> m ? m : Map.of();
        String toolCallId = toolCall.get("toolCallId") instanceof String s ? s : null;
        if (toolCallId != null) {
            Map<String, Object> update = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : toolCall.entrySet()) update.put(String.valueOf(e.getKey()), e.getValue());
            update.put("sessionUpdate", "tool_call_update");
            model.apply(update);
        }
        ChatModel.ToolCall known = toolCallId == null ? null : model.toolCall(toolCallId);
        String kind = toolCall.get("kind") instanceof String s ? s : known != null ? known.kind() : "other";
        String title = toolCall.get("title") instanceof String s ? s : known != null ? model.text(known) : "a tool call";
        List<Option> options = new ArrayList<>();
        if (params.get("options") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && m.get("optionId") instanceof String id) {
                    options.add(new Option(id, m.get("name") instanceof String n ? n : id, m.get("kind") instanceof String k ? k : ""));
                }
            }
        }
        if (refuseChanges && refused(kind, title, launch.tapaalTools())) {
            Option reject = rejectOption(options);
            request.respond(reject == null ? Map.of("outcome", Map.of("outcome", "cancelled")) : selected(reject.id()));
            model.addNote(Note.Level.REFUSED, "Refused: " + title + REFUSED_SUFFIX, null);
            return;
        }
        Object key = ++nextPermissionKey;
        permissionRequests.put(key, request);
        model.addPermission(key, toolCallId, title, kind, options);
    }

    /**
     * Whether the refusal policy refuses a tool call of {@code kind}: file changes and commands. Only an edit whose
     * title is exactly mcp__tapaal__ and the name of one of {@code tapaalTools} is let through: TAPAAL's own tools are
     * undoable edits of the net, and none of them deletes, moves or executes. The title is the agent's, so nothing
     * looser is trusted.
     */
    static boolean refused(String kind, String title, Set<String> tapaalTools) {
        if (!CHANGING_KINDS.contains(kind)) return false;
        if (!"edit".equals(kind) || title == null) return true;
        Matcher m = TAPAAL_TOOL.matcher(title);
        return !(m.matches() && tapaalTools.contains(m.group(1)));
    }

    /** The option that refuses once (else always), or null when the agent offers none. */
    static Option rejectOption(List<Option> options) {
        for (String kind : List.of("reject_once", "reject_always")) {
            for (Option o : options) {
                if (kind.equals(o.kind())) return o;
            }
        }
        return null;
    }

    private void onClosed(Integer exitCode) {
        if (closing) return;
        cancelPermissions();
        String stderr = connection.stderrTail();
        String why = exitCode == null ? "The agent ended." : "The agent ended (exit code " + exitCode + ").";
        if (exitCode != null && exitCode == 127) {
            why += " Its command was not found: check the ACP command in Tools > Connect an AI agent (the agent's ACP "
                + "adapter may need to be installed).";
        } else if (!initialized) {
            why = (exitCode == null ? "The agent did not start." : "The agent did not start (exit code " + exitCode + ").")
                + " Check the ACP command in Tools > Connect an AI agent.";
        }
        model.addNote(Note.Level.ERROR, why, stderr.isBlank() ? null : stderr);
        AcpConnection ending = connection;
        if (ending.isAlive()) {
            // Its output ended but it runs on: end it, as close() would.
            Thread closer = new Thread(() -> ending.close(0), "tapaal-acp-agent-close");
            closer.setDaemon(true);
            closer.start();
        }
        connection = null;
        sessionId = null;
        turnRunning = false;
        queuedPrompt = null;
        model.setState(State.ERROR);
    }

    private void failed(String what, Throwable error) {
        model.addNote(Note.Level.ERROR, what + ": " + message(error), null);
        if (connection != null && connection.isAlive() && initialized && sessionId != null) {
            model.setState(State.READY);
        } else {
            endWith(State.ERROR);
        }
    }

    private void endWith(State state) {
        close();
        model.setState(state);
    }

    private String message(Throwable error) {
        String text = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        String token = launch == null ? null : launch.token();
        return token == null || token.isEmpty() ? text : text.replace(token, AcpConnection.MASK);
    }
}
