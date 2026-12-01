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

    /** Runs {@code task} on this thread with the temporary files it makes added to {@code into}. */
    public static <T> T collecting(List<File> into, Callable<T> task) throws Exception {
        List<File> before = COLLECTOR.get();
        COLLECTOR.set(into);
        try {
            return task.call();
        } finally {
            COLLECTOR.set(before);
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
