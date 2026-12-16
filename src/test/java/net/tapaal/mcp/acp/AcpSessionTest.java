package net.tapaal.mcp.acp;

import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import net.tapaal.mcp.acp.ChatModel.Item;
import net.tapaal.mcp.acp.ChatModel.Note;
import net.tapaal.mcp.acp.ChatModel.State;
import net.tapaal.mcp.json.Json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The chat panel's ACP client against {@link FakeAcpAgent}, a scripted agent started as a process of its own with this
 * JVM's java. No real agent and no network. Each test ends the agent it started.
 */
@Timeout(180)
class AcpSessionTest {
    /**
     * How long a test waits for what the fake agent does. Each fake agent is a JVM of its own, which may take long to
     * start on a loaded machine (a full build, CI): the waits are for conditions, so a generous limit costs nothing.
     */
    private static final long WAIT_MILLIS = 90_000;
    private static final String TOKEN = "TEST-SECRET-TOKEN-4711";
    private static final String URL = "http://127.0.0.1:7347/mcp";

    @TempDir
    Path dir;
    private Path log;
    private ExecutorService events;
    private ChatModel model;
    private AcpSession session;

    @BeforeEach
    void setUp() {
        log = dir.resolve("received.jsonl");
        events = Executors.newSingleThreadExecutor();
        model = new ChatModel();
        session = new AcpSession(model, events::execute);
    }

    @AfterEach
    void tearDown() throws Exception {
        on(() -> {
            session.close();
            return null;
        });
        events.shutdown();
        events.awaitTermination(10, TimeUnit.SECONDS);
    }

    /** The command that runs the fake agent: this JVM's java with the test and main classes. */
    private static List<String> fakeAgent(String behaviour, Path log) throws URISyntaxException {
        return FakeAcpAgent.command(behaviour, log);
    }

    private void start(String behaviour, boolean refuse) throws Exception {
        start(behaviour, refuse, Set.of());
    }

    private void start(String behaviour, boolean refuse, Set<String> tapaalTools) throws Exception {
        AcpSession.Launch launch = new AcpSession.Launch(fakeAgent(behaviour, log), dir.toFile(), "Claude Code", URL, TOKEN,
            refuse, tapaalTools);
        assertFalse(launch.toString().contains(TOKEN));
        on(() -> {
            session.start(launch);
            return null;
        });
    }

    /** Starts the agent to reopen the conversation {@code sessionId}, saved with net.tapn. */
    private void startLoading(String behaviour, String sessionId) throws Exception {
        AcpSession.Launch launch = new AcpSession.Launch(fakeAgent(behaviour, log), dir.toFile(), "Claude Code", URL, TOKEN, true);
        on(() -> {
            session.start(launch, new AcpSession.Load(sessionId, "net.tapn"));
            return null;
        });
    }

    private long receivedCount(String method) throws Exception {
        return received().stream().filter(m -> method.equals(m.get("method"))).count();
    }

    /** Runs on the events thread, where the session and its model live. */
    private <T> T on(Callable<T> task) throws Exception {
        return events.submit(task).get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
    }

    private void await(String what, Callable<Boolean> condition) throws Exception {
        long end = System.currentTimeMillis() + WAIT_MILLIS;
        while (System.currentTimeMillis() < end) {
            if (on(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting until " + what + "; transcript:\n" + on(this::transcript));
    }

    private void awaitTurnEnd() throws Exception {
        await("the turn ended", () -> !session.isTurnRunning() && model.state() != State.WORKING);
    }

    private String transcript() {
        StringBuilder sb = new StringBuilder();
        for (Item i : model.items()) {
            sb.append(i.getClass().getSimpleName()).append(": ").append(model.text(i));
            String detail = model.detail(i);
            if (!detail.isEmpty()) sb.append(" [").append(detail).append(']');
            sb.append('\n');
        }
        return sb.toString();
    }

    private <T extends Item> List<T> items(Class<T> type) throws Exception {
        return on(() -> itemsHere(type));
    }

    /** {@link #items}, for code already on the events thread (inside {@link #on} or {@link #await}). */
    private <T extends Item> List<T> itemsHere(Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Item i : model.items()) if (type.isInstance(i)) found.add(type.cast(i));
        return found;
    }

    /** The messages the fake agent received, parsed. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> received() throws Exception {
        List<Map<String, Object>> messages = new ArrayList<>();
        if (!Files.exists(log)) return messages;
        List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            try {
                messages.add((Map<String, Object>) Json.parse(lines.get(i)));
            } catch (Json.ParseException e) {
                // the fake agent may be writing the last line right now
                if (i < lines.size() - 1) throw e;
            }
        }
        return messages;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> paramsOf(String method) throws Exception {
        for (Map<String, Object> m : received()) {
            if (method.equals(m.get("method"))) return (Map<String, Object>) m.get("params");
        }
        throw new AssertionError("the agent got no " + method);
    }

    private void awaitReceived(String what, Predicate<Map<String, Object>> match) throws Exception {
        long end = System.currentTimeMillis() + WAIT_MILLIS;
        while (System.currentTimeMillis() < end) {
            if (received().stream().anyMatch(match)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("The agent never got " + what + ": " + received());
    }

    @Test
    void handshakeOffersNoFilesOrTerminalAndHandsOverTheEndpointWithItsToken() throws Exception {
        start("normal", true);
        await("ready", () -> model.state() == State.READY);
        Map<String, Object> init = paramsOf("initialize");
        assertEquals(1L, init.get("protocolVersion"));
        assertEquals(Map.of(), init.get("clientCapabilities"), "no fs and no terminal capabilities");
        Map<?, ?> info = (Map<?, ?>) init.get("clientInfo");
        assertEquals("tapaal", info.get("name"));
        assertEquals("TAPAAL", info.get("title"));
        assertNotNull(info.get("version"));

        Map<String, Object> newSession = paramsOf("session/new");
        assertEquals(AcpSession.emptyFolder().getAbsolutePath(), newSession.get("cwd"),
            "while changes are refused the agent runs in an empty folder of TAPAAL's, away from project configuration and the user's files");
        assertEquals(List.of(Map.of("type", "http", "name", "tapaal", "url", URL,
                "headers", List.of(Map.of("name", "Authorization", "value", "Bearer " + TOKEN)))),
            newSession.get("mcpServers"));
        assertEquals(Map.of("claudeCode", Map.of("options", Map.of(
                "allowedTools", List.of("mcp__tapaal"),
                "disallowedTools", AcpSession.CLAUDE_CHANGING_TOOLS,
                "allowDangerouslySkipPermissions", false,
                "settingSources", List.of("user"),
                "strictMcpConfig", true)),
                "systemPrompt", Map.of("append", AcpSession.CHAT_CONTEXT)),
            newSession.get("_meta"), "Claude Code's file and shell tools are forbidden while changes are refused, and only "
                + "the user's settings and TAPAAL's MCP server load");
        assertTrue(AcpSession.CLAUDE_CHANGING_TOOLS.containsAll(List.of("Bash", "PowerShell", "Monitor", "Write", "Edit",
            "MultiEdit", "NotebookEdit")), AcpSession.CLAUDE_CHANGING_TOOLS.toString());
        assertEquals("Fake agent", on(model::agentName), "the agent's own title replaces the setup's name");
        assertEquals("session-1", on(session::sessionId));
        assertTrue(on(session::isAlive));
    }

    @Test
    void aTurnAssemblesMessagesToolCallsAndThePlanAndIgnoresWhatItDoesNotKnow() throws Exception {
        start("normal", true);
        await("ready", () -> model.state() == State.READY);
        assertTrue(on(() -> session.prompt("What is in the net?")));
        awaitTurnEnd();
        List<Item> items = on(() -> List.copyOf(model.items()));
        assertEquals(List.of("UserMessage", "Thought", "AgentMessage", "ToolCall", "AgentMessage"),
            items.stream().map(i -> i.getClass().getSimpleName()).toList(), on(this::transcript));
        assertEquals("What is in the net?", on(() -> model.text(items.get(0))));
        assertEquals("Let me look at the net.\nIt has places.", on(() -> model.text(items.get(1))));
        assertEquals("Hello world, see p6.", on(() -> model.text(items.get(2))), "chunks of one message are joined");
        ChatModel.ToolCall call = (ChatModel.ToolCall) items.get(3);
        assertEquals("completed", call.status());
        assertEquals("read", call.kind());
        assertEquals("Read the net", on(() -> model.text(call)));
        assertEquals("3 places", on(() -> model.detail(call)));
        assertEquals("Second message", on(() -> model.text(items.get(4))), "another session's update is not shown");
        assertEquals(List.of("completed", "in_progress", "pending"),
            on(() -> model.plan().stream().map(ChatModel.PlanEntry::status).toList()), "the newest plan replaces the old");
        assertEquals(State.READY, on(model::state));
        assertTrue(items(Note.class).isEmpty(), "a normal end adds no note");

        // The agent asked to read a file: refused, as no fs capability was offered.
        // Writing a file and running a command: refused alike, and nothing was done.
        for (long id : new long[]{900, 901, 902}) {
            awaitReceived("the refusal of request " + id, m -> Long.valueOf(id).equals(m.get("id"))
                && m.get("error") instanceof Map<?, ?> e && Long.valueOf(-32601).equals(e.get("code")));
        }
        assertFalse(Files.exists(Path.of("/tmp/tapaal-fake-agent-wrote-this")));
        assertFalse(Files.exists(Path.of("/tmp/tapaal-fake-agent-ran-this")));

        // Lines that were not messages did not end the conversation.
        assertTrue(on(() -> session.prompt("Again")));
        awaitTurnEnd();
        assertEquals(2, items(ChatModel.UserMessage.class).size());
        assertEquals(State.READY, on(model::state));
    }

    @Test
    void fileChangesAreRefusedWithTheAgentsRejectOption() throws Exception {
        start("permission-edit", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Write it down"));
        awaitTurnEnd();
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size(), on(this::transcript));
        assertEquals(Note.Level.REFUSED, notes.get(0).level());
        assertEquals("Refused: Write notes.txt (TAPAAL does not let the agent change files or run commands)", on(() -> model.text(notes.get(0))));
        assertTrue(items(ChatModel.Permission.class).isEmpty(), "the user is not asked");
        assertTrue(on(this::transcript).contains("outcome: reject-once"), "reject_once is preferred to reject_always");
    }

    @Test
    void withTheRefusalOffAFileChangeIsAskedLikeAnyOtherRequest() throws Exception {
        start("permission-edit", false);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Write it down"));
        await("the permission card", () -> model.openPermissions().size() == 1);
        ChatModel.Permission p = items(ChatModel.Permission.class).get(0);
        assertEquals("edit", p.kind());
        on(() -> {
            session.answer(p, p.options().get(3));
            return null;
        });
        awaitTurnEnd();
        assertEquals("Reject", p.answer());
        assertTrue(on(this::transcript).contains("outcome: reject-once"));
    }

    @Test
    void anAnswerForGoodAlsoAnswersTheSameQuestionOpenAlreadyAndGrantsNoMore() throws Exception {
        start("permission-fetch-twice", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Fetch both"));
        await("both permission cards", () -> model.openPermissions().size() == 2);
        on(() -> {
            ChatModel.Permission p = model.openPermissions().get(0);
            session.answer(p, p.options().get(1));
            return null;
        });
        awaitTurnEnd(); // would wait for the second answer
        assertTrue(on(() -> model.openPermissions().isEmpty()));
        String transcript = on(this::transcript);
        assertFalse(transcript.contains("outcome: allow-all"), transcript);
    }

    @Test
    void aHostAllowedForGoodIsNotAskedAboutAgainEvenInAnotherConversation() throws Exception {
        start("permission-fetch", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Fetch it"));
        await("the permission card", () -> model.openPermissions().size() == 1);
        on(() -> {
            ChatModel.Permission p = model.openPermissions().get(0);
            session.answer(p, p.options().get(1));
            return null;
        });
        awaitTurnEnd();
        on(() -> session.prompt("Fetch another page of it"));
        awaitTurnEnd(); // would wait for an answer if it were asked
        assertEquals(1, items(ChatModel.Permission.class).size(), "asked once: " + on(this::transcript));
        on(() -> session.prompt("Fetch from elsewhere"));
        await("another host's card", () -> model.openPermissions().size() == 1);

        on(() -> {
            session.close();
            return null;
        });
        model = new ChatModel();
        session = new AcpSession(model, events::execute);
        start("permission-fetch", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Fetch it"));
        awaitTurnEnd();
        assertTrue(items(ChatModel.Permission.class).isEmpty(), "not asked: " + on(this::transcript));
    }

    @Test
    void onlyAnAnswerThatNamesWhatItAllowsAndOnlyReadsIsRemembered() {
        ChatModel.Option host = new ChatModel.Option("a", "Yes, and don't ask again for arxiv.org", "allow_always");
        assertTrue(AcpSession.remembered("fetch", host));
        assertFalse(AcpSession.remembered("edit", host));
        assertFalse(AcpSession.remembered("execute", host));
        assertFalse(AcpSession.remembered(null, host));
        assertFalse(AcpSession.remembered("fetch", new ChatModel.Option("a", "Always allow", "allow_always")));
        assertFalse(AcpSession.remembered("fetch", new ChatModel.Option("a", "Yes", "allow_once")));
        for (String unnamed : List.of("this command in this session", "these files", "reads during this session")) {
            assertFalse(AcpSession.remembered("read", new ChatModel.Option("a", "Yes, and don't ask again for " + unnamed, "allow_always")), unnamed);
        }
        assertTrue(AcpSession.remembered("fetch", new ChatModel.Option("a", "Yes, and don't ask again for Web Search commands", "allow_always")));
    }

    @Test
    void whileChangesAreRefusedAToolCallOfAnUnknownKindIsRefused() throws Exception {
        // "other", not one of the read-only kinds, and not one of TAPAAL's tools (none is registered here)
        start("permission-other", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Edit the net"));
        awaitTurnEnd();
        assertTrue(items(ChatModel.Permission.class).isEmpty(), "the user is not asked");
        assertTrue(on(this::transcript).contains("Refused: mcp__tapaal__editNet" + AcpSession.REFUSED_SUFFIX), on(this::transcript));
        assertTrue(on(this::transcript).contains("outcome: reject-once"), on(this::transcript));
    }

    @Test
    void withTheRefusalOffOtherRequestsAskTheUser() throws Exception {
        start("permission-other", false);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Edit the net"));
        await("the permission card", () -> model.openPermissions().size() == 1);
        ChatModel.Permission p = items(ChatModel.Permission.class).get(0);
        assertEquals("call-9", p.toolCallId());
        assertEquals("other", p.kind(), "the kind comes from the tool call the agent announced");
        assertEquals("mcp__tapaal__editNet", on(() -> model.text(p)));
        assertEquals(List.of("Allow once", "Always allow", "Always reject", "Reject"),
            p.options().stream().map(ChatModel.Option::name).toList());
        assertTrue(on(session::isTurnRunning));
        on(() -> {
            session.answer(p, p.options().get(0));
            return null;
        });
        awaitTurnEnd();
        assertEquals("Allow once", p.answer());
        assertTrue(on(this::transcript).contains("outcome: allow-once"));
    }

    @Test
    void tapaalsOwnToolsAreAllowedWithoutAsking() throws Exception {
        start("permission-other", true, Set.of("editNet"));
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Edit the net"));
        awaitTurnEnd();
        assertTrue(items(ChatModel.Permission.class).isEmpty(), "no card: " + on(this::transcript));
        assertTrue(on(this::transcript).contains("outcome: allow-once"), on(this::transcript));
    }

    @Test
    void stopCancelsTheOpenPermissionRequestAndTheTurnEndsCancelled() throws Exception {
        start("slow", false);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Take your time"));
        await("the permission card", () -> model.openPermissions().size() == 1);
        assertEquals(State.WORKING, on(model::state));
        on(() -> {
            session.cancel();
            return null;
        });
        awaitTurnEnd();
        ChatModel.Permission p = items(ChatModel.Permission.class).get(0);
        assertEquals("Cancelled", p.answer());
        awaitReceived("session/cancel", m -> "session/cancel".equals(m.get("method")));
        awaitReceived("the cancelled outcome", m -> Long.valueOf(1000).equals(m.get("id"))
            && m.get("result") instanceof Map<?, ?> r && r.get("outcome") instanceof Map<?, ?> o && "cancelled".equals(o.get("outcome")));
        List<Note> notes = items(Note.class);
        assertEquals("Stopped.", on(() -> model.text(notes.get(notes.size() - 1))));
        assertEquals(State.READY, on(model::state));
    }

    @Test
    void stopWithoutAPermissionRequestSendsSessionCancel() throws Exception {
        start("slow-no-permission", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Take your time"));
        await("the agent's first words", () -> transcript().contains("Working on it"));
        on(() -> {
            session.cancel();
            return null;
        });
        awaitTurnEnd();
        assertTrue(on(this::transcript).endsWith("Note: Stopped.\n"), on(this::transcript));
    }

    @Test
    void anAgentThatNeedsALoginListsItsMethods() throws Exception {
        start("auth", true);
        await("the login card", () -> model.items().stream().anyMatch(i -> i instanceof ChatModel.AuthRequest));
        ChatModel.AuthRequest request = items(ChatModel.AuthRequest.class).get(0);
        assertEquals(2, request.methods().size());
        assertFalse(request.methods().get(0).terminal());
        assertTrue(request.methods().get(1).terminal(), "a terminal login is explained, not called");
        assertNull(on(session::sessionId));
        on(() -> {
            session.authenticate(request, request.methods().get(1));
            return null;
        });
        assertFalse(request.done(), "a terminal method is not sent to the agent");
        on(() -> {
            session.authenticate(request, request.methods().get(0));
            return null;
        });
        await("ready", () -> model.state() == State.READY);
        assertTrue(request.done());
        assertEquals("agent-login", paramsOf("authenticate").get("methodId"));
        assertEquals("session-1", on(session::sessionId));
    }

    @Test
    void anAgentWithoutHttpMcpGetsNoServersAndTheUserIsTold() throws Exception {
        start("no-http", true);
        await("ready", () -> model.state() == State.READY);
        assertEquals(List.of(), paramsOf("session/new").get("mcpServers"));
        assertTrue(received().stream().noneMatch(m -> Json.write(m).contains(TOKEN)), "the token is not sent at all");
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size());
        assertTrue(on(() -> model.text(notes.get(0))).contains("Connect it once with the setup in Tools > Connect an AI agent"));
    }

    @Test
    void anotherProtocolVersionEndsTheAgent() throws Exception {
        start("wrong-version", true);
        await("the error", () -> model.state() == State.ERROR);
        String text = on(this::transcript);
        assertTrue(text.contains("version 2 of the Agent Client Protocol"), text);
        assertFalse(on(session::isAlive));
        assertTrue(received().stream().noneMatch(m -> "session/new".equals(m.get("method"))));
    }

    @Test
    void aCrashShowsTheLastStderrLinesWithoutTheToken() throws Exception {
        start("crash", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Crash"));
        await("the error", () -> model.state() == State.ERROR);
        List<Note> notes = items(Note.class);
        Note last = notes.get(notes.size() - 1);
        assertEquals(Note.Level.ERROR, last.level());
        assertTrue(on(() -> model.text(last)).contains("exit code 3"), on(this::transcript));
        String stderr = on(() -> model.detail(last));
        assertEquals(AcpConnection.STDERR_LINES, stderr.lines().count(), stderr);
        assertTrue(stderr.contains("stderr line 29") && !stderr.contains("stderr line 5\n"), stderr);
        assertTrue(stderr.contains("Bearer " + AcpConnection.MASK), stderr);
        assertFalse(stderr.contains(TOKEN.substring(0, 8)), "no part of a token cut at 500 characters: " + stderr);
        assertTrue(stderr.contains("x".repeat(480) + AcpConnection.MASK), "masked, then cut");
        String all = on(this::transcript);
        assertFalse(all.contains(TOKEN), all);
        assertTrue(all.contains("My token is " + AcpConnection.MASK), "the agent's own text is masked too: " + all);
        assertFalse(on(session::isTurnRunning));
    }

    @Test
    void aCommandThatIsNotFoundSaysSo() throws Exception {
        start("exit-at-start", true);
        await("the error", () -> model.state() == State.ERROR);
        Note note = items(Note.class).get(0);
        assertTrue(on(() -> model.text(note)).contains("Its command was not found"), on(this::transcript));
        assertTrue(on(() -> model.detail(note)).contains("command not found"));
    }

    @Test
    void aProgramThatCannotStartIsAnError() throws Exception {
        AcpSession.Launch launch = new AcpSession.Launch(List.of(dir.resolve("no-such-program").toString()), dir.toFile(),
            "Codex CLI", URL, TOKEN, true);
        on(() -> {
            session.start(launch);
            return null;
        });
        assertEquals(State.ERROR, on(model::state));
        assertTrue(on(this::transcript).startsWith("Note: TAPAAL could not start the agent"), on(this::transcript));
        assertFalse(on(() -> session.prompt("hello")));
    }

    @Test
    void aNewConversationOpensANewSessionWithTheSameAgent() throws Exception {
        start("normal", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("one"));
        awaitTurnEnd();
        on(() -> {
            session.newConversation();
            return null;
        });
        await("ready again", () -> model.state() == State.READY && "session-2".equals(session.sessionId()));
        assertTrue(on(() -> model.items().isEmpty()));
        assertTrue(on(() -> model.plan().isEmpty()));
        assertEquals(1, received().stream().filter(m -> "initialize".equals(m.get("method"))).count(), "the same process");
    }

    @Test
    void aSavedConversationIsReopenedWithItsHistoryAndTheSameRules() throws Exception {
        startLoading("load", "saved-42");
        await("ready", () -> model.state() == State.READY);
        Map<String, Object> load = paramsOf("session/load");
        assertEquals("saved-42", load.get("sessionId"));
        assertEquals(AcpSession.emptyFolder().getAbsolutePath(), load.get("cwd"));
        assertEquals(AcpSession.mcpServers(true, URL, TOKEN), load.get("mcpServers"), "the endpoint and token of this start");
        assertEquals(AcpSession.sessionMeta(true), load.get("_meta"), "the same rules as a new conversation");
        assertEquals(0, receivedCount("session/new"), "no new conversation");
        assertEquals("saved-42", on(session::sessionId));
        assertTrue(on(session::canLoadSession));

        // The replayed history is shown, and only shown: no permission request, no note.
        assertEquals(List.of("UserMessage", "AgentMessage", "ToolCall", "ToolCall"),
            on(() -> model.items().stream().map(i -> i.getClass().getSimpleName()).toList()), on(this::transcript));
        assertEquals("What did we do?", on(() -> model.text(model.items().get(0))));
        assertEquals("We added a place.", on(() -> model.text(model.items().get(1))));
        assertTrue(on(model::openPermissions).isEmpty());
        assertEquals("completed", on(() -> model.toolCall("old-1").status()));
        assertEquals(ChatModel.STOPPED, on(() -> model.toolCall("old-2").status()),
            "a tool call of a turn that was cut off is not shown as running forever");

        // The conversation goes on in the reopened session.
        assertTrue(on(() -> session.prompt("And then?")));
        awaitTurnEnd();
        assertEquals("saved-42", paramsOf("session/prompt").get("sessionId"));
        assertEquals("Second message", on(() -> model.text(model.items().get(model.items().size() - 1))));
    }

    @Test
    void aConversationThatCannotBeReopenedStartsANewOneWithANote() throws Exception {
        startLoading("load-fails", "gone-1");
        await("ready", () -> model.state() == State.READY && "session-1".equals(session.sessionId()));
        assertEquals(1, receivedCount("session/load"));
        assertEquals(1, receivedCount("session/new"), "a new conversation instead");
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size(), on(this::transcript));
        assertEquals(1, on(() -> model.items().size()), "the replayed history is dropped: " + on(this::transcript));
        String note = on(() -> model.text(notes.get(0)));
        assertEquals("The conversation saved with net.tapn isn't available on this computer (Claude keeps conversations for 30 days "
            + "unless cleanupPeriodDays is raised); a new one starts.", note);
        assertEquals(Note.Level.INFO, notes.get(0).level(), "said softly: files from other computers have this");
        assertTrue(on(() -> model.detail(notes.get(0))).contains("Resource not found: gone-1"), "the agent's reason is the detail");
    }

    @Test
    void anAgentThatCannotReopenConversationsNeverGetsSessionLoad() throws Exception {
        startLoading("normal", "saved-1");
        await("ready", () -> model.state() == State.READY && "session-1".equals(session.sessionId()));
        assertEquals(0, receivedCount("session/load"));
        assertFalse(on(session::canLoadSession), "its conversation id is not worth keeping");
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size(), on(this::transcript));
        assertEquals("The conversation saved with net.tapn can't be reopened (the agent cannot reopen conversations); a new one "
            + "starts.", on(() -> model.text(notes.get(0))));
    }

    @Test
    void aConversationIsWorthKeepingOnlyOnceTheAgentAnsweredInIt() throws Exception {
        start("load", true);
        await("ready", () -> model.state() == State.READY);
        assertFalse(on(session::canLoadSession), "an empty conversation, which the agent may not have stored");
        assertTrue(on(() -> session.prompt("Hello")));
        awaitTurnEnd();
        assertTrue(on(session::canLoadSession));
        on(() -> {
            session.newConversation();
            return null;
        });
        await("ready again", () -> model.state() == State.READY && "session-2".equals(session.sessionId()));
        assertFalse(on(session::canLoadSession), "a new conversation starts empty");
    }

    @Test
    void earlierNotesStayWhenTheConversationCannotBeReopened() throws Exception {
        startLoading("no-http", "saved-1");
        await("ready", () -> model.state() == State.READY && "session-1".equals(session.sessionId()));
        List<Note> notes = items(Note.class);
        assertEquals(2, notes.size(), on(this::transcript));
        assertTrue(on(() -> model.text(notes.get(0))).startsWith("This agent cannot be handed TAPAAL's endpoint"));
        assertTrue(on(() -> model.text(notes.get(1))).startsWith("The conversation saved with net.tapn can't be reopened"));
    }

    @Test
    void aMessageTypedWhileReopeningFollowsTheHistory() throws Exception {
        startLoading("load", "saved-42");
        assertTrue(on(() -> session.prompt("early")));
        await("the history and the message", () -> model.items().size() >= 5);
        awaitReceived("the prompt", m -> "session/prompt".equals(m.get("method")));
        awaitTurnEnd();
        List<Item> items = on(() -> List.copyOf(model.items()));
        assertEquals(List.of("UserMessage", "AgentMessage", "ToolCall", "ToolCall", "UserMessage"),
            items.subList(0, 5).stream().map(i -> i.getClass().getSimpleName()).toList(), on(this::transcript));
        assertEquals("early", on(() -> model.text(items.get(4))));
        assertEquals(2, items(ChatModel.UserMessage.class).size(), "shown once");
    }

    @Test
    void aMessageTypedWhileAFailedReopeningRanGoesToTheNewConversation() throws Exception {
        startLoading("load-fails", "gone-1");
        assertTrue(on(() -> session.prompt("early")));
        awaitReceived("the prompt", m -> "session/prompt".equals(m.get("method")));
        awaitTurnEnd();
        assertEquals("session-1", paramsOf("session/prompt").get("sessionId"));
        List<Item> items = on(() -> List.copyOf(model.items()));
        assertInstanceOf(Note.class, items.get(0), on(this::transcript));
        assertEquals("early", on(() -> model.text(items.get(1))));
        assertEquals(1, items(ChatModel.UserMessage.class).size(), "the replayed history was dropped, the message shown once");
    }

    @Test
    void aReopeningThatTakesTooLongStartsANewConversation() throws Exception {
        on(() -> {
            session.setLoadTimeout(1000);
            return null;
        });
        startLoading("load-silent", "saved-1");
        await("ready", () -> model.state() == State.READY && "session-1".equals(session.sessionId()));
        assertTrue(on(session::isAlive), "the agent was not stopped");
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size(), on(this::transcript));
        assertEquals("The conversation saved with net.tapn can't be reopened (the agent did not reopen it within 1 seconds); a new "
            + "one starts.", on(() -> model.text(notes.get(0))));
    }

    @Test
    void aMessageSentWhileStartingWaitsForTheSession() throws Exception {
        start("normal", true);
        assertTrue(on(() -> session.prompt("early")));
        awaitReceived("the prompt", m -> "session/prompt".equals(m.get("method")));
        awaitTurnEnd();
        assertEquals(1, items(ChatModel.UserMessage.class).size());
        assertEquals(State.READY, on(model::state));
    }

    @Test
    void whileChangesAreRefusedTheAgentIsSwitchedToAModeThatAsks() throws Exception {
        start("modes", true);
        await("ready", () -> model.state() == State.READY);
        List<Map<String, Object>> switches = received().stream().filter(m -> "session/set_mode".equals(m.get("method"))).toList();
        assertEquals(1, switches.size(), "switched before the session is ready");
        assertEquals(Map.of("sessionId", "session-1", "modeId", "default"), switches.get(0).get("params"));
        on(() -> session.prompt("go"));
        awaitTurnEnd();
        assertEquals(2, received().stream().filter(m -> "session/set_mode".equals(m.get("method"))).count(),
            "switched back when the agent moves to Accept edits during a turn");
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size(), "the switch at the start is routine and not told: " + on(this::transcript));
        assertEquals(Note.Level.INFO, notes.get(0).level());
        String text = on(() -> model.text(notes.get(0)));
        assertTrue(text.contains("switched to mode \"Accept edits\"") && text.contains("switched it to \"Always ask\""), text);
    }

    @Test
    void anAgentThatDoesNotSwitchIsWarnedAbout() throws Exception {
        start("modes-fixed", true);
        await("ready", () -> model.state() == State.READY);
        List<Note> notes = items(Note.class);
        assertEquals(1, notes.size(), on(this::transcript));
        assertEquals(Note.Level.WARNING, notes.get(0).level());
        assertTrue(on(() -> model.text(notes.get(0))).contains("started in mode \"Bypass permissions\""));
    }

    @Test
    void anAgentThatStaysInItsModeIsWarnedAboutOnceAndNotSwitchedAgain() throws Exception {
        start("modes-sticky", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("go"));
        awaitTurnEnd();
        // Once from Bypass permissions at the start, once from Accept edits in the turn; never again from Bypass
        // permissions, though the agent went back to it after each switch.
        assertEquals(2, received().stream().filter(m -> "session/set_mode".equals(m.get("method"))).count(),
            on(this::transcript));
        List<Note> notes = items(Note.class);
        assertTrue(notes.stream().noneMatch(n -> n.level() == Note.Level.INFO), "no false \"switched\" note: " + on(this::transcript));
        assertTrue(on(() -> model.text(notes.get(0))).contains("started in mode \"Bypass permissions\""), on(this::transcript));
    }

    @Test
    void messagesWaitUntilTheModeIsSwitched() throws Exception {
        start("modes-slow", true);
        awaitReceived("set_mode", m -> "session/set_mode".equals(m.get("method")));
        assertTrue(on(() -> session.prompt("first")), "waits");
        assertFalse(on(() -> session.prompt("second")), "only one message waits");
        await("the turn", () -> received().stream().anyMatch(m -> "session/prompt".equals(m.get("method"))));
        awaitTurnEnd();
        List<Map<String, Object>> prompts = received().stream().filter(m -> "session/prompt".equals(m.get("method"))).toList();
        assertEquals(1, prompts.size());
        long setMode = received().stream().filter(m -> "session/set_mode".equals(m.get("method"))).count();
        assertTrue(setMode >= 1);
        assertTrue(Json.write(prompts.get(0)).contains("first"));
    }

    @Test
    void aNewConversationIgnoresTheOldSessionsModeSwitch() throws Exception {
        start("modes-slow", true);
        awaitReceived("set_mode", m -> "session/set_mode".equals(m.get("method")));
        on(() -> {
            session.newConversation();
            return session.prompt("hello");
        });
        await("the turn", () -> received().stream().anyMatch(m -> "session/prompt".equals(m.get("method"))));
        awaitTurnEnd();
        List<Map<String, Object>> prompts = received().stream().filter(m -> "session/prompt".equals(m.get("method"))).toList();
        assertEquals(1, prompts.size());
        assertEquals("session-2", ((Map<?, ?>) prompts.get(0).get("params")).get("sessionId"));
        assertTrue(items(Note.class).isEmpty(), "nothing from session 1's switch, and session 2's is routine: " + on(this::transcript));
    }

    @Test
    void turningRefusalOnSwitchesTheModeAndSaysTheToolsNeedANewConversation() throws Exception {
        start("modes", false);
        await("ready", () -> model.state() == State.READY);
        on(() -> {
            session.setRefuseChanges(true);
            return null;
        });
        awaitReceived("set_mode", m -> "session/set_mode".equals(m.get("method")));
        await("the switch", () -> model.items().stream().filter(Note.class::isInstance).count() == 3);
        String text = on(this::transcript);
        assertTrue(text.contains("Start a new conversation to also take Claude Code's file and shell tools away"), text);
        assertTrue(text.contains("TAPAAL switched it to \"Always ask\""), text);
    }

    @Test
    void withoutRefusalAModeThatDoesNotAskIsWarnedAboutAndNotChanged() throws Exception {
        start("modes", false);
        await("ready", () -> model.state() == State.READY);
        assertEquals(Map.of("claudeCode", Map.of("options", Map.of("allowedTools", List.of("mcp__tapaal"))),
                "systemPrompt", Map.of("append", AcpSession.CHAT_CONTEXT)),
            paramsOf("session/new").get("_meta"), "TAPAAL's tools allowed, none forbidden");
        assertEquals(dir.toFile().getAbsolutePath(), paramsOf("session/new").get("cwd"), "without refusal the agent runs in the net's folder");
        on(() -> session.prompt("go"));
        awaitTurnEnd();
        List<Note> warnings = items(Note.class).stream().filter(n -> n.level() == Note.Level.WARNING).toList();
        assertEquals(2, warnings.size(), on(this::transcript));
        String first = on(() -> model.text(warnings.get(0)));
        assertTrue(first.contains("started in mode \"Bypass permissions\"") && first.contains("\"Always ask\""), first);
        assertTrue(on(() -> model.text(warnings.get(1))).contains("is now in mode \"Accept edits\""));
        assertTrue(received().stream().noneMatch(m -> String.valueOf(m.get("method")).contains("mode")), "TAPAAL changes no mode");
    }

    @Test
    void anAgentThatDoesNotAnswerAtStartIsStoppedWithItsOutput() throws Exception {
        on(() -> {
            // long enough for the fake agent's JVM to start and say so on stderr, even on a slow machine
            session.setStartupTimeouts(8000, 200, 500);
            return null;
        });
        start("silent", true);
        awaitReceived("initialize", m -> "initialize".equals(m.get("method")));
        await("the error", () -> model.state() == State.ERROR);
        List<Note> notes = items(Note.class);
        assertEquals(2, notes.size(), on(this::transcript));
        assertEquals(Note.Level.INFO, notes.get(0).level());
        assertEquals("Still starting the agent… (a first start may download it)", on(() -> model.text(notes.get(0))),
            "said before giving up");
        Note note = notes.get(1);
        assertEquals(Note.Level.ERROR, note.level());
        assertTrue(on(() -> model.text(note)).contains("did not answer initialize within"), on(this::transcript));
        assertTrue(on(() -> model.detail(note)).contains("fake agent started"));
        assertFalse(on(session::isAlive));
    }

    @Test
    void aPermissionRequestWithoutOptionsCanBeDismissed() throws Exception {
        start("permission-none", false);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("go"));
        await("the permission card", () -> model.openPermissions().size() == 1);
        ChatModel.Permission p = items(ChatModel.Permission.class).get(0);
        assertTrue(p.options().isEmpty());
        on(() -> {
            session.dismiss(p);
            return null;
        });
        awaitTurnEnd();
        assertEquals("Dismissed", p.answer());
        assertTrue(on(this::transcript).endsWith("Note: Stopped.\n"), "the agent got cancelled: " + on(this::transcript));
    }

    @Test
    void anAgentThatClosesItsOutputButRunsOnIsEnded() throws Exception {
        start("close-stdout", true);
        await("the error", () -> model.state() == State.ERROR);
        long pid = received().stream().filter(m -> m.containsKey("pid")).map(m -> (Long) m.get("pid")).findFirst().orElseThrow();
        awaitGone(pid);
    }

    @Test
    void closingEndsWhatTheAgentStartedEvenWhenItWasOrphaned() throws Exception {
        AcpConnection connection = AcpConnection.start(fakeAgent("orphan", log), dir.toFile(), new AcpConnection.Handler() {
            @Override
            public void notification(String method, Map<String, Object> params) {
            }

            @Override
            public void request(AcpConnection.Incoming request) {
            }

            @Override
            public void closed(Integer exitCode) {
            }
        });
        try {
            awaitReceived("the sleeper's pid", m -> m.containsKey("sleeper"));
            long sleeper = received().stream().filter(m -> m.containsKey("sleeper")).map(m -> (Long) m.get("sleeper")).findFirst().orElseThrow();
            // The fake agent ends on its own when its stdin closes, leaving the sleeper behind as no one's descendant.
            connection.close(3000);
            awaitGone(sleeper);
        } finally {
            connection.close(0);
        }
    }

    /** Waits until the process (one this test's agent started) is gone. */
    private static void awaitGone(long pid) throws Exception {
        long end = System.currentTimeMillis() + WAIT_MILLIS;
        while (System.currentTimeMillis() < end) {
            Optional<ProcessHandle> p = ProcessHandle.of(pid);
            if (p.isEmpty() || !p.get().isAlive()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("process " + pid + " still runs");
    }

    @Test
    void theRefusalPolicy() {
        assertEquals(List.of(), AcpSession.mcpServers(true, null, TOKEN), "endpoint off");
        assertEquals(List.of(), AcpSession.mcpServers(false, URL, TOKEN));
        Set<String> tools = Set.of("editNet", "getModel");
        assertTrue(AcpSession.refused("edit", "Write a.txt", tools));
        assertTrue(AcpSession.refused("delete", null, tools));
        assertTrue(AcpSession.refused("move", "mv a b", tools));
        assertTrue(AcpSession.refused("execute", "rm -rf /", tools));
        assertFalse(AcpSession.refused("read", "Read a.txt", tools));
        assertFalse(AcpSession.refused("search", "Grep", tools));
        assertFalse(AcpSession.refused("think", "Plan", tools));
        assertFalse(AcpSession.refused("fetch", "Fetch", tools));
        assertFalse(AcpSession.refused("switch_mode", "Plan mode", tools));
        // Anything else is refused: a kind TAPAAL does not know, "other", or none.
        assertTrue(AcpSession.refused("other", "Fetch", tools));
        assertTrue(AcpSession.refused("copy", "cp a b", tools));
        assertTrue(AcpSession.refused(null, "Something", tools));
        assertFalse(AcpSession.refused("other", "mcp__tapaal__getModel", tools), "TAPAAL's own tools, whatever their kind");
        assertFalse(AcpSession.refused(null, "mcp__tapaal__getModel", tools), "no kind counts as an unknown one");
        assertFalse(AcpSession.refused("edit", "mcp__tapaal__editNet", tools), "TAPAAL's own tools are undoable edits of the net");
        // The title is the agent's: only an exact, registered TAPAAL tool name is let through, and only as an edit.
        assertTrue(AcpSession.refused("edit", "mcp__tapaal__editNet rm -rf ~", tools), "a spoofed prefix with a space");
        assertTrue(AcpSession.refused("edit", "mcp__tapaal__editNet;rm -rf ~", tools), "with ;");
        assertTrue(AcpSession.refused("edit", "mcp__tapaal__writeFile", tools), "an unknown tool");
        assertFalse(AcpSession.refused("edit", "tapaal: editNet", tools), "claude-agent-acp's title");
        assertTrue(AcpSession.refused("edit", "tapaal: editNet; rm", tools));
        assertEquals("editNet", AcpSession.tapaalTool("tapaal: editNet", tools));
        assertNull(AcpSession.tapaalTool("tapaal: writeFile", tools));
        assertNull(AcpSession.tapaalTool("other: editNet", tools));
        assertTrue(AcpSession.refused("edit", "MCP__TAPAAL__editNet", tools));
        assertTrue(AcpSession.refused("edit", "mcp__tapaal__editNet", Set.of()), "no endpoint, no exemption");
        assertTrue(AcpSession.refused("execute", "mcp__tapaal__editNet", tools), "TAPAAL's tools never execute");
        assertTrue(AcpSession.refused("delete", "mcp__tapaal__editNet", tools));
        assertTrue(AcpSession.refused("move", "mcp__tapaal__editNet", tools));
        assertNull(AcpSession.rejectOption(List.of(new ChatModel.Option("a", "Allow", "allow_once"))));
        assertEquals("r2", AcpSession.rejectOption(List.of(new ChatModel.Option("r1", "Never", "reject_always"),
            new ChatModel.Option("r2", "No", "reject_once"))).id());
    }

    @Test
    void whichModesAskAndWhichDoNot() {
        assertTrue(AcpSession.doesNotAsk("bypassPermissions", "Bypass permissions"));
        assertTrue(AcpSession.doesNotAsk("acceptEdits", "Accept edits"));
        assertTrue(AcpSession.doesNotAsk("yolo", "YOLO"));
        assertTrue(AcpSession.doesNotAsk("autoEdit", "Auto edit"));
        assertTrue(AcpSession.doesNotAsk("full-access", "Full access"));
        assertTrue(AcpSession.doesNotAsk("auto", "Auto"));
        assertFalse(AcpSession.doesNotAsk("default", "Always ask"));
        assertFalse(AcpSession.doesNotAsk("plan", "Plan"));
        assertFalse(AcpSession.doesNotAsk("read-only", "Read only"));
        assertTrue(AcpSession.asks("default", "Always ask"));
        assertTrue(AcpSession.asks("default", "Manual"), "claude-agent-acp's name for its asking mode");
        assertFalse(AcpSession.asks("plan", "Plan"));
    }

    @Test
    void theNotesForWhyATurnStopped() {
        assertNull(AcpSession.stopNote("end_turn"));
        assertEquals("Stopped.", AcpSession.stopNote("cancelled"));
        assertTrue(AcpSession.stopNote("max_tokens").contains("maximum length"));
        assertTrue(AcpSession.stopNote("refusal").contains("refused"));
        assertInstanceOf(String.class, AcpSession.stopNote("something_else"));
    }
    private List<String> promptTexts() throws Exception {
        List<String> texts = new ArrayList<>();
        for (Map<String, Object> m : received()) {
            if (!"session/prompt".equals(m.get("method"))) continue;
            List<?> blocks = (List<?>) ((Map<?, ?>) m.get("params")).get("prompt");
            texts.add((String) ((Map<?, ?>) blocks.get(0)).get("text"));
        }
        return texts;
    }

    @Test
    void anAnswerToAQuestionGoesToTheAgentAsTheNextMessage() throws Exception {
        start("normal", true);
        await("ready", () -> model.state() == State.READY);
        ChatModel.Question q = on(() -> model.addQuestion("Which layout?",
            List.of(new ChatModel.Choice("Left to right", ""), new ChatModel.Choice("Top down", "")), false, true));
        assertTrue(on(() -> session.answer(q, " Top down ")));
        await("the answer was sent", () -> promptTexts().size() == 1);
        assertEquals(List.of("Answer to \"Which layout?\": Top down"), promptTexts());
        assertEquals("Top down", on(q::answer));
        await("the answer shows as the user's message", () -> itemsHere(ChatModel.UserMessage.class).size() == 1);
        assertEquals("Top down", on(() -> model.text(itemsHere(ChatModel.UserMessage.class).get(0))), "the answer, not the message to the agent");
        assertTrue(on(q::sent), "the card no longer shows it");
        assertTrue(on(() -> model.items().indexOf(q) < model.items().indexOf(itemsHere(ChatModel.UserMessage.class).get(0))));
        assertTrue(on(() -> model.openQuestions().isEmpty()));
        awaitTurnEnd();
        assertFalse(on(() -> session.answer(q, "Left to right")), "a question is answered once");
        assertEquals(1, promptTexts().size());
    }

    @Test
    void anAnswerGivenWhileTheAgentStillWorksIsSentWhenItsTurnEnds() throws Exception {
        start("slow", false); // its turn ends when its permission request is answered
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Ask me"));
        await("the permission card", () -> model.openPermissions().size() == 1);
        ChatModel.Question first = on(() -> model.addQuestion("Which?", List.of(new ChatModel.Choice("A", ""), new ChatModel.Choice("B", "")), false, true));
        ChatModel.Question second = on(() -> model.addQuestion("And?", List.of(new ChatModel.Choice("C", ""), new ChatModel.Choice("D", "")), true, false));
        assertTrue(on(() -> session.answer(first, "B")));
        assertTrue(on(() -> session.answer(second, "\"C\", \"D\"")));
        Thread.sleep(300);
        assertEquals(List.of("Ask me"), promptTexts(), "nothing is sent while the turn runs");

        on(() -> {
            ChatModel.Permission p = model.openPermissions().get(0);
            session.answer(p, p.options().get(0));
            return null;
        });
        await("the answers were sent", () -> promptTexts().size() == 2);
        assertEquals("Answer to \"Which?\": B\nAnswer to \"And?\": \"C\", \"D\"", promptTexts().get(1), "both, in one message");
        await("the answers show as the user's messages", () -> itemsHere(ChatModel.UserMessage.class).size() == 3);
        List<ChatModel.UserMessage> messages = items(ChatModel.UserMessage.class);
        assertEquals(List.of("Ask me", "B", "\"C\", \"D\""), on(() -> messages.stream().map(model::text).toList()));
        // after the rest of the turn in which they were given (its permission card), as they were sent
        assertTrue(on(() -> model.items().indexOf(messages.get(1)) > model.items().indexOf(itemsHere(ChatModel.Permission.class).get(0))),
            on(this::transcript));
        assertNull(on(first::note));
    }

    @Test
    void stoppingTheAgentDropsTheAnswersWaitingForTheEndOfItsTurn() throws Exception {
        start("slow-no-permission", true); // its turn runs until cancelled
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Ask me"));
        await("the agent's first words", () -> transcript().contains("Working on it"));
        ChatModel.Question q = on(() -> model.addQuestion("Which?", List.of(new ChatModel.Choice("A", ""), new ChatModel.Choice("B", "")), false, true));
        assertTrue(on(() -> session.answer(q, "B")));
        on(() -> {
            session.cancel();
            return null;
        });
        awaitTurnEnd();
        Thread.sleep(300);
        assertEquals(List.of("Ask me"), promptTexts(), "Stop does not start the agent again with the answer");
        assertEquals("B", on(q::answer));
        assertEquals(AcpSession.ANSWER_STOPPED, on(q::note), "the card says the answer was not sent");
        assertEquals(State.READY, on(model::state));
    }

    @Test
    void anAnswerGivenBeforeTheSessionIsReadyGoesBeforeAMessageTypedAfterIt() throws Exception {
        start("modes-slow", true); // the session is ready only after the agent's late answer to set_mode
        ChatModel.Question q = on(() -> {
            assertNotEquals(State.READY, model.state(), "the session must not be ready yet");
            ChatModel.Question question = model.addQuestion("Which?", List.of(new ChatModel.Choice("A", ""), new ChatModel.Choice("B", "")), false, true);
            assertTrue(session.answer(question, "A"));
            assertTrue(session.prompt("And now lay it out"));
            return question;
        });
        await("the prompt", () -> promptTexts().size() == 1);
        Thread.sleep(300);
        assertEquals(List.of("Answer to \"Which?\": A\n\nAnd now lay it out"), promptTexts(),
            "the answer first, then the message, in one prompt");
        assertNull(on(q::note));
        assertEquals(List.of("A", "And now lay it out"), on(() -> itemsHere(ChatModel.UserMessage.class).stream().map(model::text).toList()),
            "shown in the order sent");
    }

    @Test
    void anAnswerIsNotKeptForANewConversation() throws Exception {
        start("slow-no-permission", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Ask me"));
        await("the agent's first words", () -> transcript().contains("Working on it"));
        ChatModel.Question q = on(() -> model.addQuestion("Which?", List.of(new ChatModel.Choice("A", ""), new ChatModel.Choice("B", "")), false, true));
        assertTrue(on(() -> session.answer(q, "A")));
        on(() -> {
            session.newConversation();
            return null;
        });
        await("the new session", () -> received().stream().filter(m -> "session/new".equals(m.get("method"))).count() == 2
            && model.state() == State.READY);
        Thread.sleep(300);
        assertEquals(List.of("Ask me"), promptTexts(), "Reset chat drops the answer of the old conversation");
    }
    @Test
    void whenTheAgentEndsItsQuestionsCloseAndAKeptAnswerIsMarkedNotSent() throws Exception {
        start("slow-no-permission", true);
        await("ready", () -> model.state() == State.READY);
        on(() -> session.prompt("Ask me"));
        await("the agent's first words", () -> transcript().contains("Working on it"));
        ChatModel.Question kept = on(() -> model.addQuestion("Which?", List.of(new ChatModel.Choice("A", ""), new ChatModel.Choice("B", "")), false, true));
        ChatModel.Question open = on(() -> model.addQuestion("And?", List.of(new ChatModel.Choice("C", ""), new ChatModel.Choice("D", "")), false, true));
        assertTrue(on(() -> session.answer(kept, "A")));
        on(() -> {
            session.close();
            return null;
        });
        assertEquals("A", on(kept::answer));
        assertEquals(AcpSession.ANSWER_NOT_SENT, on(kept::note), "the card says the answer did not reach the agent");
        assertEquals(AcpSession.QUESTION_ENDED, on(open::note));
        assertTrue(on(() -> model.openQuestions().isEmpty()));
        assertFalse(on(() -> session.answer(open, "C")), "a closed question takes no answer, so no new agent gets it");
        assertEquals(List.of("Ask me"), promptTexts());
    }

    /** A PNG's first bytes: enough for an attachment to be an image. */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> promptBlocks() throws Exception {
        awaitReceived("a prompt", m -> "session/prompt".equals(m.get("method")));
        return (List<Map<String, Object>>) paramsOf("session/prompt").get("prompt");
    }

    @Test
    void attachedFilesGoWithTheMessageAsTheirContentWhenTheAgentTakesThem() throws Exception {
        Path notes = Files.writeString(dir.resolve("spec.md"), "The machine must never jam.\n");
        Path picture = Files.write(dir.resolve("sketch.png"), PNG);
        start("attachments", true);
        await("ready", () -> model.state() == State.READY);
        assertTrue(on(() -> session.acceptsImages()));
        Path paper = Files.writeString(dir.resolve("paper.pdf"), "%PDF-1.7");
        assertTrue(on(() -> session.prompt("Model this", List.of(Attachment.of(notes.toFile()), Attachment.of(picture.toFile()),
            Attachment.of(paper.toFile())))));
        List<Map<String, Object>> blocks = promptBlocks();
        assertEquals(Map.of("type", "text", "text", "Model this"), blocks.get(0));
        assertEquals(Map.of("type", "resource", "resource", Map.of("uri", "attachment:spec.md", "mimeType", "text/markdown",
            "text", "The machine must never jam.\n")), blocks.get(1), "a text file as an embedded resource");
        assertEquals("image", blocks.get(2).get("type"));
        assertEquals("image/png", blocks.get(2).get("mimeType"));
        assertEquals(java.util.Base64.getEncoder().encodeToString(PNG), blocks.get(2).get("data"));
        assertEquals(Map.of("type", "resource", "resource", Map.of("uri", "attachment:paper.pdf", "mimeType", "application/pdf",
            "blob", java.util.Base64.getEncoder().encodeToString("%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))), blocks.get(3),
            "a PDF as an embedded resource with its bytes (Claude's adapter makes it a document)");
        assertEquals(4, blocks.size());
        assertFalse(Json.write(blocks).contains(dir.toString()), "only the files' names go to the agent, not their folders");
        awaitTurnEnd();
        Item message = on(() -> model.items().get(0));
        assertEquals("Model this\n\nAttached: spec.md, sketch.png, paper.pdf", on(() -> model.text(message)), "the files are shown by name");
    }

    @Test
    void anAgentThatTakesNoFilesGetsATextFilesTextInTheMessageAndNoImage() throws Exception {
        Path notes = Files.writeString(dir.resolve("spec.txt"), "never jam");
        Path picture = Files.write(dir.resolve("sketch.png"), PNG);
        Path paper = Files.writeString(dir.resolve("paper.pdf"), "%PDF-1.7");
        start("normal", true);
        await("ready", () -> model.state() == State.READY);
        assertFalse(on(() -> session.acceptsImages()), "the agent said it takes no images");
        assertFalse(on(() -> session.acceptsPdfs()), "nor embedded files");
        assertTrue(on(() -> session.prompt("", List.of(Attachment.of(notes.toFile()), Attachment.of(picture.toFile()),
            Attachment.of(paper.toFile())))), "a message of files only");
        List<Map<String, Object>> blocks = promptBlocks();
        assertEquals(List.of(Map.of("type", "text", "text", "Attached file spec.txt:\n```\nnever jam\n```")), blocks,
            "the text inline, and the image left out");
        assertTrue(items(Note.class).stream().anyMatch(n -> {
            try {
                return on(() -> model.text(n)).equals("Fake agent does not take images or PDFs, so sketch.png, paper.pdf was left out of the message.");
            } catch (Exception e) {
                return false;
            }
        }), on(this::transcript));
        awaitTurnEnd();
    }

    @Test
    void aMessageTypedWhileTheAgentStartsKeepsItsFiles() throws Exception {
        Path notes = Files.writeString(dir.resolve("spec.txt"), "never jam");
        start("attachments", true);
        assertTrue(on(() -> session.prompt("Read this", List.of(Attachment.of(notes.toFile())))), "queued until the agent is ready");
        List<Map<String, Object>> blocks = promptBlocks();
        assertEquals(2, blocks.size(), blocks.toString());
        assertEquals("resource", blocks.get(1).get("type"));
        awaitTurnEnd();
    }
}
