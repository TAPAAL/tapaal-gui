package net.tapaal.mcp.verify;

import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.tools.workspace.WorkspaceTools;
import pipe.gui.petrinet.PetriNetTab;

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * verifyQueries, getVerificationResults, stopVerification and unfoldNet. They run on the server thread (ENGINE): they start or
 * stop a run on the EDT, then wait for results off the EDT.
 *
 * <p>Answer format:
 * <pre>
 * Net: intro-example
 * Run r3:
 * q28 "Target Reachable": satisfied (0.12 s; 1,234 states explored, 2,000 discovered, 1,500 stored)
 * q30 "Never": not satisfied (0.05 s); trace available (getTrace q30)
 * q31 "Hard": still running
 * q32 "Next": queued
 * q33 "Old": error: verifydtapn is not set up in TAPAAL; ...
 * Call getVerificationResults r3 to wait for the rest.
 * </pre>
 *
 * <p>unfoldNet starts an unfolding run ({@link AgentUnfold}), which getVerificationResults and stopVerification take
 * like any run. Its answer while it runs, and after it stopped or failed:
 * <pre>
 * Net: referendum-colored.tapn
 * Run r4: unfolding referendum-colored.tapn with verifypn (partitioning: on, color fixpoint: on, symmetric variables: on): still running.
 * Call getVerificationResults r4 to wait for it, or stopVerification r4 to stop it.
 * </pre>
 * Once it has finished, the answer is about the new tab, like convertNet's: its "Net:" line, the run with "finished in
 * 1.20 s; the unfolded net is in this new tab, which is selected. ...", notes, the open tabs, the getModel summary
 * without elements and the net's problems.
 */
public final class VerifyingTools {
    public static final String GROUP = "verifying";
    /** Below the usual 60-second tool-call timeout of MCP clients. */
    public static final int MAX_WAIT_SECONDS = 55;
    static final int DEFAULT_WAIT_SECONDS = 30;
    /** How long stopVerification waits for the engine to end. */
    private static final long STOP_WAIT_MILLIS = 10_000;

    private static final String WAIT_SCHEMA = "\"waitSeconds\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_WAIT_SECONDS
        + ", \"default\": " + DEFAULT_WAIT_SECONDS + ", \"description\": \"How long to wait for results before answering with what is "
        + "done so far (0 answers at once). The run goes on either way.\"}";
    private static final String RUN_SCHEMA = "\"runId\": {\"type\": \"string\", \"description\": \"The run, e.g. r3, as named by verifyQueries or unfoldNet.";

    private VerifyingTools() {}

    public static List<Tool> all(Workspace workspace, VerificationRunner runner) {
        return List.of(
            new Tool("verifyQueries", GROUP,
                "Verifies queries of the selected net with TAPAAL's engines (verifytapn, verifydtapn, verifypn), one after the "
                    + "other, using each query's own options. Quick results come back in the same call; a longer run goes on in "
                    + "TAPAAL after waitSeconds, and you fetch its results with getVerificationResults. The user sees the run in "
                    + "TAPAAL (with a Stop button) and the results at the queries. Answers per query: satisfied / not satisfied / "
                    + "a probability, time and explored states, whether a trace is available (read it with getTrace), still "
                    + "running, queued, or an error. Only one run goes at a time, and the net cannot be edited while it runs. "
                    + "The run verifies the net as it was when the call started.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"queries\": {\"type\": \"array\", \"items\": {\"type\": \"string\"}, \"description\": \"The queries to verify, "
                    + "in order: ids (q3) or names. Default: all active queries of the net.\"}, "
                    + WAIT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    @SuppressWarnings("unchecked")
                    List<Object> refs = (List<Object>) args.get("queries");
                    VerificationRunner.Run run = onEdt(() -> {
                        PetriNetTab tab = workspace.selectedTab();
                        try {
                            return runner.start(tab, queriesToRun(workspace, refs));
                        } catch (ToolException e) {
                            throw new ToolException(ReadingTools.header(NetDocument.fromTab(tab)) + e.getMessage());
                        }
                    });
                    return ToolResult.ok(waitAndRender(run, waitMillis(args), null));
                }),
            new Tool("getVerificationResults", GROUP,
                "Waits for the results of a verification run started by verifyQueries and answers in the same form: each "
                    + "query's result, or still running / queued. Call it again while queries are still running. For an "
                    + "unfolding started by unfoldNet it answers as unfoldNet does.",
                "{\"type\": \"object\", \"properties\": {" + RUN_SCHEMA + " Default: the latest run.\"}, " + WAIT_SCHEMA
                    + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    onEdt(workspace::selected); // like every tool: says so when no net is open
                    return ToolResult.ok(waitAndRender(withHeader(workspace, () -> findRun((String) args.get("runId"))), waitMillis(args), null));
                }),
            new Tool("stopVerification", GROUP,
                "Stops a verification run: the engine working on a query is killed, and queued queries are not verified. "
                    + "Answers what finished before and what was stopped. Also stops an unfolding started by unfoldNet; no tab "
                    + "is opened then.",
                "{\"type\": \"object\", \"properties\": {" + RUN_SCHEMA + " Default: the run going on.\"}}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    String id = (String) args.get("runId");
                    onEdt(workspace::selected);
                    VerificationRunner.Run run = withHeader(workspace, () -> id == null
                        ? VerificationRunner.active().orElseThrow(() -> new ToolException(noRunGoing()))
                        : findRun(id));
                    String finished = "Run " + run.id() + " had already finished; nothing was stopped.";
                    // decided on the EDT, where an unfolding opens its tab: one that has opened it has finished
                    if (!onEdt(() -> VerificationRunner.stopUnlessEnded(run))) {
                        waitFor(run, STOP_WAIT_MILLIS); // its last steps (removing files) need not be stopped
                        return ToolResult.ok(waitAndRender(run, 0, finished));
                    }
                    String done = waitFor(run, STOP_WAIT_MILLIS) ? "Stopped run " + run.id() + "."
                        : "Asked run " + run.id() + " to stop, but its engine has not ended yet.";
                    return ToolResult.ok(waitAndRender(run, 0, done));
                }),
            new Tool("unfoldNet", GROUP,
                "Unfolds the selected colored net into an equivalent net without colors, as TAPAAL's Unfold net does, with its "
                    + "engine (verifypn, or verifydtapn for timed nets). The unfolded net opens in a new tab named like "
                    + "referendum-colored-unfolded.tapn and is selected; the original tab is not changed, and its queries are not "
                    + "copied (as in TAPAAL). The new tab is not "
                    + "saved; only the user can save it, and you may close it with closeTab while nothing in it has changed. It "
                    + "runs like a verification: a quick unfolding answers in the same call with the new tab's summary; a longer "
                    + "one goes on in TAPAAL after waitSeconds (the user sees it with a Stop button), and you fetch its result "
                    + "with getVerificationResults and stop it with stopVerification. Only one run (verification or unfolding) "
                    + "goes at a time, and the net cannot be edited while it runs. The three options are those of TAPAAL's "
                    + "unfold dialog and apply to untimed nets only.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"partitioning\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Partition the colors "
                    + "into the classes the net distinguishes (fewer unfolded places and transitions).\"}, "
                    + "\"colorFixpoint\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Compute which colors "
                    + "can reach each place and leave out the rest.\"}, "
                    + "\"symmetricVars\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Bind symmetric "
                    + "variables only once (fewer unfolded transitions).\"}, "
                    + WAIT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    boolean partitioning = flag(args, "partitioning");
                    boolean colorFixpoint = flag(args, "colorFixpoint");
                    boolean symmetricVars = flag(args, "symmetricVars");
                    VerificationRunner.Run run = onEdt(() -> {
                        PetriNetTab tab = workspace.selectedTab();
                        try {
                            return runner.startUnfolding(tab, partitioning, colorFixpoint, symmetricVars);
                        } catch (ToolException e) {
                            throw new ToolException(ReadingTools.header(NetDocument.fromTab(tab)) + e.getMessage());
                        }
                    });
                    return ToolResult.ok(waitAndRender(run, waitMillis(args), null));
                })
        );
    }

    /** A boolean option of unfoldNet; true (as in TAPAAL's unfold dialog) when left out. */
    private static boolean flag(Map<String, Object> args, String name) throws ToolException {
        Object value = args.get(name);
        if (value == null) return true;
        if (value instanceof Boolean b) return b;
        throw new ToolException(name + " must be true or false.");
    }

    /** Runs {@code call}; a refusal it throws starts with the selected net's "Net:" line, like every answer. */
    private static <T> T withHeader(Workspace workspace, EdtCall<T> call) throws ToolException {
        try {
            return call.call();
        } catch (ToolException e) {
            String header = onEdt(() -> {
                try {
                    return ReadingTools.header(workspace.selected());
                } catch (ToolException noNet) {
                    return "";
                }
            });
            throw new ToolException(header + e.getMessage());
        }
    }

    private static String noRunGoing() {
        return VerificationRunner.latest().map(r -> "No verification is running; the latest run, " + r.id() + ", has finished. "
            + "Read its results with getVerificationResults " + r.id() + ".").orElse("No verification is running.");
    }

    private static long waitMillis(Map<String, Object> args) {
        Object w = args.get("waitSeconds");
        long seconds = w instanceof Number n ? n.longValue() : DEFAULT_WAIT_SECONDS;
        return Math.max(0, Math.min(MAX_WAIT_SECONDS, seconds)) * 1000;
    }

    private static VerificationRunner.Run findRun(String id) throws ToolException {
        if (id == null || id.isBlank()) {
            return VerificationRunner.latest().orElseThrow(() -> new ToolException("No verification has been run yet; start one with verifyQueries."));
        }
        String r = id.strip();
        return VerificationRunner.run(r).orElseThrow(() -> new ToolException("There is no run " + r + "."
            + VerificationRunner.latest().map(l -> " The latest run is " + l.id() + ".").orElse(" No verification has been run yet.")));
    }

    /** The tab's queries named by {@code refs}, in that order; all active queries when {@code refs} is null. Call on the EDT. */
    private static List<TAPNQuery> queriesToRun(Workspace workspace, List<Object> refs) throws ToolException {
        NetDocument doc = workspace.selected();
        List<TAPNQuery> result = new ArrayList<>();
        if (refs == null) {
            for (TAPNQuery q : doc.queries()) {
                if (q.isActive()) result.add(q);
            }
            if (result.isEmpty()) {
                throw new ToolException(doc.queries().isEmpty() ? "The net has no queries; add one with editQueries."
                    : "The net has no active queries (each one refers to a component that is not active).");
            }
            return result;
        }
        if (refs.isEmpty()) throw new ToolException("No queries given; leave out \"queries\" to verify all active queries.");
        ElementResolver resolver = new ElementResolver(doc, workspace.ids(doc));
        for (Object ref : refs) {
            TAPNQuery q = (TAPNQuery) resolver.resolve((String) ref, ElementResolver.Kind.QUERY).element();
            if (result.stream().noneMatch(x -> x == q)) result.add(q);
        }
        return result;
    }

    /** Waits up to {@code millis} (not on the EDT), then renders the run. */
    private static String waitAndRender(VerificationRunner.Run run, long millis, String firstLine) throws ToolException {
        if (!SwingUtilities.isEventDispatchThread()) waitFor(run, millis);
        return onEdt(() -> render(run, firstLine));
    }

    private static boolean waitFor(VerificationRunner.Run run, long millis) {
        if (SwingUtilities.isEventDispatchThread()) return run.isFinished();
        try {
            return run.await(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return run.isFinished();
        }
    }

    /** The answer for a run, as in the class comment. Call on the EDT. */
    static String render(VerificationRunner.Run run, String firstLine) throws ToolException {
        if (run.isUnfolding()) return renderUnfolding(run, firstLine);
        PetriNetTab tab = run.tab();
        StringBuilder out = new StringBuilder(tab != null ? ReadingTools.header(NetDocument.fromTab(tab)) : "Net: " + run.netName() + " (closed)\n");
        if (firstLine != null) out.append(firstLine).append('\n');
        out.append("Run ").append(run.id()).append(":\n");
        boolean unfinished = false;
        for (QueryOutcome o : run.outcomes()) {
            out.append(o.queryUid()).append(" \"").append(o.queryName()).append("\": ").append(line(o)).append('\n');
            unfinished |= o.status() == QueryOutcome.Status.QUEUED || o.status() == QueryOutcome.Status.RUNNING;
        }
        if (unfinished) out.append("Call getVerificationResults ").append(run.id()).append(" to wait for the rest.\n");
        return out.toString();
    }

    /** The answer for an unfolding run, as in the class comment. Call on the EDT. */
    private static String renderUnfolding(VerificationRunner.Run run, String firstLine) throws ToolException {
        AgentUnfold u = run.unfold;
        PetriNetTab original = run.tab();
        String what = "Run " + run.id() + ": unfolding " + run.netName() + " " + u.how(run.tabLens().isTimed());
        PetriNetTab unfolded = u.unfolded();
        if (unfolded != null && !u.workspace().allTabs().contains(unfolded)) unfolded = null; // closed since
        if (u.status() == AgentUnfold.Status.FINISHED && unfolded != null) {
            String took = String.format(java.util.Locale.ROOT, "%.2f s", u.millis() / 1000.0);
            String done = (firstLine == null ? "" : firstLine + "\n") + what + ": finished in " + took + "; the unfolded net "
                + (u.selected() ? "is in this new tab, which is selected" : "is in this new tab, which is not selected as another "
                + "tab was selected when it opened (selectTab " + unfolded.getTabTitle() + " to work on it)") + ". The tab "
                + run.netName() + " is unchanged. The new tab is not saved; only the user can save it. You may close it with "
                + "closeTab while nothing in it has changed.";
            List<String> notes = new ArrayList<>(u.notes());
            int originalQueries = original == null ? 0 : count(original.queries());
            if (originalQueries > 0 && count(unfolded.queries()) == 0) {
                notes.add("As in TAPAAL's own unfold, the " + (originalQueries == 1 ? "query" : originalQueries + " queries") + " of "
                    + run.netName() + " " + (originalQueries == 1 ? "is" : "are") + " not copied to the new tab; add them with "
                    + "editQueries if they are needed there.");
            }
            if (!unfolded.network().isNetDrawable() && unfolded.network().paintNet()) {
                notes.add("The net is too big for TAPAAL to draw well; the user may want to save it and open it again.");
            }
            NetDocument doc = NetDocument.fromTab(unfolded);
            return WorkspaceTools.answer(u.workspace(), unfolded, done, notes)
                + ProblemCollector.render(ProblemCollector.collect(doc, u.workspace().ids(doc)), doc.components().size() > 1);
        }
        StringBuilder out = new StringBuilder(original != null ? ReadingTools.header(NetDocument.fromTab(original)) : "Net: " + run.netName() + " (closed)\n");
        if (firstLine != null) out.append(firstLine).append('\n');
        out.append(what).append(": ").append(switch (u.status()) {
            case RUNNING -> "still running.\nCall getVerificationResults " + run.id() + " to wait for it, or stopVerification "
                + run.id() + " to stop it.";
            case FINISHED -> "finished; its tab " + u.unfoldedName() + " has been closed since.";
            case STOPPED -> "stopped; no tab was opened.";
            case ERROR -> "error: " + u.error();
        }).append('\n');
        return out.toString();
    }

    private static int count(Iterable<?> items) {
        int n = 0;
        for (Object ignored : items) n++;
        return n;
    }

    private static String line(QueryOutcome o) {
        return switch (o.status()) {
            case QUEUED -> "queued";
            case RUNNING -> "still running";
            case STOPPED -> "stopped";
            case ERROR -> "error: " + o.error();
            case FINISHED -> {
                String details = String.format(java.util.Locale.ROOT, "%.2f s", o.millis() / 1000.0) + (o.stats() == null ? "" : "; " + o.stats());
                yield o.result() + " (" + details + ")" + (o.trace() != null ? "; trace available (getTrace " + o.queryUid() + ")" : "");
            }
        };
    }

    @FunctionalInterface
    private interface EdtCall<T> {
        T call() throws ToolException;
    }

    /** Runs {@code call} on the EDT and returns its result; its ToolException is rethrown here. */
    private static <T> T onEdt(EdtCall<T> call) throws ToolException {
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
