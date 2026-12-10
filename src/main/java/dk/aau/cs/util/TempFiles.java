package dk.aau.cs.util;

import java.io.File;
import java.io.IOException;

/** Temp files for the engines: deleted when the engine is done with them, or at the latest when TAPAAL exits. */
public final class TempFiles {

    private TempFiles() {}

    /** A new temp file, also deleted when TAPAAL exits if it is not deleted before. */
    public static File create(String prefix, String suffix) throws IOException {
        File file = File.createTempFile(prefix, suffix);
        file.deleteOnExit();
        return file;
    }

    /** Deletes the files at these paths. A null path is skipped; quotes around a path (as given to an engine on Windows) are ignored. */
    public static void delete(String... paths) {
        for (String path : paths) {
            if (path == null) continue;
            String unquoted = path.length() >= 2 && path.startsWith("\"") && path.endsWith("\"")
                ? path.substring(1, path.length() - 1)
                : path;
            new File(unquoted).delete();
        }
    }

    /** Deletes the files at these paths when closed: for try-with-resources around an engine run. */
    public static Deleting deleting(String... paths) {
        return new Deleting(paths);
    }

    public static final class Deleting implements AutoCloseable {
        private final String[] paths;

        private Deleting(String[] paths) {
            this.paths = paths;
        }

        @Override
        public void close() {
            delete(paths);
        }
    }

    /** Deletes these files; a null file is skipped. */
    public static void delete(File... files) {
        for (File file : files) {
            if (file != null) file.delete();
        }
    }
}
