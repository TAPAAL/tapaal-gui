package net.tapaal.mcp.acp;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import net.tapaal.mcp.json.Json;

/**
 * An Agent Client Protocol agent as a child process, spoken to with JSON-RPC 2.0 over its stdin and stdout: one JSON
 * message per line. Its stderr is kept as the last {@link #STDERR_LINES} lines, for error messages. Requests TAPAAL
 * sends get a future for the answer; the agent's requests and notifications go to the {@link Handler}, on the reader
 * thread. Any thread may send: messages are written in order by a writer thread of their own, so a full pipe never
 * blocks the sender (the EDT). A line from the agent over {@link #MAX_LINE_CHARS} characters is dropped.
 * <p>
 * Secrets given to {@link #addSecret} never appear in {@link #stderrTail()}: the agent might print what it was sent.
 */
public final class AcpConnection {
    /** How many of the agent's last stderr lines are kept. */
    public static final int STDERR_LINES = 20;
    /** The longest line read from the agent; a longer one is dropped (stdout) or cut (stderr) without being kept whole. */
    static final int MAX_LINE_CHARS = 10 * 1024 * 1024;
    /** What a secret is replaced with in text shown to the user. */
    public static final String MASK = "••••••••";

    /** What the agent sends that is not an answer to TAPAAL. Called on the connection's reader thread. */
    public interface Handler {
        /** A notification (a message without an id). */
        void notification(String method, Map<String, Object> params);

        /** A request: answer it with {@link Incoming#respond} or {@link Incoming#error}, now or later, from any thread. */
        void request(Incoming request);

        /** The agent's output ended (it exited or closed stdout); every pending request has failed. */
        void closed(Integer exitCode);
    }

    /** A JSON-RPC error answer to one of TAPAAL's requests. */
    public static final class RpcException extends Exception {
        private final long code;
        private final Object data;

        public RpcException(long code, String message, Object data) {
            super(message);
            this.code = code;
            this.data = data;
        }

        public long code() {
            return code;
        }

        public Object data() {
            return data;
        }
    }

    /** A request from the agent, answered exactly once. */
    public final class Incoming {
        private final Object id;
        private final String method;
        private final Map<String, Object> params;
        private final AtomicBoolean answered = new AtomicBoolean();

        Incoming(Object id, String method, Map<String, Object> params) {
            this.id = id;
            this.method = method;
            this.params = params;
        }

        public String method() {
            return method;
        }

        public Map<String, Object> params() {
            return params;
        }

        /** Answers with {@code result}; false if it was answered already. */
        public boolean respond(Object result) {
            if (!answered.compareAndSet(false, true)) return false;
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("jsonrpc", "2.0");
            message.put("id", id);
            message.put("result", result);
            send(message, () -> {});
            return true;
        }

        /** Answers with a JSON-RPC error; false if it was answered already. */
        public boolean error(long code, String text) {
            if (!answered.compareAndSet(false, true)) return false;
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", code);
            error.put("message", text);
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("jsonrpc", "2.0");
            message.put("id", id);
            message.put("error", error);
            send(message, () -> {});
            return true;
        }

        public boolean isAnswered() {
            return answered.get();
        }
    }

    private final Process process;
    private final OutputStream stdin;
    private final Handler handler;
    private final AtomicLong nextId = new AtomicLong(1);
    private final Map<Long, CompletableFuture<Object>> pending = new ConcurrentHashMap<>();
    private final Deque<String> stderr = new ArrayDeque<>();
    private final List<String> secrets = new ArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread shutdownHook;
    /** Writes the messages to the agent's stdin, one after the other. */
    private final java.util.concurrent.ExecutorService writer = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tapaal-acp-agent-stdin");
        t.setDaemon(true);
        return t;
    });
    private Thread stderrReader;
    private volatile int malformedLines;

    private AcpConnection(Process process, Handler handler) {
        this.process = process;
        this.stdin = process.getOutputStream();
        this.handler = handler;
        // The agent must not outlive TAPAAL.
        this.shutdownHook = new Thread(this::destroy, "tapaal-acp-agent-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    /**
     * Starts {@code command} in {@code folder} and begins reading its output.
     *
     * @throws IOException when the program could not be started
     */
    public static AcpConnection start(List<String> command, File folder, Handler handler) throws IOException {
        return start(command, folder, handler, List.of());
    }

    /** {@link #start}, with the secrets masked from the agent's first line of output on. */
    public static AcpConnection start(List<String> command, File folder, Handler handler, java.util.Collection<String> secrets)
        throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).directory(folder);
        // codex-acp skips a handed-over MCP server whose name the user's Codex config already has ("tapaal", from the
        // Connect dialog's setup), leaving that entry, which lacks this conversation's path; this makes it use ours.
        builder.environment().put("DISABLE_MCP_CONFIG_FILTERING", "true");
        AcpConnection connection = new AcpConnection(builder.start(), handler);
        for (String secret : secrets) connection.addSecret(secret);
        connection.startReaders();
        return connection;
    }

    private void startReaders() {
        // stderr first: the stdout reader waits for it when the agent ends.
        stderrReader = new Thread(this::readStderr, "tapaal-acp-agent-stderr");
        stderrReader.setDaemon(true);
        stderrReader.start();
        Thread out = new Thread(this::readStdout, "tapaal-acp-agent-stdout");
        out.setDaemon(true);
        out.start();
    }

    /** A string that must never be shown: it is masked in {@link #stderrTail()}. */
    public void addSecret(String secret) {
        if (secret == null || secret.isEmpty()) return;
        synchronized (secrets) {
            secrets.add(secret);
        }
    }

    /** {@code text} with every secret replaced by {@link #MASK}. */
    public String redact(String text) {
        if (text == null) return null;
        synchronized (secrets) {
            for (String s : secrets) text = text.replace(s, MASK);
        }
        return text;
    }

    /** Sends a request; the future completes with its result, or with an {@link RpcException} or IOException. */
    public CompletableFuture<Object> request(String method, Map<String, Object> params) {
        long id = nextId.getAndIncrement();
        CompletableFuture<Object> answer = new CompletableFuture<>();
        pending.put(id, answer);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("id", id);
        message.put("method", method);
        message.put("params", params);
        Runnable notWritten = () -> {
            pending.remove(id);
            answer.completeExceptionally(new IOException("The agent is not running."));
        };
        if (!send(message, notWritten)) notWritten.run();
        return answer;
    }

    /** Sends a notification; false when it could not be written (the agent ended). */
    public boolean notify(String method, Map<String, Object> params) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        message.put("params", params);
        return send(message, () -> {});
    }

    /**
     * Queues {@code message} for the writer thread; false when the connection is closed. {@code notWritten} runs (on the
     * writer thread) when writing it fails because the agent ended.
     */
    private boolean send(Map<String, Object> message, Runnable notWritten) {
        // Json.write escapes line breaks inside strings, so a message is one line.
        byte[] line = (Json.write(message) + "\n").getBytes(StandardCharsets.UTF_8);
        if (closed.get()) return false;
        try {
            writer.execute(() -> {
                try {
                    stdin.write(line);
                    stdin.flush();
                } catch (IOException ended) {
                    notWritten.run();
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException ended) {
            return false;
        }
    }

    private void readStdout() {
        try (Lines reader = new Lines(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.next()) != null) {
                if (reader.cut()) {
                    malformedLines++;
                    // It may have been the answer to a request: fail those, rather than leave them waiting for ever.
                    failPending(new IOException("The agent sent a message over " + MAX_LINE_CHARS / (1024 * 1024)
                        + " MB, which TAPAAL does not read."));
                    continue;
                }
                if (line.isBlank()) continue;
                try {
                    dispatch(line);
                } catch (RuntimeException e) {
                    // A message the handler could not take must not end the conversation.
                    malformedLines++;
                }
            }
        } catch (IOException ended) {
            // the agent closed its output
        }
        Integer exit = null;
        try {
            if (process.waitFor(2, TimeUnit.SECONDS)) exit = process.exitValue();
            // The agent's last words, for the error message.
            stderrReader.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // Closed first, so that no request is sent after the pending ones were failed (it would never be answered): a
        // request is pending before it checks closed.
        closed.set(true);
        writer.shutdown();
        failPending(new IOException("The agent ended" + (exit == null ? "." : " (exit code " + exit + ").")));
        if (!process.isAlive()) removeShutdownHook();
        handler.closed(exit);
    }

    @SuppressWarnings("unchecked")
    private void dispatch(String line) {
        Object parsed;
        try {
            parsed = Json.parse(line);
        } catch (Json.ParseException notJson) {
            // e.g. a login shell's greeting printed to stdout
            malformedLines++;
            return;
        }
        if (!(parsed instanceof Map)) {
            malformedLines++;
            return;
        }
        Map<String, Object> message = (Map<String, Object>) parsed;
        Object method = message.get("method");
        Object id = message.get("id");
        Map<String, Object> params = message.get("params") instanceof Map ? (Map<String, Object>) message.get("params") : Map.of();
        if (method instanceof String m) {
            if (id == null) {
                handler.notification(m, params);
            } else {
                handler.request(new Incoming(id, m, params));
            }
            return;
        }
        if (!(id instanceof Number n)) {
            malformedLines++;
            return;
        }
        CompletableFuture<Object> answer = pending.remove(n.longValue());
        if (answer == null) return;
        if (message.get("error") instanceof Map<?, ?> error) {
            long code = error.get("code") instanceof Number c ? c.longValue() : 0;
            String text = error.get("message") instanceof String s ? s : "error";
            answer.completeExceptionally(new RpcException(code, text, error.get("data")));
        } else {
            answer.complete(message.get("result"));
        }
    }

    private void readStderr() {
        try (Lines reader = new Lines(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.next()) != null) {
                synchronized (stderr) {
                    // Masked before it is shortened, so a secret across the cut cannot leave a part behind.
                    String masked = redact(line);
                    stderr.addLast(masked.length() > 500 ? masked.substring(0, 500) + "…" : masked);
                    while (stderr.size() > STDERR_LINES) stderr.removeFirst();
                }
            }
        } catch (IOException ended) {
            // the agent closed its error output
        }
    }

    private void failPending(Exception why) {
        for (Long id : new ArrayList<>(pending.keySet())) {
            CompletableFuture<Object> answer = pending.remove(id);
            if (answer != null) answer.completeExceptionally(why);
        }
    }

    /** The agent's last {@link #STDERR_LINES} stderr lines, secrets masked. */
    public String stderrTail() {
        synchronized (stderr) {
            return redact(String.join("\n", stderr));
        }
    }

    /** Lines on stdout that were not JSON-RPC messages, ignored. */
    public int malformedLines() {
        return malformedLines;
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    /**
     * Ends the agent: closes its stdin (the protocol's way to end it), waits up to {@code graceMillis}, then terminates
     * it and the processes it started (a login shell may run the agent as its child).
     */
    public void close(long graceMillis) {
        // Taken while the agent runs: a process the login shell started is no longer the shell's descendant once
        // the shell ended, so it would be missed by a later look.
        List<ProcessHandle> before = descendants();
        closed.set(true);
        long end = System.currentTimeMillis() + graceMillis;
        try {
            // the messages already queued are written first, then stdin is closed
            writer.execute(() -> {
                try {
                    stdin.close();
                } catch (IOException ignored) {
                    // already closed
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ended) {
            // the agent ended: its stdin is of no use any more
        }
        writer.shutdown();
        try {
            writer.awaitTermination(graceMillis, TimeUnit.MILLISECONDS);
            process.waitFor(Math.max(0, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // a write blocked on a full pipe ends when the process does
        destroy(before);
        writer.shutdownNow();
        removeShutdownHook();
    }

    /**
     * The lines of a stream, read without ever keeping more than {@link #MAX_LINE_CHARS} characters of one: the rest of
     * a longer line is skipped, and {@link #cut()} says so for the part returned.
     */
    static final class Lines implements AutoCloseable {
        private final java.io.Reader in;
        private final int max;
        private final char[] buffer = new char[8192];
        private int position;
        private int length;
        private boolean cut;

        Lines(java.io.Reader in) {
            this(in, MAX_LINE_CHARS);
        }

        Lines(java.io.Reader in, int max) {
            this.in = in;
            this.max = max;
        }

        /** The next line without its line break (\n, \r\n or \r), at most {@code max} characters of it; null at the end. */
        String next() throws IOException {
            StringBuilder line = new StringBuilder();
            cut = false;
            boolean any = false;
            while (true) {
                if (position == length) {
                    length = in.read(buffer);
                    position = 0;
                    if (length <= 0) {
                        length = 0;
                        return any ? line.toString() : null;
                    }
                }
                any = true;
                char c = buffer[position++];
                if (c == '\n') return line.toString();
                if (c == '\r') {
                    if (position == length) {
                        length = in.read(buffer);
                        position = 0;
                        if (length <= 0) length = 0;
                    }
                    if (position < length && buffer[position] == '\n') position++;
                    return line.toString();
                }
                if (line.length() < max) line.append(c);
                else cut = true;
            }
        }

        /** Whether the last line was longer than the limit (only its start was returned). */
        boolean cut() {
            return cut;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    /** The agent's descendants now (only processes it started, directly or not). */
    private List<ProcessHandle> descendants() {
        try {
            return process.descendants().toList();
        } catch (UnsupportedOperationException | SecurityException unknown) {
            return List.of();
        }
    }

    private void removeShutdownHook() {
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException exiting) {
            // the JVM is shutting down; the hook runs anyway
        }
    }

    /** Terminates the agent and its child processes at once. */
    private void destroy() {
        destroy(List.of());
    }

    /** Terminates the agent, its child processes now, and {@code before} (its descendants seen earlier). */
    private void destroy(List<ProcessHandle> before) {
        closed.set(true);
        // Taken before the agent ends: its children are no longer its descendants then.
        List<ProcessHandle> children = new ArrayList<>(before);
        for (ProcessHandle h : descendants()) {
            if (!children.contains(h)) children.add(h);
        }
        children.forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            process.waitFor(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        children.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        if (process.isAlive()) process.destroyForcibly();
    }
}
