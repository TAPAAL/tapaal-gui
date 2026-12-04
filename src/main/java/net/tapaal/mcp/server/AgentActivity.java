package net.tapaal.mcp.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import net.tapaal.mcp.verify.VerificationRunner;

/**
 * What the agent did recently, for the status bar indicator and the activity log: the last {@link #CAPACITY} tool calls,
 * the call running now, when the agent last talked to TAPAAL, and the user's stop flag. Thread-safe; listeners are
 * called on the thread that made the change (the UI moves to the EDT itself).
 */
public final class AgentActivity {
    public static final int CAPACITY = 100;
    /** How long after its last request an agent still counts as connected. */
    public static final long CONNECTED_MILLIS = 5 * 60 * 1000;
    public static final int ARGUMENTS_CHARS = 120;
    public static final int RESULT_CHARS = 160;

    /**
     * One finished tool call.
     *
     * @param startedAt  wall-clock start, in milliseconds
     * @param net        the net the answer names ("Net: ..."), or "" when it names none
     * @param arguments  the arguments as short JSON, truncated
     * @param result     the first line of the answer after the net's name, truncated
     */
    public record Call(long startedAt, String tool, String net, String arguments, long durationMillis, String result, boolean error) {
    }

    private final ArrayDeque<Call> calls = new ArrayDeque<>();
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    /** The calls running now, oldest first (a call that is turned away busy never counts as running). */
    private final List<String> running = new ArrayList<>();
    private volatile long lastContact;
    private volatile String clientName;

    /** Called after every change (a call starting or ending, contact, stop, clear), on the changing thread. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /** Tells the listeners that something changed, e.g. that the endpoint was turned on or off. */
    public void changed() {
        for (Runnable l : listeners) {
            try {
                l.run();
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }
    }

    // ---- recording (the server) ----

    /** The agent sent a request; {@code client} is its name from initialize, or null. */
    void contact(String client) {
        lastContact = System.currentTimeMillis();
        if (client != null) clientName = client;
        changed();
    }

    /** A call got to run (it holds the server's call lock). */
    void begin(String tool) {
        synchronized (running) {
            running.add(tool);
        }
        lastContact = System.currentTimeMillis();
        changed();
    }

    /**
     * A call ended. {@code began} says whether it got to run ({@link #begin}); a call turned away before (busy,
     * stopped, an unknown tool) is only logged.
     */
    void end(Call call, boolean began) {
        synchronized (calls) {
            calls.addFirst(call);
            while (calls.size() > CAPACITY) calls.removeLast();
        }
        if (began) {
            synchronized (running) {
                running.remove(running.lastIndexOf(call.tool()));
            }
        }
        changed();
    }

    // ---- reading (the UI) ----

    /** The recorded calls, newest first. */
    public List<Call> recent() {
        synchronized (calls) {
            return new ArrayList<>(calls);
        }
    }

    public void clear() {
        synchronized (calls) {
            calls.clear();
        }
        changed();
    }

    /** What the running call waits for ("waiting for TAPAAL's dialog to close"), or null. */
    private volatile String waiting;

    /** The call of {@code tool} waits for {@code what} (shown in the indicator), or no longer when null. */
    void waiting(String tool, String what) {
        waiting = what == null ? null : tool + ": " + what;
        changed();
    }

    /** What the running call waits for, like "editNet: waiting for TAPAAL's dialog to close", or null. */
    public String waitingFor() {
        return waiting;
    }

    /** The tool running now (the oldest, if calls are nested), or null. */
    public String running() {
        synchronized (running) {
            return running.isEmpty() ? null : running.get(0);
        }
    }

    /** The client name the agent gave at initialize, or null. */
    public String clientName() {
        return clientName;
    }

    /** Whether the agent sent a request within {@link #CONNECTED_MILLIS} before {@code nowMillis}. */
    public boolean connected(long nowMillis) {
        return lastContact != 0 && nowMillis - lastContact <= CONNECTED_MILLIS;
    }

    /** The indicator's text: "Agent: stopped by you", "Agent: working — editNet", "Agent: connected" or "Agent: idle". */
    public String status(long nowMillis) {
        if (stopped.get()) return "Agent: stopped by you";
        String tool = running();
        String wait = waiting;
        if (wait != null) return "Agent: " + wait;
        if (tool != null) return "Agent: working — " + tool;
        return connected(nowMillis) ? "Agent: connected" : "Agent: idle";
    }

    // ---- stopping ----

    /** The flag itself; while set, every tool call answers {@link McpServer#STOPPED_MESSAGE}. */
    AtomicBoolean stoppedFlag() {
        return stopped;
    }

    public boolean isStopped() {
        return stopped.get();
    }

    public void setStopped(boolean value) {
        stopped.set(value);
        changed();
    }

    /**
     * The user's Stop agent: every later tool call answers {@link McpServer#STOPPED_MESSAGE} (not as an error, so the
     * agent stops in one turn instead of retrying), a randomSteps run ends before its next step, and the agent's
     * verification run is stopped with its engine. A call already running on the EDT (e.g. an editNet) is not interrupted:
     * it finishes, so an edit stays all or none. Call on the EDT.
     */
    public void stopAgent() {
        setStopped(true);
        VerificationRunner.active().ifPresent(VerificationRunner::stop);
    }

    /** Lets the agent call tools again. */
    public void letContinue() {
        setStopped(false);
    }
}
