package net.tapaal.mcp.acp;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The chat panel's ACP client against {@link FakeAcpAgent}, a scripted agent started as a process of its own with this
 * JVM's java. No real agent and no network. Each test ends the agent it started.
 */
@Timeout(60)
class AcpSessionTest {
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
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = location(FakeAcpAgent.class) + File.pathSeparator + location(Json.class);
        return List.of(java, "-cp", classpath, FakeAcpAgent.class.getName(), behaviour, log.toString());
    }

    private static String location(Class<?> c) throws URISyntaxException {
        return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    private void start(String behaviour, boolean refuse) throws Exception {
        AcpSession.Launch launch = new AcpSession.Launch(fakeAgent(behaviour, log), dir.toFile(), "Claude Code", URL, TOKEN, refuse);
        assertFalse(launch.toString().contains(TOKEN));
        on(() -> {
            session.start(launch);
            return null;
        });
    }

    /** Runs on the events thread, where the session and its model live. */
    private <T> T on(Callable<T> task) throws Exception {
        return events.submit(task).get(30, TimeUnit.SECONDS);
    }

    private void await(String what, Callable<Boolean> condition) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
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
        return on(() -> {
            List<T> found = new ArrayList<>();
            for (Item i : model.items()) if (type.isInstance(i)) found.add(type.cast(i));
            return found;
        });
    }

    /** The messages the fake agent received, parsed. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> received() throws Exception {
        List<Map<String, Object>> messages = new ArrayList<>();
        if (!Files.exists(log)) return messages;
        for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
            messages.add((Map<String, Object>) Json.parse(line));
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
        long end = System.currentTimeMillis() + 30_000;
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
        assertEquals(dir.toFile().getAbsolutePath(), newSession.get("cwd"));
        assertEquals(List.of(Map.of("type", "http", "name", "tapaal", "url", URL,
                "headers", List.of(Map.of("name", "Authorization", "value", "Bearer " + TOKEN)))),
            newSession.get("mcpServers"));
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
        awaitReceived("the refusal of fs/read_text_file", m -> Long.valueOf(900).equals(m.get("id"))
            && m.get("error") instanceof Map<?, ?> e && Long.valueOf(-32601).equals(e.get("code")));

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
    void otherRequestsAskTheUser() throws Exception {
        start("permission-other", true);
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
    void stopCancelsTheOpenPermissionRequestAndTheTurnEndsCancelled() throws Exception {
        start("slow", true);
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
    void aMessageSentWhileStartingWaitsForTheSession() throws Exception {
        start("normal", true);
        assertTrue(on(() -> session.prompt("early")));
        awaitReceived("the prompt", m -> "session/prompt".equals(m.get("method")));
        awaitTurnEnd();
        assertEquals(1, items(ChatModel.UserMessage.class).size());
        assertEquals(State.READY, on(model::state));
    }

    @Test
    void pureParts() {
        assertEquals(List.of(), AcpSession.mcpServers(true, null, TOKEN), "endpoint off");
        assertEquals(List.of(), AcpSession.mcpServers(false, URL, TOKEN));
        assertTrue(AcpSession.refused("edit", "Write a.txt"));
        assertTrue(AcpSession.refused("delete", null));
        assertTrue(AcpSession.refused("move", "mv a b"));
        assertTrue(AcpSession.refused("execute", "rm -rf /"));
        assertFalse(AcpSession.refused("read", "Read a.txt"));
        assertFalse(AcpSession.refused("other", "Fetch"));
        assertFalse(AcpSession.refused("edit", "mcp__tapaal__editNet"), "TAPAAL's own tools are undoable edits of the net");
        assertNull(AcpSession.rejectOption(List.of(new ChatModel.Option("a", "Allow", "allow_once"))));
        assertEquals("r2", AcpSession.rejectOption(List.of(new ChatModel.Option("r1", "Never", "reject_always"),
            new ChatModel.Option("r2", "No", "reject_once"))).id());
        assertNull(AcpSession.stopNote("end_turn"));
        assertEquals("Stopped.", AcpSession.stopNote("cancelled"));
        assertTrue(AcpSession.stopNote("max_tokens").contains("maximum length"));
        assertTrue(AcpSession.stopNote("refusal").contains("refused"));
        assertInstanceOf(String.class, AcpSession.stopNote("something_else"));
    }
}
