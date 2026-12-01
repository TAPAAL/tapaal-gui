package net.tapaal.mcp.tools;

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs a part of a tool on the EDT and waits for it, for tools that do slow work (reading a file) off the EDT first.
 * Such a tool does not get the server's modal-dialog check of EDT tools, so {@link #call} makes it.
 */
public final class OnEdt {
    @FunctionalInterface
    public interface Call<T> {
        T call() throws ToolException;
    }

    private OnEdt() {}

    /** Runs {@code call} on the EDT; refused, as an EDT tool, while TAPAAL shows a modal dialog. */
    public static <T> T call(Call<T> call) throws ToolException {
        return run(() -> {
            String dialog = net.tapaal.mcp.server.McpServer.visibleModalDialogTitle();
            if (dialog != null) throw new ToolException("TAPAAL is showing a dialog (\"" + dialog + "\"). Close it and try again.");
            return call.call();
        });
    }

    private static <T> T run(Call<T> call) throws ToolException {
        if (SwingUtilities.isEventDispatchThread()) return call.call();
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<ToolException> failure = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    result.set(call.call());
                } catch (ToolException e) {
                    failure.set(e);
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("The call was interrupted.");
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException r) throw r;
            if (cause instanceof Error err) throw err;
            throw new IllegalStateException(cause);
        }
        if (failure.get() != null) throw failure.get();
        return result.get();
    }
}
