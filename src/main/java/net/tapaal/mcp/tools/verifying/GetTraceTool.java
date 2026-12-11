package net.tapaal.mcp.tools.verifying;

import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.CheckQueries;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.verify.QueryOutcome;
import net.tapaal.mcp.verify.VerificationRunner;
import net.tapaal.mcp.verify.TraceSource;
import net.tapaal.mcp.verify.TraceText;
import net.tapaal.mcp.verify.VerifyingTools;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** getTrace: a query's verification trace as text, a page at a time (see {@link TraceText}). */
public final class GetTraceTool {
    private static final Pattern QUERY_UID = Pattern.compile("^q[0-9]+$");

    private static final String DESCRIPTION = "Shows the trace TAPAAL found when verifyQueries verified a query in this session: "
        + "the witness or counterexample, a page of steps at a time. Each step is a delay (with the time reached) or a firing: "
        + "the transition with the tokens it consumed and their ages (in a colored net: its variable binding), then the places "
        + "it changed. "
        + "Each page starts with the full marking; full=true shows the full marking after every step. "
        + "Without runId it uses the query's latest finished run. For a check of verifyQueries, give its name (check1) "
        + "as query and its run as runId. For a workflow analysis (analyzeWorkflow), give the "
        + "trace's name as query (soundness, minimumDuration, strongSoundness or maximumDuration) and the run as runId. "
        + "A HyperLTL query has one trace per trace of the query (T1, T2, ...): without traceName each is shown in turn "
        + "(the same page of each), with traceName only that one.";

    private static final String SCHEMA = "{\"type\": \"object\", \"properties\": {"
        + "\"query\": {\"type\": \"string\", \"description\": \"Query id (like q1) or name; for a workflow analysis "
        + "run, the trace's name.\"}, "
        + "\"runId\": {\"type\": \"string\", \"description\": \"The run (like r3) whose trace to show; default: the query's latest finished run.\"}, "
        + "\"page\": {\"type\": \"integer\", \"minimum\": 0, \"default\": 0, \"description\": \"0-based page.\"}, "
        + "\"pageSize\": {\"type\": \"integer\", \"minimum\": 1, \"maximum\": " + TraceText.MAX_PAGE_SIZE + ", \"default\": "
        + TraceText.DEFAULT_PAGE_SIZE + ", \"description\": \"Steps per page.\"}, "
        + "\"full\": {\"type\": \"boolean\", \"default\": false, \"description\": \"Show the full marking after every step, "
        + "not only the places that changed.\"}, "
        + "\"traceName\": {\"type\": \"string\", \"description\": \"HyperLTL: the trace to show (like T2); default all of them.\"}}, "
        + "\"required\": [\"query\"], \"additionalProperties\": false}";

    private GetTraceTool() {}

    /** @param traces where outcomes are found; asked on every call, so it may change while the server runs */
    public static Tool tool(Workspace workspace, Supplier<TraceSource> traces) {
        return new Tool("getTrace", "verifying", DESCRIPTION, SCHEMA, ThreadMark.EDT, args -> {
            NetDocument doc = workspace.selected();
            try {
                return ToolResult.ok(ReadingTools.header(doc) + getTrace(doc, workspace.ids(doc), traces.get(), args));
            } catch (ToolException e) {
                throw new ToolException(ReadingTools.header(doc) + e.getMessage());
            }
        });
    }

    static String getTrace(NetDocument doc, IdSource ids, TraceSource traces, Map<String, Object> args) throws ToolException {
        String ref = (String) args.get("query");
        String runId = (String) args.get("runId");
        int page = args.get("page") == null ? 0 : ((Number) args.get("page")).intValue();
        int pageSize = args.get("pageSize") == null ? TraceText.DEFAULT_PAGE_SIZE : ((Number) args.get("pageSize")).intValue();
        boolean full = Boolean.TRUE.equals(args.get("full"));
        String traceName = (String) args.get("traceName");

        if (runId != null && traces != null && VerifyingTools.WORKFLOW_TRACES.contains(ref) && traces.isWorkflowAnalysis(runId)) {
            // a trace of a workflow analysis run, which verified no query of the net; in other runs the name is a query's
            Optional<QueryOutcome> named = traces.find(runId, ref);
            if (named.isPresent() && traceName != null) {
                throw new ToolException("The " + ref + " trace of run " + runId + " is a single trace (traceName is for the several "
                    + "traces of a HyperLTL query); leave out traceName.");
            }
            if (named.isPresent()) return TraceText.render(named.get(), IdSource.forNetwork(named.get().traceNetwork()), page, pageSize, full);
            throw new ToolException("Run " + runId + " has no " + ref + " trace. Only a workflow analysis (analyzeWorkflow) has "
                + "traces by name, and only those its answer says are available.");
        }

        TAPNQuery query = null;
        String uid;
        if (runId != null && traces != null && traces.isCheck(runId, ref)) {
            uid = ref.strip(); // a one-off check of verifyQueries, which is no query of the net
        } else try {
            ElementResolver.Resolved resolved = new ElementResolver(doc, ids).resolve(ref, ElementResolver.Kind.QUERY);
            query = (TAPNQuery) resolved.element();
            uid = resolved.uid();
        } catch (ToolException e) {
            if (CheckQueries.isCheckName(ref)) {
                throw new ToolException(runId == null
                    ? "For the trace of a check of verifyQueries, give its run as runId too, e.g. getTrace query " + ref.strip() + " runId r3."
                    : "Run " + runId + " has no " + ref.strip() + "; a check's trace is found with the run that verified it.");
            }
            if (VerifyingTools.WORKFLOW_TRACES.contains(ref)) {
                throw new ToolException("For a trace of a workflow analysis, give the run as runId too, e.g. getTrace query "
                    + ref + " runId r5 (the run analyzeWorkflow named).");
            }
            // A query deleted since its run still has its outcome.
            if (!QUERY_UID.matcher(ref).matches()) throw e;
            uid = ref;
        }

        Optional<QueryOutcome> found = traces == null ? Optional.empty()
            : runId == null ? traces.latestFor(uid) : traces.find(runId, uid);
        if (found.isEmpty()) {
            if (runId != null) {
                throw new ToolException(uid + " was not part of run " + runId + "; call getTrace without runId for its latest run, "
                    + "or run verifyQueries.");
            }
            throw new ToolException(uid + " has not been verified by an agent in this session; run verifyQueries first.");
        }
        QueryOutcome outcome = found.get();
        switch (outcome.status()) {
            case QUEUED, RUNNING -> throw new ToolException(uid + " is still being verified in run " + outcome.runId()
                + "; wait for it with getVerificationResults, then call getTrace again.");
            case STOPPED -> throw new ToolException("The verification of " + uid + " in run " + outcome.runId()
                + " was stopped before it finished, so there is no trace; run verifyQueries again.");
            case ERROR -> throw new ToolException("The verification of " + uid + " in run " + outcome.runId() + " failed, so there is no trace"
                + (outcome.error() == null ? "." : ": " + outcome.error()));
            default -> {
            }
        }
        if (outcome.trace() == null) throw new ToolException(noTrace(uid, outcome, query));

        // A run verifies a copy of the net made when it started, with the same uids as the user's net
        IdSource traceIds = outcome.traceOnUnfoldedNet() ? null
            : outcome.traceNetwork() == doc.network() ? ids : IdSource.forNetwork(outcome.traceNetwork());
        if (!outcome.hasTraces()) {
            if (traceName != null) {
                throw new ToolException(uid + " has a single trace (traceName is for the several traces of a HyperLTL query); leave out traceName.");
            }
            return TraceText.render(outcome, traceIds, page, pageSize, full);
        }
        Map<String, TAPNNetworkTrace> all = outcome.traces();
        String names = String.join(", ", all.keySet());
        if (traceName != null) {
            TAPNNetworkTrace t = all.get(traceName.strip());
            if (t == null) throw new ToolException(uid + " has no trace " + traceName.strip() + "; its traces are " + names + ".");
            return "Trace " + traceName.strip() + " (one of the " + all.size() + " traces " + names + "):\n"
                + TraceText.render(outcome.withTrace(t), traceIds, page, pageSize, full);
        }
        StringBuilder out = new StringBuilder(uid + " has " + all.size() + " traces, one per trace of the HyperLTL query: " + names
            + ". getTrace with traceName shows one of them.\n");
        int i = 0;
        for (Map.Entry<String, TAPNNetworkTrace> e : all.entrySet()) {
            out.append("\nTrace ").append(e.getKey()).append(" (").append(++i).append(" of ").append(all.size()).append("):\n");
            try {
                out.append(TraceText.render(outcome.withTrace(e.getValue()), traceIds, page, pageSize, full));
            } catch (ToolException noPage) {
                out.append(noPage.getMessage()).append('\n');
            }
        }
        return out.toString();
    }

    /** Why a finished verification has no trace. */
    private static String noTrace(String uid, QueryOutcome outcome, TAPNQuery query) {
        String result = outcome.result() == null ? "finished" : outcome.result();
        if (result.contains(VerificationRunner.TRACE_NOT_GENERATED)) {
            return uid + " is " + result + " (run " + outcome.runId() + "), so it has no trace. The answer stands; other "
                + "options may give the trace, e.g. explicit: off (the unfolding engine), in setQueryOptions or a check's options.";
        }
        if (query == null && CheckQueries.isCheckName(uid)) {
            return uid + " is " + result + " (run " + outcome.runId() + ") and has no trace. A check gets a trace only with "
                + "options {\"trace\": \"some\"} (or fastest), and only as a witness (satisfied EF or EG, LTL with E) or a "
                + "counterexample (AG or AF not satisfied, LTL with A); verify the check again with that option if it can have one.";
        }
        if (query != null && query.getTraceOption() == TAPNQuery.TraceOption.NONE) {
            return uid + " is " + result + " (run " + outcome.runId() + ") and has no trace: its trace option is none. "
                + "Set the trace option to some with setQueryOptions and verify again.";
        }
        return uid + " is " + result + " (run " + outcome.runId() + ") and has no trace. TAPAAL gives a trace only when the query's "
            + "trace option is some or fastest, and only as a witness or a counterexample: a satisfied EF or EG query (or an "
            + "LTL query with E) has a witness, an AG or AF query (or an LTL query with A) that is not satisfied has a counterexample. "
            + "Other results have no trace; with trace option none, set it to some with setQueryOptions and verify again.";
    }
}
