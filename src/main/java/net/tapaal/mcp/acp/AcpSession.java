package net.tapaal.mcp.acp;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
import net.tapaal.mcp.acp.ChatModel.Question;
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
    /**
     * Tool call kinds that only read or think. While {@link Launch#refuseChanges()} is set, a tool call of any other kind
     * (or of none) is refused, unless it is one of TAPAAL's own tools.
     */
    public static final Set<String> READ_ONLY_KINDS = Set.of("read", "search", "think", "fetch", "switch_mode");
    /** Kinds that none of TAPAAL's tools has: refused while changes are refused, even under a TAPAAL tool's name. */
    private static final Set<String> NEVER_TAPAAL_KINDS = Set.of("delete", "move", "execute");
    /**
     * Claude Code's tools that change files or run commands, and its subagents. While changes are refused, session/new forbids them through
     * claude-agent-acp's {@code _meta.claudeCode.options.disallowedTools}: Claude Code runs some tools without asking
     * (in its auto mode, or by the user's allow rules), and a forbidden tool is never run, whatever the mode or rules.
     * Other agents ignore this _meta.
     */
    public static final List<String> CLAUDE_CHANGING_TOOLS =
        List.of("Bash", "PowerShell", "Monitor", "Write", "Edit", "MultiEdit", "NotebookEdit", "EnterWorktree", "ExitWorktree",
            // Subagents ("helper agents"), which could have tools of their own that write files.
            "Agent", "Task");
    /**
     * The kinds of tool calls for which TAPAAL itself keeps an answer "don't ask again for ...": those that only read, and
     * not switch_mode.
     */
    private static final Set<String> REMEMBERED_KINDS = Set.of("read", "search", "fetch");
    /**
     * An option that names what it allows from now on ("Yes, and don't ask again for arxiv.org"), unlike "Always allow" or
     * "... for this command in this session" (Codex), which would match other calls too.
     */
    private static final Pattern DONT_ASK_AGAIN = Pattern.compile("(?i).*\\bdon['\u2019]t ask again for (?!(?:this|these|that|those|the|all|any)\\b)\\S+(?!.*\\b(?:session|conversation)\\b).*");

    /** An "allow always" option the user chose: the same option, offered again by the same agent, needs no new answer. */
    private record Allowed(List<String> command, String kind, String option) {
    }

    /**
     * What the user allowed for good, in any conversation, until TAPAAL exits. Claude Code keeps such an answer in
     * .claude/settings.local.json of its working folder, which it does not read while changes are refused (see
     * {@link #sessionMeta}: only the user's settings), so it would ask again at each call.
     */
    private static final Set<Allowed> ALLOWED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static final String REFUSED_SUFFIX = " (TAPAAL does not let the agent change files or run commands)";
    /** How long the agent may take to start and to open a session (npx may first download the adapter). */
    public static final long STARTUP_TIMEOUT_MILLIS = 120_000;
    /** How long the agent may take to answer initialize: a first start through npx may download the adapter. */
    public static final long INITIALIZE_TIMEOUT_MILLIS = 300_000;
    /** After how long without an answer to initialize the user is told the agent is still starting. */
    public static final long STILL_STARTING_MILLIS = 15_000;
    /**
     * The title of a tool call of TAPAAL's own MCP server, as an agent names it: mcp__tapaal__openNet, or "tapaal:
     * openNet" (claude-agent-acp); group 1 or 2 is the tool's name.
     */
    private static final Pattern TAPAAL_TOOL = Pattern.compile("^(?:mcp__tapaal__([A-Za-z_]+)|tapaal: ([A-Za-z_]+))$");
    /** Claude Code's permission rule for every tool of the MCP server TAPAAL hands over as "tapaal". */
    static final String CLAUDE_TAPAAL_RULE = "mcp__tapaal";

    /**
     * How to start the agent.
     *
     * @param command       the program and its arguments
     * @param folder        the net's folder: the agent's working folder and session cwd when changes are not refused
     *                      (else the user's home folder, see {@link #workFolder})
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

    /**
     * A conversation to reopen with session/load instead of opening a new one.
     *
     * @param sessionId the agent's id of the conversation
     * @param savedWith the name of the net it was saved with, for the note when it cannot be reopened
     */
    public record Load(String sessionId, String savedWith) {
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
    /** Whether the agent can reopen a conversation (agentCapabilities.loadSession). */
    private boolean loadSession;
    /** Whether the agent takes images and embedded files in a message (initialize's promptCapabilities). */
    private boolean promptImages;
    private boolean promptEmbedded;
    /** The conversation to reopen once the agent is initialized (and logged in), or null for a new one. */
    private Load pendingLoad;
    /** Whether session/load runs: the agent replays the conversation, which is kept to be shown once it is reopened. */
    private boolean loading;
    /** The updates the agent replayed while {@link #loading}, shown when the load succeeds and dropped when it fails. */
    private final List<Map<String, Object>> replayed = new ArrayList<>();
    /**
     * Whether the open session has content the agent keeps (a turn was answered, or it was reopened): an agent such as
     * Claude Code stores a conversation only from its first prompt on, so an empty session's id could not be reopened.
     */
    private boolean hasContent;
    /** How long the agent may take to reopen a conversation (it replays all of it first). */
    public static final long LOAD_TIMEOUT_MILLIS = 600_000;
    private long loadTimeoutMillis = LOAD_TIMEOUT_MILLIS;
    private List<AuthMethod> authMethods = List.of();
    private String sessionId;
    private String queuedPrompt;
    /** The transcript's message for {@link #queuedPrompt}, once shown: answers sent with it go before it. */
    private ChatModel.UserMessage queuedMessage;
    /** The files sent with {@link #queuedPrompt}. */
    private List<Attachment> queuedAttachments = List.of();
    /** Answers to questions given while a turn ran: sent as the user's next message when the turn ends. */
    private String afterTurn;
    /** The questions whose answers {@link #afterTurn} holds. */
    private final List<Question> answersAfterTurn = new ArrayList<>();
    /** The note of an open question when its agent ends. */
    public static final String QUESTION_ENDED = "Not answered: the agent ended.";
    /** The note of an answer kept for the end of a turn when the agent ended first. */
    public static final String ANSWER_NOT_SENT = "Not sent: the agent ended before your answer reached it.";
    /** The note on an answered question whose answer was waiting for the end of the turn when the user pressed Stop. */
    public static final String ANSWER_STOPPED = "Not sent: you stopped the agent before your answer reached it.";
    private boolean turnRunning;
    private int nextPermissionKey;
    private boolean refuseChanges = true;
    private long startupTimeoutMillis = STARTUP_TIMEOUT_MILLIS;
    private long initializeTimeoutMillis = INITIALIZE_TIMEOUT_MILLIS;
    private long stillStartingMillis = STILL_STARTING_MILLIS;
    /** The names of the agent's session modes, by id, as session/new listed them. */
    private Map<String, String> modeNames = Map.of();
    /** Whether the session is open and its mode settled, so that messages go out (before, one waits). */
    private boolean ready;
    /** The session's mode, as session/new and current_mode_update said; null if the agent has no modes. */
    private String currentMode;
    /** Whether a session/set_mode to a mode that asks is under way. */
    private boolean switching;
    /** A mode that did not ask, reported while {@link #switching}: the switch did not hold. */
    private String modeDuringSwitch;
    /** The modes TAPAAL tried to switch away from in this session (once each, so it never loops). */
    private final Set<String> switchedFrom = new HashSet<>();
    /** How long the agent may take to change its mode before TAPAAL warns instead. */
    static final long SET_MODE_TIMEOUT_MILLIS = 30_000;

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

    /**
     * Changes the refusal of file changes and commands for the requests still to come. In an open session: when turned
     * on, an agent in a mode that does not ask is switched to one that asks; the tools forbidden at the start of a
     * conversation ({@link #CLAUDE_CHANGING_TOOLS}) change only with a new conversation, which the note says.
     */
    public void setRefuseChanges(boolean refuse) {
        if (refuse == refuseChanges) return;
        refuseChanges = refuse;
        if (sessionId == null || connection == null || closing) return;
        model.addNote(Note.Level.INFO, refuse
            ? "TAPAAL now refuses the agent's file changes and commands that it asks about. Start a new conversation to "
                + "also take Claude Code's file and shell tools away from it."
            : "TAPAAL no longer refuses the agent's file changes and commands. Claude Code's file and shell tools stay "
                + "unavailable until you start a new conversation.", null);
        if (refuse && ready && currentMode != null && !switching && doesNotAsk(currentMode, modeNames.getOrDefault(currentMode, currentMode))) {
            switchToAsking(currentMode, false, () -> {});
        }
    }

    /** For tests: shorter waits for the agent to start (initialize, its still-starting note, and session/new). */
    void setStartupTimeouts(long initializeMillis, long stillStartingMillis, long sessionMillis) {
        this.initializeTimeoutMillis = initializeMillis;
        this.stillStartingMillis = stillStartingMillis;
        this.startupTimeoutMillis = sessionMillis;
    }

    /** For tests: a shorter wait for session/load. */
    void setLoadTimeout(long millis) {
        this.loadTimeoutMillis = millis;
    }

    public boolean isTurnRunning() {
        return turnRunning;
    }

    public String sessionId() {
        return sessionId;
    }

    /** The id of the open conversation, or of the one to be reopened once the agent has started; null for none. */
    public String sessionIdOrPendingLoad() {
        return sessionId != null ? sessionId : pendingLoad == null ? null : pendingLoad.sessionId();
    }

    /**
     * Whether the open conversation can be reopened later (session/load), so its id is worth keeping: the agent can
     * reopen conversations, and this one has content (a turn was answered, or it was reopened itself).
     */
    public boolean canLoadSession() {
        return loadSession && hasContent && sessionId != null && initialized && connection != null && !closing;
    }

    /**
     * Where the agent runs and its session's cwd: the net's folder, but while changes are refused an empty folder of
     * TAPAAL's own, so that no agent loads project configuration (hooks, MCP servers, instructions) from a folder the
     * user may have downloaded, and none reads files without asking as being in its working folder (an agent may read
     * there freely; the home folder would expose all of it).
     */
    static File workFolder(File netFolder, boolean refuse) {
        return refuse ? emptyFolder() : netFolder;
    }

    private static File emptyFolder;

    /** An empty folder in the temporary folder, made once per TAPAAL run and removed when TAPAAL exits. */
    static synchronized File emptyFolder() {
        if (emptyFolder == null || !emptyFolder.isDirectory()) {
            try {
                emptyFolder = java.nio.file.Files.createTempDirectory(net.tapaal.mcp.tools.reading.PdfTool.AGENT_FOLDER_PREFIX).toFile();
                emptyFolder.deleteOnExit();
            } catch (IOException e) {
                emptyFolder = new File(System.getProperty("java.io.tmpdir"));
            }
        }
        return emptyFolder;
    }

    /** Starts the agent and opens a session; the model shows how it goes. Ends a running agent first. */
    public void start(Launch launch) {
        start(launch, null);
    }

    /**
     * Starts the agent and reopens the conversation {@code load} (a new one when it is null, or when the agent cannot
     * reopen it, which a note says). Ends a running agent first.
     */
    public void start(Launch launch, Load load) {
        if (connection != null) close();
        this.launch = launch;
        pendingLoad = load;
        loadSession = false;
        refuseChanges = launch.refuseChanges();
        closing = false;
        initialized = false;
        resetSession();
        turnRunning = false;
        String token = launch.token();
        model.setRedactor(text -> token == null || token.isEmpty() ? text : text.replace(token, AcpConnection.MASK));
        model.setAgentName(launch.label());
        model.setState(State.STARTING);
        AcpConnection started;
        Bound handler = new Bound();
        try {
            started = starter.start(launch.command(), workFolder(launch.folder(), refuseChanges), handler,
                token == null || token.isEmpty() ? List.of() : List.of(token));
        } catch (IOException | RuntimeException e) {
            model.addNote(Note.Level.ERROR, "TAPAAL could not start the agent: " + message(e), null);
            model.setState(State.ERROR);
            pendingLoad = null; // nothing reopens it: it is not open anywhere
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
        call(on, method, params, timeoutMillis, false, ok, failed);
    }

    /**
     * {@link #call} that gives up after {@code timeoutMillis}; when {@code timeoutFails}, a timeout goes to {@code failed}
     * as a {@link TimeoutException} instead of stopping the agent.
     */
    private void call(AcpConnection on, String method, Map<String, Object> params, long timeoutMillis, boolean timeoutFails,
                      Consumer<Object> ok, Consumer<Throwable> failed) {
        var answer = on.request(method, params);
        if (timeoutMillis > 0) answer = answer.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS);
        answer.whenComplete((result, error) -> events.execute(() -> {
            if (on != connection || closing) return;
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            // The agent ended: onClosed tells the user, with its last output.
            if (cause instanceof IOException && !on.isAlive()) return;
            if (cause instanceof TimeoutException && !timeoutFails) {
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
        loadSession = r.get("agentCapabilities") instanceof Map<?, ?> caps && Boolean.TRUE.equals(caps.get("loadSession"));
        Map<?, ?> prompts = r.get("agentCapabilities") instanceof Map<?, ?> caps && caps.get("promptCapabilities") instanceof Map<?, ?> p
            ? p : Map.of();
        promptImages = Boolean.TRUE.equals(prompts.get("image"));
        promptEmbedded = Boolean.TRUE.equals(prompts.get("embeddedContext"));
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
        openSession();
    }

    /** Reopens the conversation to load, if any, else opens a new one. */
    private void openSession() {
        if (pendingLoad != null) loadSession();
        else newSession();
    }

    /**
     * Reopens {@link #pendingLoad} with session/load, with the same endpoint and rules as a new session. The agent
     * replays the conversation as session/update messages before it answers; they are only shown. When the agent cannot
     * reopen it, a note says so and a new conversation starts.
     */
    private void loadSession() {
        if (connection == null) return;
        Load load = pendingLoad;
        if (!loadSession) {
            pendingLoad = null;
            notRestored(load, "the agent cannot reopen conversations", false);
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", load.sessionId());
        params.put("cwd", workFolder(launch.folder(), refuseChanges).getAbsolutePath());
        params.put("mcpServers", mcpServers(mcpHttp, launch.mcpUrl(), launch.token()));
        params.put("_meta", sessionMeta(refuseChanges));
        model.setState(State.STARTING);
        // Set first, so that the replayed updates (which come before the answer) are taken as this session's.
        sessionId = load.sessionId();
        loading = true;
        long timeout = loadTimeoutMillis;
        call(connection, "session/load", params, timeout, true, result -> {
            if (!stillLoading(load)) return;
            loading = false;
            pendingLoad = null;
            hasContent = true;
            for (Map<String, Object> update : replayed) model.apply(update);
            replayed.clear();
            // A turn cut off when the conversation was left: its tool calls never finish.
            model.stopUnfinishedToolCalls();
            if (queuedPrompt != null) queuedMessage = model.addUserMessage(queuedPrompt, names(queuedAttachments)); // typed meanwhile: after the history
            String unasked = modes(result instanceof Map<?, ?> m ? m.get("modes") : null);
            if (unasked != null) {
                switchToAsking(unasked, true, this::sessionReady);
            } else {
                sessionReady();
            }
        }, error -> {
            if (!stillLoading(load)) return;
            loading = false;
            if (error instanceof AcpConnection.RpcException rpc && rpc.code() == AUTH_REQUIRED) {
                sessionId = null;
                askToLogIn();
                return;
            }
            pendingLoad = null;
            if (error instanceof TimeoutException) {
                notRestored(load, "the agent did not reopen it within " + timeout / 1000 + " seconds", false);
            } else {
                notRestored(load, message(error), true);
            }
        });
    }

    /** Whether {@code load} is still being reopened (not replaced by a new conversation meanwhile). */
    private boolean stillLoading(Load load) {
        return loading && load.sessionId().equals(sessionId);
    }

    /**
     * Says that the conversation {@code load} could not be reopened, drops what it replayed (earlier notes stay), and
     * starts a new one.
     */
    private void notRestored(Load load, String reason, boolean mayHaveExpired) {
        resetSession();
        model.addNote(Note.Level.INFO, mayHaveExpired
            ? "The conversation saved with " + load.savedWith() + " isn't available on this computer (Claude keeps conversations "
                + "for 30 days unless cleanupPeriodDays is raised); a new one starts."
            : "The conversation saved with " + load.savedWith() + " can't be reopened (" + reason + "); a new one starts.",
            mayHaveExpired ? reason : null);
        if (queuedPrompt != null) queuedMessage = model.addUserMessage(queuedPrompt, names(queuedAttachments)); // a message typed meanwhile goes to the new one
        newSession();
    }

    private void newSession() {
        if (connection == null) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("cwd", workFolder(launch.folder(), refuseChanges).getAbsolutePath());
        params.put("mcpServers", mcpServers(mcpHttp, launch.mcpUrl(), launch.token()));
        params.put("_meta", sessionMeta(refuseChanges));
        model.setState(State.STARTING);
        call(connection, "session/new", params, startupTimeoutMillis, result -> {
            Object id = result instanceof Map<?, ?> m ? m.get("sessionId") : null;
            if (!(id instanceof String s)) {
                model.addNote(Note.Level.ERROR, "The agent did not open a session.", null);
                endWith(State.ERROR);
                return;
            }
            sessionId = s;
            String unasked = modes(((Map<?, ?>) result).get("modes"));
            if (unasked != null) {
                switchToAsking(unasked, true, this::sessionReady);
            } else {
                sessionReady();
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
        call(connection, "authenticate", params, result -> openSession(), error -> failed("Logging in failed", error));
    }

    /**
     * Sends the user's message. Before the session is open and its mode settled it waits for it (one message); while a
     * turn runs it is not sent.
     *
     * @return whether it was sent or queued
     */
    public boolean prompt(String text) {
        return prompt(text, List.of());
    }

    /**
     * Sends the user's message with the files attached to it (the text may then be empty). As {@link #prompt(String)}.
     *
     * @return whether it was sent or queued
     */
    public boolean prompt(String text, List<Attachment> attachments) {
        if (text == null) text = "";
        if (text.isBlank() && attachments.isEmpty() || turnRunning || connection == null || closing) return false;
        if (!ready) {
            if (queuedPrompt != null) return false;
            queuedPrompt = text;
            queuedAttachments = List.copyOf(attachments);
            // While a conversation is being reopened, the message is shown after its history (or after the note that
            // it could not be reopened).
            if (pendingLoad == null) queuedMessage = model.addUserMessage(text, names(attachments));
            return true;
        }
        model.addUserMessage(text, names(attachments));
        sendPrompt(text, attachments);
        return true;
    }

    /**
     * Whether the agent takes images in a message; true until it has said (a message waits for it, and an image the
     * agent then does not take is left out with a note).
     */
    public boolean acceptsImages() {
        return !initialized || promptImages;
    }

    /** Whether the agent takes PDFs (as embedded resources); true until it has said, as {@link #acceptsImages()}. */
    public boolean acceptsPdfs() {
        return !initialized || promptEmbedded;
    }

    private static List<String> names(List<Attachment> attachments) {
        return attachments.stream().map(Attachment::name).toList();
    }

    private void sendPrompt(String text) {
        sendPrompt(text, List.of());
    }

    private void sendPrompt(String text, List<Attachment> attachments) {
        if (sessionId == null || connection == null) return;
        List<Object> blocks = new ArrayList<>();
        if (!text.isBlank()) {
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("type", "text");
            block.put("text", text);
            blocks.add(block);
        }
        List<String> leftOut = new ArrayList<>();
        java.util.Set<String> kinds = new java.util.LinkedHashSet<>();
        for (Attachment a : attachments) {
            if (a.isImage() && !promptImages) {
                leftOut.add(a.name());
                kinds.add("images");
            } else if (a.isPdf() && !promptEmbedded) {
                leftOut.add(a.name());
                kinds.add("PDFs");
            } else {
                blocks.add(a.block(promptEmbedded));
            }
        }
        if (!leftOut.isEmpty()) {
            model.addNote(Note.Level.WARNING, model.agentName() + " does not take " + String.join(" or ", kinds) + ", so "
                + String.join(", ", leftOut) + (blocks.isEmpty() ? " was not sent." : " was left out of the message."), null);
        }
        if (blocks.isEmpty()) return;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", sessionId);
        params.put("prompt", blocks);
        turnRunning = true;
        model.setState(State.WORKING);
        String forSession = sessionId;
        call(connection, "session/prompt", params, result -> {
            if (!forSession.equals(sessionId)) return;
            turnRunning = false;
            hasContent = true;
            Object reason = result instanceof Map<?, ?> m ? m.get("stopReason") : null;
            String note = stopNote(reason instanceof String s ? s : "end_turn");
            if (note != null) model.addNote(Note.Level.INFO, note, null);
            model.setState(State.READY);
            sendAnswersAfterTurn();
        }, error -> {
            if (!forSession.equals(sessionId)) return;
            turnRunning = false;
            cancelPermissions();
            if (isAlive()) {
                model.addNote(Note.Level.ERROR, "The agent could not answer: " + message(error), null);
                model.setState(State.READY);
                sendAnswersAfterTurn();
            }
        });
    }

    /**
     * The user's answer to a question the agent asked with askUser: sent to the agent as the user's next message
     * ({@link #answerMessage}), and shown as the user's message once sent ({@link ChatModel#sent}), so it follows
     * whatever the agent wrote after asking; until then it shows on the card. While a turn runs (the agent usually
     * still ends the turn in which it asked), it is sent when the turn ends.
     *
     * @param answer what the user chose or wrote, as shown on the card
     * @return whether it was taken: false for a question already answered, or when the agent cannot be reached
     */
    public boolean answer(Question question, String answer) {
        if (!question.open() || answer == null || answer.isBlank() || connection == null || closing) return false;
        model.answered(question, answer.strip());
        String message = answerMessage(model.text(question), answer.strip());
        if (turnRunning || !ready) {
            afterTurn = afterTurn == null ? message : afterTurn + "\n" + message;
            answersAfterTurn.add(question);
            return true;
        }
        if (!sendUnshown(message)) return false;
        model.sent(List.of(question), null);
        return true;
    }

    /** Sends a message as the user's, without adding it to the transcript as it is; false when it cannot be sent now. */
    private boolean sendUnshown(String text) {
        if (turnRunning || connection == null || closing || !ready || sessionId == null) return false;
        sendPrompt(text);
        return true;
    }

    /** The message that carries the answer to a question to the agent. */
    static String answerMessage(String question, String answer) {
        return "Answer to \"" + question + "\": " + answer;
    }

    private void sendAnswersAfterTurn() {
        if (afterTurn == null || !isAlive()) return;
        String message = afterTurn;
        afterTurn = null;
        List<Question> answered = new ArrayList<>(answersAfterTurn);
        answersAfterTurn.clear();
        if (sendUnshown(message)) {
            model.sent(answered, null);
        } else {
            for (Question q : answered) model.closed(q, ANSWER_NOT_SENT);
        }
    }

    /**
     * The agent ended: its open questions take no answer any more (a click would start a new agent, which never asked
     * them), and answers kept for the end of its turn did not reach it.
     */
    private void endQuestions() {
        for (Question q : answersAfterTurn) model.closed(q, ANSWER_NOT_SENT);
        answersAfterTurn.clear();
        afterTurn = null;
        for (Question q : model.openQuestions()) model.closed(q, QUESTION_ENDED);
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

    /**
     * Stops the running turn: session/cancel, and every open permission request is answered cancelled. Answers waiting
     * for the end of the turn are not sent (sending one would start the agent again).
     */
    public void cancel() {
        for (Question q : answersAfterTurn) model.closed(q, ANSWER_STOPPED);
        answersAfterTurn.clear();
        afterTurn = null;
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
        if (remembered(permission.kind(), option)) {
            ALLOWED.add(new Allowed(launch.command(), permission.kind(), option.name()));
            // the same question may be open already, from calls the agent made together
            for (Permission other : model.openPermissions()) {
                Option again = allowedOption(other.kind(), other.options());
                if (again != null) answer(other, again);
            }
        }
    }

    /** Whether TAPAAL keeps the answer {@code option} to a request of {@code kind} for the next requests that offer it. */
    static boolean remembered(String kind, Option option) {
        return kind != null && REMEMBERED_KINDS.contains(kind) && "allow_always".equals(option.kind())
            && DONT_ASK_AGAIN.matcher(option.name()).matches();
    }

    /** The option to answer with when the user has chosen one of {@code options} before, for good, in this or another conversation; else null. */
    private Option allowedOption(String kind, List<Option> options) {
        Option agreed = options.stream().filter(o -> remembered(kind, o) && ALLOWED.contains(new Allowed(launch.command(), kind, o.name())))
            .findFirst().orElse(null);
        // never another "allow always" option: that may allow more than the user agreed to
        return agreed == null ? null : options.stream().filter(o -> "allow_once".equals(o.kind())).findFirst().orElse(agreed);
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
        queuedMessage = null;
        queuedAttachments = List.of();
        afterTurn = null;
        answersAfterTurn.clear();
        pendingLoad = null;
        resetSession();
        permissionRequests.clear();
        model.clear();
        if (connection != null && !closing && connection.isAlive() && initialized) {
            newSession();
        } else if (launch != null) {
            // With the refusal as it is now, which the user may have changed since the agent was started.
            start(new Launch(launch.command(), launch.folder(), launch.label(), launch.mcpUrl(), launch.token(),
                refuseChanges, launch.tapaalTools()));
        }
    }

    /** Ends the agent (in the background) and the conversation. */
    public void close() {
        AcpConnection ending = connection;
        cancelPermissions();
        closing = true;
        connection = null;
        resetSession();
        turnRunning = false;
        queuedPrompt = null;
        queuedMessage = null;
        queuedAttachments = List.of();
        endQuestions();
        pendingLoad = null;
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
                // A reopened conversation's history: its answer tells the mode it has now.
                if (loading) return;
                Object mode = update.get("currentModeId");
                if (mode instanceof String id) {
                    currentMode = id;
                    boolean unasked = doesNotAsk(id, modeNames.getOrDefault(id, id));
                    if (switching) {
                        // The answer to set_mode tells; a mode that does not ask now means the switch did not hold.
                        modeDuringSwitch = unasked ? id : null;
                    } else if (refuseChanges && unasked) {
                        switchToAsking(id, false, () -> {});
                    } else {
                        warnIfUnasked(id, "now");
                    }
                }
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> u = (Map<String, Object>) update;
            if (loading) replayed.add(u);
            else model.apply(u);
        }
    }

    /**
     * The _meta of session/new, for claude-agent-acp (other agents ignore it): where the agent runs (appended to its
     * system prompt); TAPAAL's own tools are allowed without asking; while changes are refused, Claude Code's changing
     * tools are forbidden, there is no bypass mode, and only the user's settings and TAPAAL's MCP server are loaded (not
     * the project's).
     */
    static Map<String, Object> sessionMeta(boolean refuse) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("allowedTools", List.of(CLAUDE_TAPAAL_RULE));
        if (refuse) {
            options.put("disallowedTools", CLAUDE_CHANGING_TOOLS);
            options.put("allowDangerouslySkipPermissions", false);
            // Only the user's own settings: a net folder's .claude/settings.json (hooks run commands without asking),
            // .mcp.json and CLAUDE.md come with downloaded files.
            options.put("settingSources", List.of("user"));
            options.put("strictMcpConfig", true);
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("claudeCode", Map.of("options", options));
        meta.put("systemPrompt", Map.of("append", CHAT_CONTEXT));
        return meta;
    }

    /** Told to the agent (claude-agent-acp appends it to Claude Code's system prompt): where it runs, how to leave. */
    static final String CHAT_CONTEXT = "You are running inside the AI agent chat window of TAPAAL, a GUI for modelling "
        + "and verifying timed-arc Petri nets, not in a terminal. The user types in that window; slash commands such as "
        + "/exit do not exist there. To leave, the user presses Close (or Escape, or types exit); Reset chat starts "
        + "over. TAPAAL's tools (the tapaal MCP server) act on the nets open in TAPAAL. Name elements by their names, "
        + "not by ids, which the user does not see; an element's name in bold (**Start**) is shown as a link that "
        + "selects the element in the net. Each net tab has its own conversation, and you work only on your own net: a "
        + "net you open, create, convert or merge opens in a new tab with a conversation of its own. To have work done "
        + "on it (e.g. building a new net), give that tool handover, the whole task stated so that it stands alone (or call "
        + "handOver with the tab afterwards).";

    private void resetSession() {
        sessionId = null;
        loading = false;
        replayed.clear();
        hasContent = false;
        ready = false;
        currentMode = null;
        switching = false;
        modeDuringSwitch = null;
        switchedFrom.clear();
        modeNames = Map.of();
    }

    private void sessionReady() {
        ready = true;
        model.setState(turnRunning ? State.WORKING : State.READY);
        if (queuedPrompt != null) {
            String text = queuedPrompt;
            List<Attachment> attachments = queuedAttachments;
            queuedPrompt = null;
            queuedAttachments = List.of();
            // answers given before the message was typed go first, in the same prompt
            if (afterTurn != null) {
                text = text.isBlank() ? afterTurn : afterTurn + "\n\n" + text;
                afterTurn = null;
                model.sent(new ArrayList<>(answersAfterTurn), queuedMessage);
                answersAfterTurn.clear();
            }
            queuedMessage = null;
            sendPrompt(text, attachments);
        } else if (!turnRunning) {
            sendAnswersAfterTurn();
        }
    }

    /**
     * Keeps the names of the session's modes. When it starts in a mode that does not ask: returns that mode while TAPAAL
     * refuses changes (to be switched), else warns and returns null.
     */
    private String modes(Object modes) {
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
            if (m.get("currentModeId") instanceof String current) {
                currentMode = current;
                if (refuseChanges && doesNotAsk(current, names.getOrDefault(current, current))) return current;
                warnIfUnasked(current, "started");
            }
        } else {
            modeNames = names;
        }
        return null;
    }

    /**
     * While changes are refused, switches the agent from {@code unasked}, a mode in which it acts without asking, to one
     * in which it asks (session/set_mode), so that TAPAAL gets to refuse its file changes and commands; says so, except
     * at the start, where it is routine. When the
     * agent has no such mode or does not switch, warns instead. Then runs {@code then}.
     */
    private void switchToAsking(String unasked, boolean atStart, Runnable then) {
        String from = modeNames.getOrDefault(unasked, unasked);
        String to = askingMode();
        // Once per mode and session: an agent that keeps going back is warned about, not switched again and again.
        if (to == null || switching || !switchedFrom.add(unasked)) {
            if (!switching) warnIfUnasked(unasked, atStart ? "started" : "now");
            then.run();
            return;
        }
        String toName = modeNames.getOrDefault(to, to);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", sessionId);
        params.put("modeId", to);
        switching = true;
        modeDuringSwitch = null;
        AcpConnection on = connection;
        String forSession = sessionId;
        // Not through call(): a slow answer must not stop the agent, only leave the warning.
        on.request("session/set_mode", params).orTimeout(SET_MODE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
            .whenComplete((result, error) -> events.execute(() -> {
                // Gone or replaced (an agent that ended is told about by onClosed, with its last output).
                if (on != connection || closing || !forSession.equals(sessionId) || !on.isAlive()) return;
                switching = false;
                String stuck = modeDuringSwitch;
                modeDuringSwitch = null;
                if (error == null && stuck == null) {
                    currentMode = to;
                    // At the start this is routine and goes unsaid; a switch back during the conversation is told.
                    if (!atStart) model.addNote(Note.Level.INFO, "The agent " + (atStart ? "started in" : "switched to") + " mode \"" + from
                        + "\", in which it may change files or run commands without asking. TAPAAL switched it to \""
                        + toName + "\", so that it asks first and TAPAAL can refuse.", null);
                } else {
                    warnIfUnasked(stuck != null ? stuck : unasked, atStart ? "started" : "now");
                }
                then.run();
            }));
    }

    /** The mode in which the agent asks: "default" if it has one, else the first that asks; null if none. */
    private String askingMode() {
        if (modeNames.containsKey("default") && asks("default", modeNames.get("default"))) return "default";
        return modeNames.entrySet().stream().filter(e -> asks(e.getKey(), e.getValue())).map(Map.Entry::getKey)
            .sorted().findFirst().orElse(null);
    }

    /**
     * Warns that the agent's mode lets it change files or run commands without asking, so TAPAAL's refusal (which
     * answers only what the agent asks) does not cover it. Said when changes are not refused, or when TAPAAL could not
     * switch the agent to a mode that asks.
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

    /** Whether a session mode is one where the agent asks: default, manual, ask or read-only. */
    static boolean asks(String id, String name) {
        String k = (id + " " + name).toLowerCase(Locale.ROOT);
        return !doesNotAsk(id, name) && (k.contains("default") || k.contains("manual") || k.contains("ask") || k.contains("read-only") || k.contains("readonly"));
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
        Option allow = tapaalTool(title, launch.tapaalTools()) != null && !NEVER_TAPAAL_KINDS.contains(kind)
            ? allowOption(options) : null;
        if (allow != null) {
            // TAPAAL's own tools: they never write files, and their edits of the net can be undone; asking each time is
            // only noise. The tool call shows in the transcript and in the Agent activity log.
            request.respond(selected(allow.id()));
            return;
        }
        Option again = allowedOption(kind, options);
        if (again != null) {
            request.respond(selected(again.id()));
            return;
        }
        Object key = ++nextPermissionKey;
        permissionRequests.put(key, request);
        model.addPermission(key, toolCallId, title, kind, options);
    }

    /**
     * Whether the refusal policy refuses a tool call of {@code kind}: everything but the read-only kinds
     * ({@link #READ_ONLY_KINDS}), so a kind it does not know (or none) is refused too. Only a call whose title is exactly
     * mcp__tapaal__ and the name of one of {@code tapaalTools} is let through: TAPAAL's own tools are undoable edits of
     * the net, and none of them deletes, moves or executes. The title is the agent's, so nothing looser is trusted.
     */
    static boolean refused(String kind, String title, Set<String> tapaalTools) {
        if (kind != null && READ_ONLY_KINDS.contains(kind)) return false;
        if (kind != null && NEVER_TAPAAL_KINDS.contains(kind)) return true;
        return tapaalTool(title, tapaalTools) == null;
    }

    /** The name of the TAPAAL tool a tool call's title names exactly, if it is one of {@code tapaalTools}; else null. */
    static String tapaalTool(String title, Set<String> tapaalTools) {
        if (title == null) return null;
        Matcher m = TAPAAL_TOOL.matcher(title);
        if (!m.matches()) return null;
        String name = m.group(1) != null ? m.group(1) : m.group(2);
        return tapaalTools.contains(name) ? name : null;
    }

    /** The option that allows once (else always), or null when the agent offers none. */
    static Option allowOption(List<Option> options) {
        for (String kind : List.of("allow_once", "allow_always")) {
            for (Option o : options) {
                if (kind.equals(o.kind())) return o;
            }
        }
        return null;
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
        resetSession();
        turnRunning = false;
        queuedPrompt = null;
        queuedMessage = null;
        queuedAttachments = List.of();
        endQuestions();
        pendingLoad = null;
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
