package net.tapaal.mcp.verify;

import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.batchProcessing.BatchProcessingVerificationResult;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * batchVerify: TAPAAL's Tools > Batch processing as an agent run (see {@link AgentBatch}). Its inputs are those of the
 * batch dialog: the model files (.tapn or .xml, which it only reads), the rows of "Override Verification Options for
 * the Batch" (verification options, keep k-bound, engine), the timeout and the memory limit, with the dialog's
 * defaults. Its answer is the dialog's results table as text; nothing is exported or saved.
 */
public final class BatchVerifying {
    /** The most model files one batch reads. */
    static final int MAX_FILES = 50;
    /** The largest model file a batch reads. */
    static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    /** The most option rows of one batch. */
    static final int MAX_OPTIONS = 20;
    /** The results listed in one answer. */
    static final int MAX_ROWS = 500;
    /** The dialog's timeout spinner: at least 5 seconds. */
    static final int MIN_TIMEOUT_SECONDS = 5;

    private static final String DESCRIPTION = "Verifies all queries of model files with TAPAAL's engines, as TAPAAL's Tools > "
        + "Batch processing does: paths are absolute paths of .tapn (or .xml) files, which are only read; no result is saved, "
        + "no net open in TAPAAL changes, and the engines' input files in the temporary folder are removed after each verification. Each query of each model (and each combination of a constant's values, as in "
        + "TAPAAL) is verified once per option row; without options, one row Default: each query's own engine and options. "
        + "A row as in the dialog's \"Override Verification Options for the Batch\" table: options (\"Default\", or the "
        + "engine's command-line options, like \"-s DFS -r 1\"; options that make the engine write files are refused, and a "
        + "query whose own raw options do is skipped), "
        + "keepKBound (default true: the query's extra tokens are kept as -k), engine (Default: the query's engine, or "
        + "VerifyPN, VerifyDTAPN, VerifyTAPN). timeoutSeconds (at least " + MIN_TIMEOUT_SECONDS + ") and memoryLimitMb skip "
        + "a verification that takes longer or more memory; default none, as in the dialog. It runs like verifyQueries: "
        + "quick batches answer in the same call, a longer one goes on in TAPAAL after waitSeconds (the user sees it with a "
        + "Stop button), and you fetch its results with getVerificationResults and stop it with stopVerification; only one "
        + "run goes at a time. The answer is the dialog's results table: option, model, query, result (with the reason of an "
        + "error or a skip), verification time and memory. At most " + MAX_FILES + " files of at most " + MAX_FILE_BYTES
        + " bytes each.";

    private static final String SCHEMA = "{\"type\": \"object\", \"properties\": {"
        + "\"paths\": {\"type\": \"array\", \"minItems\": 1, \"maxItems\": " + MAX_FILES + ", \"items\": {\"type\": \"string\"}, "
        + "\"description\": \"Absolute paths of the model files (.tapn or .xml).\"}, "
        + "\"options\": {\"type\": \"array\", \"minItems\": 1, \"maxItems\": " + MAX_OPTIONS + ", \"description\": \"The option "
        + "rows, numbered 0, 1, ... in this order; default one row with options Default and engine Default.\", \"items\": "
        + "{\"type\": \"object\", \"properties\": {"
        + "\"options\": {\"type\": \"string\", \"default\": \"Default\", \"description\": \"Default, or the engine's command-line options.\"}, "
        + "\"keepKBound\": {\"type\": \"boolean\", \"default\": true, \"description\": \"With command-line options: pass the "
        + "query's extra tokens (plus the net's tokens) as the k-bound.\"}, "
        + "\"engine\": {\"type\": \"string\", \"enum\": [\"Default\", \"VerifyPN\", \"VerifyDTAPN\", \"VerifyTAPN\"], "
        + "\"default\": \"Default\", \"description\": \"Default: each query's own engine.\"}}, \"additionalProperties\": false}}, "
        + "\"timeoutSeconds\": {\"type\": \"integer\", \"minimum\": " + MIN_TIMEOUT_SECONDS + ", \"description\": \"Skip a "
        + "verification after this many seconds; default no timeout.\"}, "
        + "\"memoryLimitMb\": {\"type\": \"integer\", \"minimum\": 1, \"description\": \"Skip a verification that uses more "
        + "memory (MB); default no limit.\"}, "
        + "\"waitSeconds\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + VerifyingTools.MAX_WAIT_SECONDS
        + ", \"default\": " + VerifyingTools.DEFAULT_WAIT_SECONDS + ", \"description\": \"How long to wait for results before "
        + "answering with what is done so far (0 answers at once). The run goes on either way.\"}}, "
        + "\"required\": [\"paths\"], \"additionalProperties\": false}";

    private BatchVerifying() {}

    public static Tool tool(VerificationRunner runner) {
        return new Tool("batchVerify", VerifyingTools.GROUP, DESCRIPTION, SCHEMA, ThreadMark.ENGINE, args -> {
            AgentBatch batch = batch(args);
            VerificationRunner.Run run = VerifyingTools.onEdt(() -> runner.startBatch(batch));
            long wait = args.get("waitSeconds") instanceof Number n ? n.longValue() : VerifyingTools.DEFAULT_WAIT_SECONDS;
            try {
                run.await(Math.max(0, Math.min(VerifyingTools.MAX_WAIT_SECONDS, wait)) * 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ToolResult.ok(VerifyingTools.onEdt(() -> render(run, null)));
        });
    }

    /** The batch the arguments ask for, checked as the dialog checks its inputs, and the files as described. */
    static AgentBatch batch(Map<String, Object> args) throws ToolException {
        List<File> files = files(args.get("paths"));
        List<AgentBatch.Option> options = options(args.get("options"));
        Integer timeout = integer(args, "timeoutSeconds", MIN_TIMEOUT_SECONDS);
        Integer memory = integer(args, "memoryLimitMb", 1);
        return new AgentBatch(files, options, timeout, memory);
    }

    static List<File> files(Object value) throws ToolException {
        if (!(value instanceof List<?> paths) || paths.isEmpty()) {
            throw new ToolException("paths is missing: give the absolute paths of the model files (.tapn) to verify.");
        }
        if (paths.size() > MAX_FILES) throw new ToolException("paths has " + paths.size() + " files; a batch takes at most " + MAX_FILES + ".");
        List<File> files = new ArrayList<>();
        for (Object p : paths) {
            if (!(p instanceof String s) || s.isBlank()) throw new ToolException("paths must be file paths (strings).");
            Path path;
            try {
                path = Path.of(s.strip());
            } catch (InvalidPathException e) {
                throw new ToolException("`" + s + "` is not a valid path.");
            }
            if (!path.isAbsolute()) throw new ToolException("The path " + s + " is not absolute; give the full path of the model file.");
            if (!Files.exists(path)) throw new ToolException("There is no file " + path + ".");
            if (Files.isDirectory(path)) {
                throw new ToolException(path + " is a folder; TAPAAL's batch processing takes model files, so give the paths of the "
                    + ".tapn files in it.");
            }
            if (!Files.isRegularFile(path)) throw new ToolException(path + " is not a regular file.");
            if (!Files.isReadable(path)) throw new ToolException("TAPAAL cannot read " + path + " (no permission).");
            String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!name.endsWith(".tapn") && !name.endsWith(".xml")) {
                throw new ToolException(path.getFileName() + " is not a .tapn or .xml file; TAPAAL's batch processing takes timed-arc "
                    + "Petri net files (.tapn, or .xml of older TAPAAL versions).");
            }
            long size;
            try {
                size = Files.size(path);
            } catch (java.io.IOException e) {
                throw new ToolException("TAPAAL could not read " + path + " (" + e.getMessage() + ").");
            }
            if (size > MAX_FILE_BYTES) throw new ToolException(path + " is " + size + " bytes, more than the " + MAX_FILE_BYTES + " a batch reads.");
            File file;
            try {
                file = path.toRealPath().toFile(); // the same file under two paths is listed once, as in the dialog
            } catch (java.io.IOException e) {
                throw new ToolException("TAPAAL could not read " + path + " (" + e.getMessage() + ").");
            }
            if (!files.contains(file)) files.add(file);
        }
        return files;
    }

    static List<AgentBatch.Option> options(Object value) throws ToolException {
        if (value == null) return List.of(new AgentBatch.Option(0, "Default", true, null)); // the dialog's one row
        if (!(value instanceof List<?> rows) || rows.isEmpty()) throw new ToolException("options must be a list of option rows, or left out.");
        if (rows.size() > MAX_OPTIONS) throw new ToolException("options has " + rows.size() + " rows; a batch takes at most " + MAX_OPTIONS + ".");
        List<AgentBatch.Option> options = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            if (!(rows.get(i) instanceof Map<?, ?> row)) throw new ToolException("options[" + i + "] must be an object.");
            for (Object key : row.keySet()) {
                if (!List.of("options", "keepKBound", "engine").contains(key)) {
                    throw new ToolException("options[" + i + "]: `" + key + "` is not a field; the fields are options, keepKBound and engine.");
                }
            }
            Object o = row.get("options");
            String text = o == null ? "Default" : o.toString().strip();
            if (text.isEmpty()) throw new ToolException("options[" + i + "]: options is empty; give Default or the engine's options.");
            if (!text.equalsIgnoreCase("default")) {
                String token = RawOptions.fileWritingOption(text);
                if (token != null) {
                    throw new ToolException("options[" + i + "]: " + token + " makes the engine write a file, which the agent's batch "
                        + "processing never does; leave it out.");
                }
            }
            Object k = row.get("keepKBound");
            if (k != null && !(k instanceof Boolean)) throw new ToolException("options[" + i + "]: keepKBound must be true or false.");
            Object e = row.get("engine");
            String engineName = e == null ? "Default" : e.toString();
            ReductionOption engine = switch (engineName) {
                case "Default" -> null;
                case "VerifyPN" -> ReductionOption.VerifyPN;
                case "VerifyDTAPN" -> ReductionOption.VerifyDTAPN;
                case "VerifyTAPN" -> ReductionOption.VerifyTAPN;
                default -> throw new ToolException("options[" + i + "]: engine must be Default, VerifyPN, VerifyDTAPN or VerifyTAPN.");
            };
            options.add(new AgentBatch.Option(i, text, k == null || (Boolean) k, engine));
        }
        return options;
    }

    private static Integer integer(Map<String, Object> args, String key, int min) throws ToolException {
        Object v = args.get(key);
        if (v == null) return null;
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) throw new ToolException(key + " must be a whole number.");
        if (n.longValue() < min || n.longValue() > Integer.MAX_VALUE / 1000) {
            throw new ToolException(key + " must be from " + min + " to " + Integer.MAX_VALUE / 1000 + ".");
        }
        return n.intValue();
    }

    // ---- the answer ----

    /** The file's name, or when other files of the batch have the same name, the shortest end of its path that differs. */
    static String label(AgentBatch b, File f) {
        if (f == null) return "";
        List<Path> same = b.files.stream().filter(o -> o.getName().equals(f.getName()) && !o.equals(f)).map(File::toPath).toList();
        Path path = f.toPath();
        for (int k = 1; k <= path.getNameCount(); k++) {
            Path end = path.subpath(path.getNameCount() - k, path.getNameCount());
            if (same.stream().noneMatch(o -> o.getNameCount() >= end.getNameCount() && o.endsWith(end))) return end.toString();
        }
        return path.toString();
    }

    /** The answer for a batch run. Call on the EDT. */
    static String render(VerificationRunner.Run run, String firstLine) {
        AgentBatch b = run.batch;
        StringBuilder out = new StringBuilder();
        if (firstLine != null) out.append(firstLine).append('\n');
        out.append("Run ").append(run.id()).append(": batch processing of ").append(b.filesText()).append("; ")
            .append(b.options.size()).append(b.options.size() == 1 ? " option row" : " option rows").append(", ")
            .append(b.timeoutSeconds == null ? "no timeout" : "timeout " + b.timeoutSeconds + " s").append(", ")
            .append(b.memoryMb == null ? "no memory limit" : "memory limit " + b.memoryMb + " MB").append(": ");
        switch (b.status()) {
            case RUNNING -> out.append("still running (").append(b.tasksCompleted).append(b.tasksCompleted == 1 ? " query" : " queries")
                .append(" done").append(b.currentFile.isEmpty() ? "" : "; now " + b.currentFile
                    + (b.currentQuery.isEmpty() ? "" : ", " + b.currentQuery)).append(").\n");
            case FINISHED -> out.append(String.format(Locale.ROOT, "finished in %.2f s.%n", b.millis() / 1000.0));
            case STOPPED -> out.append("stopped; the results before it stopped follow.\n");
            case ERROR -> out.append("error: ").append(b.error()).append('\n');
        }
        out.append("Options:");
        for (AgentBatch.Option o : b.options) {
            out.append(' ').append(o.number()).append(" = ").append(o.options().equalsIgnoreCase("default") ? "Default" : "\"" + o.options() + "\"")
                .append(o.options().equalsIgnoreCase("default") ? "" : o.keepKBound() ? " keeping the k-bound" : " without the k-bound")
                .append(", engine ").append(o.engineName()).append(';');
        }
        out.setLength(out.length() - 1);
        out.append(".\n");

        var table = b.table();
        List<File> rowFiles = b.resultFiles();
        int rows = table.getRowCount();
        if (rows == 0) {
            out.append(b.status() == AgentBatch.Status.RUNNING ? "No results yet.\n" : "No results.\n");
        } else {
            out.append("Option | Model | Query | Result | Verification Time | Memory Usage\n");
            for (int r = 0; r < Math.min(rows, MAX_ROWS); r++) {
                BatchProcessingVerificationResult result = table.getResult(r);
                String verdict = String.valueOf(table.getValueAt(r, 3));
                String reason = verdict.startsWith("Error") || verdict.startsWith("Skipped") ? AgentBatch.reason(result) : null;
                out.append(table.getValueAt(r, 0)).append(" | ").append(r < rowFiles.size() ? label(b, rowFiles.get(r)) : table.getValueAt(r, 1)).append(" | ")
                    .append(result.queryName()).append(" | ").append(verdict).append(reason == null ? "" : " (" + reason + ")")
                    .append(" | ").append(table.getValueAt(r, 4)).append(" | ").append(table.getValueAt(r, 5)).append('\n');
            }
            if (rows > MAX_ROWS) out.append("(the first ").append(MAX_ROWS).append(" of ").append(rows).append(" results)\n");
            for (int r = 0; r < rows; r++) {
                String verdict = String.valueOf(table.getValueAt(r, 3));
                if ("N/A".equals(String.valueOf(table.getValueAt(r, 5))) && !verdict.startsWith("Error") && !verdict.startsWith("Skipped")) {
                    out.append("Memory Usage N/A: TAPAAL samples the engine's memory while it runs, and that run ended before it was measured.\n");
                    break;
                }
            }
        }
        if (b.status() != AgentBatch.Status.RUNNING) {
            // TAPAAL's batch lists nothing for a file it cannot read as a net, or one without queries
            java.util.Set<File> withResults = new java.util.HashSet<>(rowFiles);
            for (File f : b.files) {
                if (!withResults.contains(f) && (b.status() == AgentBatch.Status.FINISHED || b.tasksCompleted > 0)) {
                    out.append("Note: no results for ").append(label(b, f)).append(": TAPAAL could not read it as a net, or it has no queries.\n");
                }
            }
        }
        for (String note : b.notes()) out.append("Note: ").append(note.replaceAll("\\s+", " ")).append('\n');
        if (b.status() == AgentBatch.Status.RUNNING) {
            out.append("Call getVerificationResults ").append(run.id()).append(" to wait for the rest, or stopVerification ")
                .append(run.id()).append(" to stop it.\n");
        } else {
            out.append("The results are not saved anywhere; the model files are unchanged, and the engines' input files in the "
                + "temporary folder were removed.\n");
        }
        return out.toString();
    }
}
