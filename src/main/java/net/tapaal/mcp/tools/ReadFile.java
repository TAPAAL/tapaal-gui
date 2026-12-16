package net.tapaal.mcp.tools;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Reads a file the agent names, for the tools that import text (importQueries, importTrace), and for openNet and readPdf,
 * which set larger limits. Only reads: the tools never write, create or overwrite a file. Refuses a relative path, a missing or unreadable file, anything but a regular file,
 * and a file over the size limit.
 */
public final class ReadFile {
    /** The largest file the importing tools read. */
    public static final long MAX_BYTES = 5L * 1024 * 1024;

    private ReadFile() {}

    /** @param what what the file should hold, for the refusals, e.g. "XML queries file" */
    public static byte[] read(String path, String what) throws ToolException {
        return read(path, what, MAX_BYTES);
    }

    /** As {@link #read(String, String)}, with a size limit of {@code maxBytes}. */
    public static byte[] read(String path, String what, long maxBytes) throws ToolException {
        Path file;
        try {
            file = Path.of(path.strip());
        } catch (InvalidPathException e) {
            throw new ToolException("`" + path + "` is not a valid path.");
        }
        if (!file.isAbsolute()) throw new ToolException("The path " + path + " is not absolute; give the full path of the " + what + ".");
        if (!Files.exists(file)) throw new ToolException("There is no file " + file + ".");
        if (!Files.isRegularFile(file)) throw new ToolException(file + " is not a regular file; give the path of the " + what + ".");
        if (!Files.isReadable(file)) throw new ToolException("TAPAAL cannot read " + file + " (no permission).");
        try (InputStream in = Files.newInputStream(file)) {
            // at most one byte over the limit, even when the file grows while it is read
            byte[] bytes = in.readNBytes((int) maxBytes + 1);
            if (bytes.length > maxBytes) {
                throw new ToolException(file + " is more than the " + maxBytes + " bytes this tool reads.");
            }
            return bytes;
        } catch (IOException e) {
            throw new ToolException("TAPAAL could not read " + file + " (" + e.getMessage() + ").");
        }
    }
}
