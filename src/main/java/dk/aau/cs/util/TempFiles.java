package dk.aau.cs.util;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * The temporary files of engine runs (the exported model and queries, the unfolded net). A caller that wants to remove
 * the files its runs make collects them on the threads that make them ({@link #collecting}) and deletes them
 * afterwards ({@link #delete}); otherwise, as TAPAAL's own runs, the files stay.
 */
public final class TempFiles {
    private static final ThreadLocal<List<File>> COLLECTOR = new ThreadLocal<>();
    /** While collecting: a temporary file that could not be made, reported by {@link #failed} instead of a dialog. */
    private static final ThreadLocal<IOException> FAILURE = new ThreadLocal<>();

    private TempFiles() {}

    /** As {@link File#createTempFile(String, String)}; the file is collected when this thread collects. */
    public static File create(String prefix, String suffix) throws IOException {
        File file = File.createTempFile(prefix, suffix);
        List<File> collector = COLLECTOR.get();
        if (collector != null) {
            synchronized (collector) {
                collector.add(file);
            }
        }
        return file;
    }

    /**
     * Runs {@code task} on this thread with the temporary files it makes added to {@code into}. A temporary file the
     * task could not make ({@link #failed}) ends it with that IOException, where TAPAAL's own runs show a dialog.
     */
    public static <T> T collecting(List<File> into, Callable<T> task) throws Exception {
        List<File> before = COLLECTOR.get();
        IOException failureBefore = FAILURE.get();
        COLLECTOR.set(into);
        FAILURE.remove();
        try {
            T result = task.call();
            IOException failure = FAILURE.get();
            if (failure != null) throw failure;
            return result;
        } finally {
            COLLECTOR.set(before);
            FAILURE.set(failureBefore);
        }
    }

    /**
     * A temporary file could not be made: in TAPAAL's own runs an error dialog (as before), while collecting the
     * error ends {@link #collecting} instead, so that no dialog waits for a click during a run without the user.
     */
    public static void failed(IOException e) {
        if (COLLECTOR.get() != null) {
            if (FAILURE.get() == null) FAILURE.set(e);
        } else {
            new pipe.gui.MessengerImpl().displayErrorMessage(e.getMessage(), "Error");
        }
    }

    /** Deletes the collected files (an engine still ending may hold one; that one goes when Java exits) and forgets them. */
    public static void delete(List<File> files) {
        List<File> taken;
        synchronized (files) {
            taken = new ArrayList<>(files);
            files.clear();
        }
        for (File f : taken) {
            if (!f.delete() && f.exists()) f.deleteOnExit();
        }
    }
}
