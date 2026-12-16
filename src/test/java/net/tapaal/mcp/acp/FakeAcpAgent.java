package net.tapaal.mcp.acp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.tapaal.mcp.json.Json;

/**
 * A scripted Agent Client Protocol agent for the tests, run as its own process: {@code FakeAcpAgent behaviour logFile}.
 * Every line it receives is appended to the log file. Behaviours: normal, permission-edit, permission-other, slow,
 * auth, no-http, wrong-version, crash, exit-at-start, slow-no-permission, modes, modes-fixed (refuses session/set_mode), modes-sticky (stays in its mode), modes-slow (answers set_mode late), silent (never answers), permission-none
 * (a request without options), close-stdout (closes its output after initialize and runs on; logs {"pid": its pid}),
 * orphan (starts a sleep 60 that outlives it; logs {"sleeper": its pid}). Behaviours with "load" in their name advertise
 * loadSession: load (session/load replays an earlier user message, answer, a finished and an unfinished tool call,
 * then answers), load-fails (replays the same, then session/load is an error), load-silent (never answers session/load),
 * load-slow (as load, and a turn runs like slow-no-permission's). attachments: as normal, and takes images and embedded files
 * in a message (the others take neither). permission-fetch: each turn asks to fetch from arxiv.org, the third from example.org.
 * permission-fetch-twice: a turn asks for two pages of arxiv.org at once, without "allow once" but with a broader option first.
 */
public final class FakeAcpAgent {
    private final String behaviour;
    private final Path log;
    private int fetches;
    private final PrintStream out;
    private Object promptId;
    private String sessionId;
    private String token = "";
    private boolean authenticated;
    private int sessions;

    private FakeAcpAgent(String behaviour, Path log) {
        this.behaviour = behaviour;
        this.log = log;
        this.out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    }

    /** The command that runs the fake agent: this JVM's java with the test and main classes. */
    public static List<String> command(String behaviour, Path log) throws java.net.URISyntaxException {
        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = location(FakeAcpAgent.class) + java.io.File.pathSeparator + location(Json.class);
        return List.of(javaBin, "-cp", classpath, FakeAcpAgent.class.getName(), behaviour, log.toString());
    }

    private static String location(Class<?> c) throws java.net.URISyntaxException {
        return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("exit-at-start")) {
            System.err.println("sh: fake-acp: command not found");
            System.exit(127);
        }
        new FakeAcpAgent(args[0], Path.of(args[1])).run();
    }

    private void run() throws IOException {
        System.err.println("fake agent started");
        if (behaviour.equals("close-stdout")) logJson(Map.of("pid", ProcessHandle.current().pid()));
        if (behaviour.equals("orphan")) {
            Process sleeper = new ProcessBuilder("sleep", "60").start();
            logJson(Map.of("sleeper", sleeper.pid()));
        }
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            Files.writeString(log, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            Map<?, ?> message;
            try {
                message = (Map<?, ?>) Json.parse(line);
            } catch (Json.ParseException e) {
                continue;
            }
            Object method = message.get("method");
            Map<?, ?> params = message.get("params") instanceof Map<?, ?> p ? p : Map.of();
            if (method == null) {
                answered(message);
            } else if (message.containsKey("id")) {
                request(message.get("id"), (String) method, params);
            } else if ("session/cancel".equals(method) && List.of("slow-no-permission", "load-slow").contains(behaviour) && promptId != null) {
                endTurn("cancelled");
            }
        }
    }

    private void logJson(Map<String, Object> entry) throws IOException {
        Files.writeString(log, Json.write(entry) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private void request(Object id, String method, Map<?, ?> params) {
        if (behaviour.equals("silent")) return;
        switch (method) {
            case "initialize" -> {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("protocolVersion", behaviour.equals("wrong-version") ? 2 : 1);
                result.put("agentCapabilities", Map.of("loadSession", behaviour.contains("load"),
                    "mcpCapabilities", Map.of("http", !behaviour.equals("no-http"), "sse", false),
                    "promptCapabilities", behaviour.equals("attachments") ? Map.of("image", true, "embeddedContext", true) : Map.of()));
                result.put("agentInfo", Map.of("name", "fake-agent", "title", "Fake agent", "version", "1.0"));
                result.put("authMethods", behaviour.equals("auth")
                    ? List.of(Map.of("id", "agent-login", "name", "Log in with the browser", "description", "Opens a browser"),
                        Map.of("id", "term-login", "name", "Log in in a terminal", "type", "terminal"))
                    : List.of());
                respond(id, result);
                if (behaviour.equals("close-stdout")) out.close();
            }
            case "authenticate" -> {
                authenticated = "agent-login".equals(params.get("methodId"));
                respond(id, Map.of());
            }
            case "session/new" -> {
                if (behaviour.equals("auth") && !authenticated) {
                    error(id, -32000, "Authentication required");
                    return;
                }
                if (params.get("mcpServers") instanceof List<?> servers && !servers.isEmpty()
                    && servers.get(0) instanceof Map<?, ?> server && server.get("headers") instanceof List<?> headers
                    && headers.get(0) instanceof Map<?, ?> header) {
                    token = String.valueOf(header.get("value")).replace("Bearer ", "");
                }
                sessionId = "session-" + (++sessions);
                if (behaviour.startsWith("modes")) {
                    respond(id, Map.of("sessionId", sessionId, "modes", Map.of("currentModeId", "bypassPermissions",
                        "availableModes", List.of(
                            Map.of("id", "default", "name", "Always ask"),
                            Map.of("id", "acceptEdits", "name", "Accept edits"),
                            Map.of("id", "plan", "name", "Plan"),
                            Map.of("id", "bypassPermissions", "name", "Bypass permissions")))));
                    return;
                }
                respond(id, Map.of("sessionId", sessionId));
            }
            case "session/load" -> {
                if (behaviour.equals("load-silent")) return;
                sessionId = String.valueOf(params.get("sessionId"));
                // The history first, as claude-agent-acp replays it, then the answer.
                update(chunk("user_message_chunk", null, "What did we do?"));
                update(chunk("agent_message_chunk", "h1", "We added a place."));
                update(Map.of("sessionUpdate", "tool_call", "toolCallId", "old-1", "title", "mcp__tapaal__editNet", "kind", "edit",
                    "status", "completed"));
                // A turn cut off when the conversation was left.
                update(Map.of("sessionUpdate", "tool_call", "toolCallId", "old-2", "title", "mcp__tapaal__verify", "kind", "other",
                    "status", "in_progress"));
                if (behaviour.equals("load-fails")) {
                    error(id, -32002, "Resource not found: " + params.get("sessionId"));
                    return;
                }
                respond(id, Map.of());
            }
            case "session/set_mode" -> {
                if (behaviour.equals("modes-fixed")) {
                    error(id, -32602, "Mode cannot be changed");
                } else if (behaviour.equals("modes-sticky")) {
                    // Like claude-agent-acp when Claude Code keeps its mode: it says so, and still answers success.
                    update(Map.of("sessionUpdate", "current_mode_update", "currentModeId", "bypassPermissions"));
                    respond(id, Map.of());
                } else if (behaviour.equals("modes-slow")) {
                    try {
                        Thread.sleep(700);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    respond(id, Map.of());
                } else {
                    respond(id, Map.of());
                }
            }
            case "session/prompt" -> prompt(id);
            default -> error(id, -32601, "Method not found: " + method);
        }
    }

    private void prompt(Object id) {
        promptId = id;
        switch (behaviour) {
            case "permission-edit", "permission-other", "slow" -> {
                String kind = behaviour.equals("permission-edit") ? "edit" : "other";
                String title = behaviour.equals("permission-edit") ? "Write notes.txt" : "mcp__tapaal__editNet";
                update(Map.of("sessionUpdate", "tool_call", "toolCallId", "call-9", "title", title, "kind", kind, "status", "pending"));
                send(Map.of("jsonrpc", "2.0", "id", 1000, "method", "session/request_permission", "params", Map.of(
                    "sessionId", sessionId,
                    "toolCall", Map.of("toolCallId", "call-9"),
                    "options", List.of(
                        Map.of("optionId", "allow-once", "name", "Allow once", "kind", "allow_once"),
                        Map.of("optionId", "allow-always", "name", "Always allow", "kind", "allow_always"),
                        Map.of("optionId", "reject-always", "name", "Always reject", "kind", "reject_always"),
                        Map.of("optionId", "reject-once", "name", "Reject", "kind", "reject_once")))));
            }
            case "permission-fetch" -> {
                String host = ++fetches == 3 ? "example.org" : "arxiv.org";
                send(Map.of("jsonrpc", "2.0", "id", 1000, "method", "session/request_permission", "params", Map.of(
                    "sessionId", sessionId,
                    "toolCall", Map.of("toolCallId", "fetch-" + fetches, "title", "Fetch https://" + host + "/" + fetches, "kind", "fetch"),
                    "options", List.of(
                        Map.of("optionId", "allow-once", "name", "Yes", "kind", "allow_once"),
                        Map.of("optionId", "allow-always", "name", "Yes, and don't ask again for " + host, "kind", "allow_always"),
                        Map.of("optionId", "reject-once", "name", "No", "kind", "reject_once")))));
            }
            case "permission-fetch-twice" -> {
                for (int i = 0; i < 2; i++) {
                    send(Map.of("jsonrpc", "2.0", "id", 1000 + i, "method", "session/request_permission", "params", Map.of(
                        "sessionId", sessionId,
                        "toolCall", Map.of("toolCallId", "fetch-" + i, "title", "Fetch https://arxiv.org/" + i, "kind", "fetch"),
                        "options", List.of(
                            Map.of("optionId", "allow-all", "name", "Always allow", "kind", "allow_always"),
                            Map.of("optionId", "allow-host", "name", "Yes, and don't ask again for arxiv.org", "kind", "allow_always"),
                            Map.of("optionId", "reject-once", "name", "No", "kind", "reject_once")))));
                }
            }
            case "slow-no-permission", "load-slow" -> update(chunk("agent_message_chunk", "m1", "Working on it"));
            case "modes", "modes-fixed", "modes-sticky", "modes-slow" -> {
                update(Map.of("sessionUpdate", "current_mode_update", "currentModeId", "acceptEdits"));
                update(Map.of("sessionUpdate", "current_mode_update", "currentModeId", "default"));
                endTurn("end_turn");
            }
            case "permission-none" -> send(Map.of("jsonrpc", "2.0", "id", 1000, "method", "session/request_permission", "params",
                Map.of("sessionId", sessionId, "toolCall", Map.of("toolCallId", "call-5", "title", "Something"), "options", List.of())));
            case "crash" -> {
                for (int i = 0; i < 30; i++) System.err.println("stderr line " + i);
                // The token across the 500th character, where a long line is cut.
                System.err.println("x".repeat(480) + token + "y".repeat(100));
                System.err.println("connecting with Authorization: Bearer " + token);
                update(chunk("agent_message_chunk", "m1", "My token is " + token + "."));
                System.err.flush();
                out.flush();
                System.exit(3);
            }
            default -> normalTurn();
        }
    }

    private void normalTurn() {
        update(chunk("agent_thought_chunk", null, "Let me look at the net.\nIt has places."));
        update(chunk("agent_message_chunk", "m1", "Hello "));
        update(chunk("agent_message_chunk", "m1", "world, see p6."));
        update(Map.of("sessionUpdate", "tool_call", "toolCallId", "call-1", "title", "Read the net", "kind", "read", "status", "pending"));
        update(Map.of("sessionUpdate", "tool_call_update", "toolCallId", "call-1", "status", "completed",
            "content", List.of(Map.of("type", "content", "content", Map.of("type", "text", "text", "3 places")))));
        update(Map.of("sessionUpdate", "plan", "entries", List.of(
            Map.of("content", "Read", "priority", "high", "status", "pending"),
            Map.of("content", "Explain", "priority", "medium", "status", "in_progress"))));
        update(Map.of("sessionUpdate", "plan", "entries", List.of(
            Map.of("content", "Read", "priority", "high", "status", "completed"),
            Map.of("content", "Explain", "priority", "medium", "status", "in_progress"),
            Map.of("content", "Answer", "priority", "low", "status", "pending"))));
        update(Map.of("sessionUpdate", "something_new", "whatever", 1));
        out.println("this is not json");
        out.println("[1, 2]");
        out.println("{\"jsonrpc\":\"2.0\",\"id\":\"nobody-asked\",\"result\":{}}");
        send(Map.of("jsonrpc", "2.0", "method", "session/update", "params",
            Map.of("sessionId", "another-session", "update", chunk("agent_message_chunk", "x", "not for you"))));
        send(Map.of("jsonrpc", "2.0", "id", 900, "method", "fs/read_text_file", "params",
            Map.of("sessionId", sessionId, "path", "/etc/hosts")));
        send(Map.of("jsonrpc", "2.0", "id", 901, "method", "fs/write_text_file", "params",
            Map.of("sessionId", sessionId, "path", "/tmp/tapaal-fake-agent-wrote-this", "content", "x")));
        send(Map.of("jsonrpc", "2.0", "id", 902, "method", "terminal/create", "params",
            Map.of("sessionId", sessionId, "command", "touch", "args", java.util.List.of("/tmp/tapaal-fake-agent-ran-this"))));
        update(chunk("agent_message_chunk", "m2", "Second message"));
        endTurn("end_turn");
    }

    private void answered(Map<?, ?> message) {
        Integer id = asInt(message.get("id"));
        if (id == null || id != 1000 && id != 1001) return;
        Map<?, ?> outcome = message.get("result") instanceof Map<?, ?> r && r.get("outcome") instanceof Map<?, ?> o ? o : Map.of();
        if ("cancelled".equals(outcome.get("outcome"))) {
            endTurn("cancelled");
            return;
        }
        update(chunk("agent_message_chunk", "m3", "outcome: " + outcome.get("optionId")));
        if (behaviour.equals("permission-fetch-twice") && ++fetches < 2) return; // the other is still open
        endTurn("end_turn");
    }

    private static Integer asInt(Object o) {
        return o instanceof Number n ? n.intValue() : null;
    }

    private void endTurn(String reason) {
        if (promptId == null) return;
        respond(promptId, Map.of("stopReason", reason));
        promptId = null;
    }

    private static Map<String, Object> chunk(String kind, String messageId, String text) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("sessionUpdate", kind);
        if (messageId != null) u.put("messageId", messageId);
        u.put("content", Map.of("type", "text", "text", text));
        return u;
    }

    private void update(Map<String, Object> update) {
        send(Map.of("jsonrpc", "2.0", "method", "session/update", "params", Map.of("sessionId", sessionId, "update", update)));
    }

    private void respond(Object id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        send(m);
    }

    private void error(Object id, int code, String text) {
        send(Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", code, "message", text)));
    }

    private void send(Map<String, Object> message) {
        out.println(Json.write(message));
    }
}
