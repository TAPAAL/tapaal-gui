package net.tapaal.mcp.tools;

import javax.swing.SwingUtilities;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs a part of a tool on the EDT and waits for it, for tools that do slow work (reading a file) off the EDT first.
 * Such a tool does not get the server's modal-dialog check of EDT tools, so {@link #call} makes it. The server's
 * change-tracking hooks ({@link #withHooks}) run in the same EDT task as the tool's part, so no user edit can come
 * between them and the tool's change. The chat conversation the call is of ({@link #inConversation}) goes along to the
 * EDT part in the same way.
 */
public final class OnEdt {
    @FunctionalInterface
    public interface Call<T> {
        T call() throws ToolException;
    }

    /** The server's hooks around a tool's EDT part: before it (keeping the user's changes) and after it (the snapshot). */
    public static final class Hooks {
        final Runnable before;
        final Runnable after;
        private volatile boolean used;

        public Hooks(Runnable before, Runnable after) {
            this.before = before;
            this.after = after;
        }

        /**
         * Whether an EDT part ran them and no hook-free part ({@link #callStep}) came after it; otherwise the server
         * runs {@code after} itself when the tool has returned.
         */
        public boolean used() {
            return used;
        }
    }

    private static final ThreadLocal<Hooks> HOOKS = new ThreadLocal<>();
    private static final ThreadLocal<DialogGate> GATE = new ThreadLocal<>();

    /**
     * How a tool call's EDT parts treat TAPAAL's modal dialogs (see the server): a reading call runs at once
     * ({@link #NONE}); another waits, off the EDT, until no dialog shows ({@link #awaitNoDialog}, which refuses when it
     * stays open), and its part runs only if none shows on the EDT ({@link #dialogNow}), else it waits again.
     */
    public interface DialogGate {
        /** Never waits: for calls that only read. */
        DialogGate NONE = new DialogGate() {
            @Override
            public void awaitNoDialog() {
            }

            @Override
            public String dialogNow() {
                return null;
            }
        };

        /** Waits, off the EDT, while a modal dialog shows; refuses when it stays open too long. */
        void awaitNoDialog() throws ToolException;

        /** The modal dialog showing now, or null; called on the EDT. */
        String dialogNow();
    }
    /** The key of the chat conversation whose tool call runs on this thread (from its endpoint address), or null. */
    private static final ThreadLocal<String> CONVERSATION = new ThreadLocal<>();

    private static final int PENDING = 0;
    private static final int RUNNING = 1;
    private static final int ABANDONED = 2;

    private OnEdt() {}

    /**
     * Runs {@code task} on this thread with {@code hooks} around every {@link #call} it makes: each EDT part runs between
     * {@code before} (the user's changes so far are kept as theirs) and {@code after} (the snapshot that makes the tool's
     * change not the user's), all in one EDT task. A tool may so make several calls; a user edit between two of them is
     * still the user's.
     */
    public static <T, E extends Exception> T withHooks(Hooks hooks, ThrowingSupplier<T, E> task) throws E {
        return withHooks(hooks, null, task);
    }

    /**
     * {@link #withHooks(Hooks, ThrowingSupplier)}, the EDT parts of {@link #call} treating modal dialogs as {@code gate}
     * says (null: refused at once while one shows).
     */
    public static <T, E extends Exception> T withHooks(Hooks hooks, DialogGate gate, ThrowingSupplier<T, E> task) throws E {
        Hooks before = HOOKS.get();
        DialogGate gateBefore = GATE.get();
        HOOKS.set(hooks);
        GATE.set(gate);
        try {
            return task.get();
        } finally {
            HOOKS.set(before);
            GATE.set(gateBefore);
        }
    }

    @FunctionalInterface
    public interface ThrowingSupplier<T, E extends Exception> {
        T get() throws E;
    }

    /**
     * Runs {@code task} on this thread as part of the tool call of the chat conversation {@code key} (null: of no
     * conversation, as for the terminal agent and external clients). Every EDT part it runs through this class gets the
     * same key, so the tools act on that conversation's net ({@link #conversation}).
     */
    public static <T, E extends Exception> T inConversation(String key, ThrowingSupplier<T, E> task) throws E {
        String before = CONVERSATION.get();
        CONVERSATION.set(key);
        try {
            return task.get();
        } finally {
            if (before == null) CONVERSATION.remove(); else CONVERSATION.set(before);
        }
    }

    /** The key of the chat conversation whose tool call runs on this thread, or null for none. */
    public static String conversation() {
        return CONVERSATION.get();
    }

    /**
     * Runs {@code call} on the EDT; refused, as an EDT tool, while TAPAAL shows a modal dialog. Within
     * {@link #withHooks}, the server's change-tracking hooks run before and after it in the same EDT task.
     */
    public static <T> T call(Call<T> call) throws ToolException {
        return call(call, true);
    }

    /**
     * As {@link #call}, also while TAPAAL shows a modal dialog: for the steps of a run that has begun already
     * (randomSteps), which TAPAAL's own controls also take while a dialog is open.
     */
    public static <T> T callEvenWithDialog(Call<T> call) throws ToolException {
        return call(call, false);
    }

    /**
     * As {@link #callEvenWithDialog}, but without the change-tracking hooks: for the many small parts of a long run
     * (randomSteps' steps), where a snapshot per part would cost too much. A call cancelled while queued still never
     * runs. The server then takes its snapshot (its {@code after}) once the tool has returned, so the parts' changes are
     * the agent's.
     */
    public static <T> T callStep(Call<T> call) throws ToolException {
        Hooks hooks = HOOKS.get();
        if (hooks != null) hooks.used = false; // the server's after runs at the end
        return run(call);
    }

    private static <T> T call(Call<T> call, boolean refuseWithDialog) throws ToolException {
        DialogGate gate = refuseWithDialog && !SwingUtilities.isEventDispatchThread() ? GATE.get() : null;
        if (gate == null) return once(refuseWithDialog ? () -> checked(call) : call);
        while (true) {
            gate.awaitNoDialog();
            boolean[] shown = {false};
            T result = once(() -> {
                if (gate.dialogNow() != null) { // it showed meanwhile: nothing runs, the call waits again
                    shown[0] = true;
                    return null;
                }
                return call.call();
            });
            if (!shown[0]) return result;
        }
    }

    /** {@code part} on the EDT, with the server's hooks around it when set. */
    private static <T> T once(Call<T> part) throws ToolException {
        Hooks hooks = HOOKS.get();
        if (hooks != null) {
            return run(() -> {
                hooks.used = true;
                hooks.before.run();
                try {
                    return part.call();
                } finally {
                    hooks.after.run();
                }
            });
        }
        return run(part);
    }

    private static <T> T checked(Call<T> call) throws ToolException {
        String dialog = net.tapaal.mcp.server.McpServer.visibleModalDialog();
        if (dialog != null) throw new ToolException("TAPAAL is showing a " + dialog + ". Close it and try again.");
        return call.call();
    }

    /**
     * Runs {@code call} on the EDT and waits. A caller interrupted while the task is still queued abandons it (it then
     * never runs) and answers "interrupted"; once the EDT has claimed the task, the caller waits for its result, so a
     * change that was made is never reported as interrupted.
     */
    private static <T> T run(Call<T> call) throws ToolException {
        if (SwingUtilities.isEventDispatchThread()) return call.call();
        String key = CONVERSATION.get();
        AtomicInteger state = new AtomicInteger(PENDING);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<ToolException> failure = new AtomicReference<>();
        AtomicReference<Throwable> unexpected = new AtomicReference<>();
        SwingUtilities.invokeLater(() -> {
            if (!state.compareAndSet(PENDING, RUNNING)) return;
            try {
                result.set(inConversation(key, call::call));
            } catch (ToolException e) {
                failure.set(e);
            } catch (Throwable t) {
                unexpected.set(t);
            } finally {
                done.countDown();
            }
        });
        try {
            done.await();
        } catch (InterruptedException e) {
            if (state.compareAndSet(PENDING, ABANDONED)) {
                Thread.currentThread().interrupt();
                throw new ToolException("The call was interrupted.");
            }
            awaitUninterruptibly(done); // it runs already: its result is the answer
            Thread.currentThread().interrupt();
        }
        Throwable t = unexpected.get();
        if (t instanceof RuntimeException r) throw r;
        if (t instanceof Error err) throw err;
        if (t != null) throw new IllegalStateException(t);
        if (failure.get() != null) throw failure.get();
        return result.get();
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
}
