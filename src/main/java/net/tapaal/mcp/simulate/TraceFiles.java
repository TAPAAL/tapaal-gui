package net.tapaal.mcp.simulate;

import dk.aau.cs.Messenger;
import dk.aau.cs.io.NamePurifier;
import dk.aau.cs.io.TraceImportExport;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedArcPetriNetTrace;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPNTraceParser;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.server.McpServer;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ReadFile;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ExportTool;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.verify.QueryOutcome;
import net.tapaal.mcp.verify.TraceSource;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.animation.Animator;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * exportTrace and importTrace: the simulator's Export trace and Import trace, in TAPAAL's trace file format (the XML of
 * the verification engines' traces), made and read by TAPAAL's own {@link TraceImportExport}. The export is the
 * tool's answer and is never written to a file; the import reads text or a file the agent names, refuses what TAPAAL
 * would answer with an error dialog, and loads the trace into the simulator, where goToStep and fire follow it.
 */
public final class TraceFiles {
    private TraceFiles() {}

    public static List<Tool> all(Workspace workspace, Supplier<TraceSource> traces) {
        return List.of(
            new Tool("exportTrace", SimulatingTools.GROUP,
                "Answers with a trace in TAPAAL's trace file format (.trc: the XML of the verification engines' traces), made "
                    + "by TAPAAL's Export trace: without query, the simulator's current trace (its whole history, or the loaded "
                    + "traces), as the simulator's Export trace writes it; with query (and runId), the trace getTrace shows for "
                    + "that query or workflow analysis, on the net as it is now (a HyperLTL query's traces all, by name, in one "
                    + "<trace-list>). The text is NOT saved anywhere: the user can "
                    + "save it, and importTrace loads it back into the simulator. An export longer than "
                    + ExportTool.MAX_CHARACTERS + " characters is refused with its size.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"query\": {\"type\": \"string\", \"description\": \"Query id (like q1) or name whose verification trace "
                    + "to export (for a workflow analysis run, the trace's name); default: the simulator's trace.\"}, "
                    + "\"runId\": {\"type\": \"string\", \"description\": \"The run (like r3) of the query's trace; default its latest finished run.\"}}, "
                    + "\"additionalProperties\": false}",
                ThreadMark.EDT, args -> {
                    PetriNetTab tab = workspace.selectedTab();
                    String header = header(tab);
                    try {
                        return ToolResult.ok(header + exportTrace(tab, traces.get(), (String) args.get("query"), (String) args.get("runId"),
                            ExportTool.MAX_CHARACTERS));
                    } catch (ToolException e) {
                        throw new ToolException(header + e.getMessage());
                    }
                }),
            new Tool("importTrace", SimulatingTools.GROUP,
                "Loads a trace in TAPAAL's trace file format into the simulator, as the simulator's Import trace does: give the "
                    + "file's text as text (e.g. from exportTrace), or path (an absolute path of a .trc file; it is only read, at "
                    + "most " + ReadFile.MAX_BYTES + " bytes). In the editor it enters simulation mode itself, as startSimulation does. A "
                    + "trace that does not parse or does not fit the net (a transition or place it does not have, a step that "
                    + "cannot happen) is refused with the reason before anything changes. Only the steps of a colored trace are "
                    + "checked by TAPAAL's engine while they are loaded: one whose bindings cannot fire is refused then, and "
                    + "importTrace returns to the editor if it came from there (the selection and the drawing tool may be "
                    + "reset). Refused while TAPAAL's own random simulation runs. The trace replaces the simulation's history: "
                    + "in a simulation the user started and has taken steps in, it is refused unless replace is true, which you "
                    + "give only after asking the user. Then goToStep follows "
                    + "the trace. A file with several traces (a <trace-list>, e.g. of a HyperLTL query) loads them all, as "
                    + "TAPAAL does: the first (or traceName) is shown and the simulator's \"Select a trace\" box offers the others; "
                    + "goToStep traceName switches. Answers with the trace's length and the state.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"text\": {\"type\": \"string\", \"description\": \"The trace file's text: <trace> (or <trace-list>) with "
                    + "<transition> and <delay> steps.\"}, "
                    + "\"path\": {\"type\": \"string\", \"description\": \"Absolute path of a trace file to read instead.\"}, "
                    + "\"traceName\": {\"type\": \"string\", \"description\": \"Of a file with several traces, the one to show first "
                    + "(its name attribute, like T2); default the first.\"}, "
                    + "\"replace\": {\"type\": \"boolean\", \"description\": \"Replace the history of a simulation the user started "
                    + "and took steps in (ask the user first); default false.\"}}, "
                    + "\"additionalProperties\": false}",
                ThreadMark.ENGINE, args -> {
                    String text = (String) args.get("text");
                    String traceName = args.get("traceName") == null ? null : ((String) args.get("traceName")).strip();
                    String path = (String) args.get("path");
                    // The file is read off the EDT (a slow disk must not freeze TAPAAL); a refusal is answered with the net's name.
                    String read = null;
                    ToolException early = null;
                    try {
                        if ((text == null) == (path == null)) throw new ToolException("Give either text (the trace file's text) or path (an absolute file path).");
                        if (path != null) read = new String(ReadFile.read(path, "trace file"), StandardCharsets.UTF_8);
                    } catch (ToolException e) {
                        early = e;
                    }
                    String content = path != null ? read : text;
                    ToolException refusal = early;
                    if (refusal != null) {
                        // refused before anything changes, also before entering simulation mode
                        throw OnEdt.call(() -> new ToolException(header(workspace.selectedTab()) + refusal.getMessage()));
                    }
                    // in the editor, it enters simulation mode first, and leaves it again when the trace is refused
                    boolean replace = Boolean.TRUE.equals(args.get("replace"));
                    return SimulatingTools.inSimulationMode(workspace, "importTrace", tab -> prepare(tab, content, path, traceName),
                        (tab, prepared) -> load(tab, prepared, traceName, replace));
                })
        );
    }

    private static String header(PetriNetTab tab) {
        return ReadingTools.header(NetDocument.fromTab(tab));
    }

    // ---- exportTrace ----

    static String exportTrace(PetriNetTab tab, TraceSource source, String query, String runId, int maxCharacters) throws ToolException {
        Animator animator = tab.getAnimator();
        Map<String, Iterable<TAPNNetworkTraceStep>> traces = new LinkedHashMap<>();
        TAPNNetworkTrace loaded;
        NetworkMarking initial;
        String what;
        int steps;
        if (query == null) {
            if (runId != null) throw new ToolException("runId needs query: the query whose trace to export.");
            if (!tab.isInAnimationMode()) {
                throw new ToolException("TAPAAL is in editing mode, not simulation mode, so there is no simulator trace: call "
                    + "startSimulation first, then exportTrace again, or give query to export a verification trace.");
            }
            // As TAPAAL's Export trace: the loaded traces by name while one of them is shown, else the history.
            traces.putAll(TraceImportExport.simulatorTraces(animator));
            loaded = animator.getTrace();
            initial = animator.getInitialMarking();
            steps = animator.getActionHistory().size();
            what = "The simulator's trace (" + steps + (steps == 1 ? " step" : " steps")
                + (traces.size() > 1 ? "; " + traces.size() + " traces: " + String.join(", ", traces.keySet()) : "") + ")";
        } else {
            QueryOutcome outcome = SimulatingTools.outcome(tab, source, query, runId);
            // In simulation mode the net's marking is the simulated one; the trace starts from the initial marking.
            initial = tab.isInAnimationMode() ? animator.getInitialMarking() : tab.network().marking();
            // a HyperLTL query's traces all, by name, as TAPAAL's Export trace writes the traces loaded together
            Map<String, TAPNNetworkTrace> outcomeTraces = outcome.hasTraces() ? outcome.traces() : Map.of("T1", outcome.trace());
            loaded = null;
            for (Map.Entry<String, TAPNNetworkTrace> e : outcomeTraces.entrySet()) {
                TAPNNetworkTrace t = SimulatingTools.userTrace(tab, outcome.withTrace(e.getValue()), initial);
                for (TAPNNetworkTraceStep step : t) {
                    if (step instanceof TAPNNetworkColoredTransitionStep colored && colored.getMarking() == null) {
                        throw new ToolException("The trace of " + outcome.queryUid() + " gives the bindings of its firings but not the "
                            + "markings after them, which TAPAAL's trace format holds; load it into the simulator with startSimulation "
                            + "trace " + outcome.queryUid() + " (which computes them), then call exportTrace without query.");
                    }
                }
                traces.put(e.getKey(), t);
                if (loaded == null) loaded = t;
            }
            steps = 0;
            for (TAPNNetworkTraceStep ignored : loaded) steps++;
            String of = outcome.queryUid() + " \"" + outcome.queryName() + "\" (run " + outcome.runId()
                + (outcome.result() == null ? "" : ", " + outcome.result());
            what = outcome.hasTraces()
                ? "The " + traces.size() + " traces of " + of + "; " + String.join(", ", traces.keySet()) + ")"
                : "The trace of " + of + "; " + steps + (steps == 1 ? " step" : " steps") + ")";
        }

        List<String> notes = new ArrayList<>();
        String text;
        try {
            text = TraceImportExport.prepareTraceStream(tab, ExportTool.collecting(notes), traces, loaded, initial)
                .toString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ToolException("TAPAAL could not export the trace: " + e);
        }
        if (text.length() > maxCharacters) {
            throw new ToolException(what + " is " + text.length() + " characters in TAPAAL's trace format, more than the "
                + maxCharacters + " exportTrace answers with; read it with getSimulationState or getTrace instead.");
        }
        StringBuilder out = new StringBuilder();
        long lines = text.lines().count();
        out.append(what).append(" in TAPAAL's trace format: ").append(text.length()).append(" characters, ").append(lines)
            .append(lines == 1 ? " line" : " lines").append(". Not saved anywhere; the user can save it, and importTrace loads it.\n");
        for (String note : notes) out.append("Note: ").append(note).append('\n');
        out.append('\n').append(text);
        if (!text.endsWith("\n")) out.append('\n');
        return out.toString();
    }

    // ---- importTrace ----

    /** A trace file's traces, read and checked against the net, ready to load into the simulator. */
    record Prepared(TAPNNetworkTrace first, Map<String, TAPNNetworkTrace> all, List<String> notes, String source) {
    }

    /** importTrace in simulation mode: {@link #prepare} and {@link #load}; for tests. */
    static String importTrace(PetriNetTab tab, String text, String path) throws ToolException {
        return load(tab, prepare(tab, text, path, null), null, false);
    }

    /**
     * Reads the trace file's {@code text} (read from {@code path} already when a path is given, else null) and refuses,
     * with the reason, what does not parse or does not fit the net, also in the editor: nothing changes before it is
     * loaded. Only the steps of a colored trace are checked by TAPAAL's engine, when they are loaded.
     *
     * @param traceName of a file with several traces, the one to show first; null for the first, as TAPAAL
     */
    static Prepared prepare(PetriNetTab tab, String text, String path, String traceName) throws ToolException {
        if (path == null && text.length() > ReadFile.MAX_BYTES) {
            throw new ToolException("text is " + text.length() + " characters, more than the " + ReadFile.MAX_BYTES + " this tool reads.");
        }
        String source = path != null ? path.strip() : "the text";
        List<String> notes = new ArrayList<>();
        Messenger messenger = ExportTool.collecting(notes);
        checkParsable(tab, messenger, text);
        Tuple<TAPNNetworkTrace, Map<String, TAPNNetworkTrace>> parsed;
        try {
            parsed = TraceImportExport.parseTraces(tab, messenger, new BufferedReader(new StringReader(text)));
        } catch (RuntimeException e) {
            throw new ToolException("TAPAAL could not import the trace (" + e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : ": " + e.getMessage()) + "). Does the trace belong to this net?");
        }
        // the simulation starts from the net's own marking: in the editor its marking, in simulation mode the initial one
        NetworkMarking initial = tab.isInAnimationMode() ? tab.getAnimator().getInitialMarking() : tab.network().marking();
        Map<String, TAPNNetworkTrace> all = parsed.value2();
        if (traceName != null && (all.size() < 2 || !all.containsKey(traceName))) {
            throw new ToolException(all.size() < 2 ? "The text has a single trace; leave out traceName."
                : "The text has no trace " + traceName + "; its traces are " + String.join(", ", all.keySet()) + ".");
        }
        for (Map.Entry<String, TAPNNetworkTrace> e : all.entrySet()) {
            SimulatingTools.Misfit misfit = SimulatingTools.misfit(tab, e.getValue(), initial);
            if (misfit != null) {
                throw new ToolException("The trace" + (all.size() > 1 ? " " + e.getKey() : "") + " does not fit the net: step "
                    + misfit.step() + " fails" + (misfit.reason() == null || misfit.reason().isBlank() ? "" : " (" + misfit.reason() + ")")
                    + ". Does the trace belong to this net?");
            }
        }
        return new Prepared(parsed.value1(), all, notes, source);
    }

    /**
     * Loads {@code prepared} into the simulator, in simulation mode, as the simulator's Import trace does, without its
     * dialogs. Refuses to replace the history of a simulation the user started and took steps in unless {@code replace}.
     */
    static String load(PetriNetTab tab, Prepared prepared, String traceName, boolean replace) throws ToolException {
        if (!tab.isInAnimationMode()) throw new ToolException(SimulatingTools.notSimulating("importTrace"));
        String dialog = McpServer.visibleModalDialogTitle();
        if (dialog != null) throw new ToolException("TAPAAL is showing a dialog (\"" + dialog + "\"). Close it and try again.");
        SimulatingTools.checkNoRandomSimulation();
        Animator animator = tab.getAnimator();
        // The engine may have stopped meanwhile; TAPAAL would then show an error dialog.
        if (tab.getLens().isColored() && !animator.isUsingInteractiveEngine()) throw new ToolException(SimulatingTools.ENGINE_STOPPED);
        int replaced = animator.getActionHistory().size();
        if (replaced > 0 && !tab.simulationStartedByAgent() && !replace) {
            throw new ToolException("The user's own simulation has " + replaced + (replaced == 1 ? " step" : " steps") + ", which the "
                + "trace would replace (TAPAAL's Import trace asks about that). Ask the user, then call importTrace with replace: true.");
        }
        Map<String, TAPNNetworkTrace> all = prepared.all();
        animator.reset(true);
        String error = animator.setTraceWithoutDialogs(prepared.first(), all.size() > 1 ? all : null);
        if (error != null) throw new ToolException("TAPAAL could not load the trace into the simulator: " + error + ".");
        if (!tab.isInAnimationMode() || animator.getTrace() == null) {
            throw new ToolException("TAPAAL could not load the trace into the simulator.");
        }
        if (tab.getLens().isColored()) checkColoredStepsLoaded(tab, animator);
        String switched = traceName == null || traceName.equals(SimulatingTools.shownTraceName(tab)) ? ""
            : SimulatingTools.switchAfterLoading(tab, traceName);
        int n = animator.getActionHistory().size();
        StringBuilder out = new StringBuilder();
        if (all.size() > 1) {
            out.append("Imported ").append(all.size()).append(" traces from ").append(prepared.source()).append(", as TAPAAL's Import trace does: ")
                .append(SimulatingTools.tracesText(all, SimulatingTools.shownTraceName(tab)));
        } else {
            out.append("Imported a trace of ").append(n).append(n == 1 ? " step" : " steps").append(" from ").append(prepared.source());
        }
        out.append(replaced > 0 ? "; it replaced the history of " + replaced + (replaced == 1 ? " step" : " steps") + "." : ".")
            .append(all.size() > 1 ? " goToStep follows the shown one, and goToStep traceName shows another, as the simulator's "
                + "\"Select a trace\" box does.\n" : " goToStep follows it.\n").append(switched);
        for (String note : prepared.notes()) out.append("Note: ").append(note.strip().replaceAll("\\s+", " ")).append('\n');
        return out.append(new SimulationText(tab).state()).toString();
    }

    /**
     * Refuses a colored trace whose steps TAPAAL's engine could not fire while it was loaded (it gives such a step no
     * marking, and TAPAAL would show stale markings), or when the engine stopped meanwhile.
     */
    private static void checkColoredStepsLoaded(PetriNetTab tab, Animator animator) throws ToolException {
        if (!animator.isUsingInteractiveEngine()) {
            animator.reset(true); // not left loaded with stale markings
            throw new ToolException("TAPAAL's simulation engine stopped while it loaded the trace's steps, which may not fit the "
                + "net (a binding it cannot fire); call stopSimulation and startSimulation again.");
        }
        int i = 0;
        for (TAPNNetworkTraceStep step : animator.getTrace()) {
            i++;
            if (step instanceof TAPNNetworkColoredTransitionStep colored && colored.getMarking() == null) {
                animator.reset(true); // not left loaded with stale markings
                throw new ToolException("The trace does not fit the net: step " + i + " (" + colored.getTransition().name()
                    + ") cannot fire with its bindings, as TAPAAL's engine says. Does the trace belong to this net?");
            }
        }
    }

    private static final Pattern TRANSITION_ID = Pattern.compile("<transition\\s[^>]*?\\bid=\"([^\"]*)\"");
    private static final Pattern TOKEN_PLACE = Pattern.compile("<token\\s[^>]*?\\bplace=\"([^\"]*)\"");

    /**
     * Refuses, with the reason, a text TAPAAL's trace parser finds no trace in, or whose steps name transitions or places
     * the net does not have; TAPAAL itself then fails with "Does the trace belong to this model?".
     */
    private static void checkParsable(PetriNetTab tab, Messenger messenger, String text) throws ToolException {
        Map<String, TimedArcPetriNetTrace> composed;
        try {
            TAPNComposer composer = new TAPNComposer(messenger, tab.getGuiModels(), tab.getLens(), false, true);
            TimedArcPetriNet model = composer.transformModel(tab.network()).value1();
            // The names as the parser looks them up (EngineNameResolver), to say which one the net does not have.
            Matcher t = TRANSITION_ID.matcher(text);
            while (t.find()) {
                String id = t.group(1);
                if (model.getTransitionByName(id) == null && model.getTransitionByName(NamePurifier.purify(id)) == null) {
                    throw new ToolException("The trace does not belong to this net: it fires transition " + id + ", which the net "
                        + "does not have (a trace file names a transition by component and name, as exportTrace writes it).");
                }
            }
            Matcher p = TOKEN_PLACE.matcher(text);
            while (p.find()) {
                String id = p.group(1);
                if (model.getPlaceByName(id) == null && model.getPlaceByName(NamePurifier.purify(id)) == null) {
                    throw new ToolException("The trace does not belong to this net: it consumes a token from place " + id
                        + ", which the net does not have (a trace file names a place by component and name, as exportTrace writes it).");
                }
            }
            composed = new VerifyTAPNTraceParser(model, tab.getLens().isColored()).parseTraces(new BufferedReader(new StringReader(text)));
        } catch (RuntimeException e) {
            throw new ToolException("TAPAAL could not read the trace (" + e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : ": " + e.getMessage()) + "). Does the trace belong to this net?");
        }
        if (composed == null || composed.isEmpty()) {
            throw new ToolException("TAPAAL finds no trace in the text: a trace file has a <trace> element (or a <trace-list> of "
                + "them) with <transition> and <delay> steps, as exportTrace gives it.");
        }
    }
}
