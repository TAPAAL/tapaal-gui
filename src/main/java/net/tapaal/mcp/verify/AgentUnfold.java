package net.tapaal.mcp.verify;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.NameTransformer;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.NameMapping;
import dk.aau.cs.verification.ProcessRunner;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerificationOptions;
import dk.aau.cs.verification.VerifyTAPN.ColorBindingParser;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.TabTransformer;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.UnfoldNet;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.tools.workspace.AgentTabs;
import net.tapaal.mcp.tools.workspace.WorkspaceTools;
import net.tapaal.mcp.ui.AgentRunIndicator;
import pipe.gui.Constants;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.dataLayer.DataLayer;

import javax.swing.SwingUtilities;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * The unfolding part of an agent run ({@link VerificationRunner#startUnfolding}): TAPAAL's Unfold net without its
 * dialogs. On the run's thread the engine (verifydtapn for timed nets, else verifypn) unfolds a copy of the net saved
 * when the run started, through temporary files that are removed afterwards; on the EDT the unfolded net then opens in a
 * new, unsaved tab, which {@link AgentTabs} lets the agent close while it is untouched. The original tab is not changed.
 */
final class AgentUnfold {
    enum Status { RUNNING, FINISHED, STOPPED, ERROR }

    private final Workspace workspace;
    /** The chat conversation that started the run (the answer tells it that the new tab has its own), or null. */
    private final String conversation = OnEdt.conversation();
    final boolean partitioning;
    final boolean colorFixpoint;
    final boolean symmetricVars;
    private volatile Status status = Status.RUNNING;
    private volatile String error;
    private volatile String engineName;
    private volatile long millis = -1;
    /** The unfolded net's tab once it is open. */
    private volatile WeakReference<PetriNetTab> unfolded = new WeakReference<>(null);
    private volatile String unfoldedName;
    /** Whether the new tab was selected when it opened (not when another tab than the original was selected then). */
    private volatile boolean selected;
    /** For a chat conversation with its own net, the answer's sentence that the new tab has its own conversation; else null. */
    private volatile String ownConversation;
    /** What TAPAAL would show in dialogs about the unfolded net. */
    private final List<String> notes = new ArrayList<>();
    /** How long the end of a run waits for a stopped engine to exit before removing its files. */
    private static final long ENGINE_EXIT_MILLIS = 3_000;

    private Thread thread; // guarded by this
    private ProcessRunner engineProcess; // guarded by this
    private boolean stopRequested; // guarded by this

    AgentUnfold(Workspace workspace, boolean partitioning, boolean colorFixpoint, boolean symmetricVars) {
        this.workspace = workspace;
        this.partitioning = partitioning;
        this.colorFixpoint = colorFixpoint;
        this.symmetricVars = symmetricVars;
    }

    Workspace workspace() { return workspace; }
    Status status() { return status; }
    String error() { return error; }
    long millis() { return millis; }
    /** The unfolded net's tab, or null when none opened or it is closed again. */
    PetriNetTab unfolded() { return unfolded.get(); }
    String unfoldedName() { return unfoldedName; }
    boolean selected() { return selected; }
    String ownConversation() { return ownConversation; }
    String engineName() { return engineName; }

    synchronized List<String> notes() {
        return List.copyOf(notes);
    }

    synchronized void setThread(Thread thread) {
        this.thread = thread;
    }

    /** Stops the unfolding: interrupting the run's thread kills the engine (as ProcessRunner does for a cancelled run). */
    synchronized void stop() {
        stopRequested = true;
        if (thread != null) thread.interrupt();
    }

    private synchronized boolean stopRequested() {
        return stopRequested;
    }

    /** "with verifydtapn", or "with verifypn (partitioning: on, color fixpoint: on, symmetric variables: off)". */
    String how(boolean timed) {
        if (timed) return "with verifydtapn";
        return "with verifypn (partitioning: " + onOff(partitioning) + ", color fixpoint: " + onOff(colorFixpoint)
            + ", symmetric variables: " + onOff(symmetricVars) + ")";
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    /** "unfolded into intro-unfolded.tapn", "unfolding stopped", "unfolding failed". */
    String summary() {
        return switch (status) {
            case RUNNING -> "unfolding";
            case FINISHED -> "unfolded into " + unfoldedName;
            case STOPPED -> "unfolding stopped";
            case ERROR -> "unfolding failed";
        };
    }

    /** Unfolds the run's copy of the net and opens the result. On the run's thread. */
    void execute(VerificationRunner.Run run) {
        long start = System.currentTimeMillis();
        List<File> files = new ArrayList<>();
        try {
            unfold(run, files);
        } catch (Throwable t) {
            if (stopRequested()) {
                status = Status.STOPPED;
            } else {
                System.err.println("Agent unfolding run " + run.id() + " failed:");
                t.printStackTrace();
                fail("TAPAAL failed while unfolding (" + t + ").");
            }
        } finally {
            ProcessRunner engine;
            synchronized (this) {
                engine = engineProcess;
            }
            // a stopped engine may still be ending; its files go only once it has
            if (engine != null && !engine.killAndWait(ENGINE_EXIT_MILLIS)) {
                System.err.println("The engine of agent unfolding run " + run.id() + " did not exit; its files are removed when TAPAAL exits.");
                for (File f : files) {
                    if (f != null) f.deleteOnExit();
                }
                files.clear();
            }
            for (File f : files) {
                if (f != null && f.exists() && !f.delete()) f.deleteOnExit();
            }
            if (status == Status.RUNNING) status = stopRequested() ? Status.STOPPED : Status.ERROR;
            if (status == Status.ERROR && error == null) error = "TAPAAL could not unfold the net.";
            millis = System.currentTimeMillis() - start;
        }
    }

    private void fail(String message) {
        error = message;
        status = Status.ERROR;
    }

    private void unfold(VerificationRunner.Run run, List<File> files) throws Exception {
        LoadedModel copy;
        try {
            copy = VerificationRunner.loadCopy(run);
        } catch (Exception e) {
            System.err.println("Copying the net for an agent unfolding failed:");
            e.printStackTrace();
            fail("TAPAAL could not copy the net for unfolding (" + e.getMessage() + "). Ask the user to unfold it in TAPAAL.");
            return;
        }
        TimedArcPetriNetNetwork network = copy.network();
        TAPNLens lens = run.tabLens(); // the original tab's lens, as TAPAAL's Unfold net uses
        HashMap<TimedArcPetriNet, DataLayer> guiModels = new HashMap<>();
        for (Template t : copy.templates()) guiModels.put(t.model(), t.guiModel());

        VerificationRunner.AgentMessenger messenger = new VerificationRunner.AgentMessenger();
        ModelChecker engine = VerificationRunner.newEngine(lens.isTimed() ? ReductionOption.VerifyDTAPN : ReductionOption.VerifyPN, messenger);
        engineName = VerificationRunner.engineName(engine);
        String problem = VerificationRunner.locate(engine, messenger);
        if (stopRequested()) return;
        if (problem != null) {
            fail(problem);
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (!run.isFinished()) {
                AgentRunIndicator.running("unfolding " + run.netName(), "Unfolding " + run.netName() + " with " + engineName
                    + " into a new tab", () -> VerificationRunner.stop(run));
            }
        });

        TAPNComposer composer = new TAPNComposer(messenger, guiModels, lens, true, true);
        Tuple<TimedArcPetriNet, NameMapping> composed = composer.transformModel(network);
        File modelIn = temp(files, "agent-unfold-model-", lens.isTimed() ? ".xml" : ".tapn");
        File queryIn = temp(files, "agent-unfold-query-", ".xml");
        File modelOut = temp(files, "agent-unfold-model-out-", ".xml");
        File queryOut = temp(files, "agent-unfold-query-out-", ".xml");
        UnfoldNet.writeModel(composed.value1(), composer.getGuiModel(), network, lens, modelIn);
        List<TAPNQuery> queries = UnfoldNet.placeholderQueries(composed.value2(), lens);
        UnfoldNet.writeQueries(queries, lens, queryIn);
        VerificationOptions options = UnfoldNet.unfoldOptions(lens, network, modelOut, queryOut, queries.size(),
            partitioning, colorFixpoint, symmetricVars);

        ProcessRunner runner = new ProcessRunner(engine.getPath(),
            TabTransformer.createUnfoldArgumentString(modelIn.getAbsolutePath(), queryIn.getAbsolutePath(), options));
        synchronized (this) {
            if (stopRequested) return;
            engineProcess = runner;
        }
        runner.run(); // an interrupt (stop) kills the engine
        if (stopRequested()) return;
        if (runner.error() || runner.standardOutput() == null) {
            fail("The engine " + engineName + " could not be run to unfold the net." + messenger.drain()
                + " Ask the user to check it in " + VerificationRunner.ENGINE_SETTINGS + ".");
            return;
        }
        List<String> output = lines(runner.standardOutput());
        int size = UnfoldNet.readUnfoldedSize(output);
        if (size > Constants.MAX_NET_SIZE) {
            fail("The unfolded net is too large for TAPAAL to load (" + size + " places, transitions and arcs; TAPAAL loads "
                + "unfolded nets of at most " + Constants.MAX_NET_SIZE + "). Verify the colored net instead; the engines unfold it themselves.");
            return;
        }
        List<String> loadNotes = new ArrayList<>();
        LoadedModel loaded = modelOut.length() == 0 ? null
            : NameTransformer.collectingNotices(loadNotes, () -> UnfoldNet.loadUnfolded(modelOut, lens));
        if (loaded == null) {
            String errors = String.join(" ", lines(runner.errorOutput())).strip();
            if (errors.isEmpty()) errors = String.join(" ", output).strip();
            fail("The engine " + engineName + " did not unfold the net" + (errors.isEmpty() ? "." : ": " + excerpt(errors))
                + messenger.drain());
            return;
        }
        new ColorBindingParser().addBindings(loaded, String.join(System.lineSeparator(), output));
        synchronized (this) {
            notes.addAll(loadNotes);
        }
        open(run, loaded, lens);
    }

    /** Opens the unfolded net in a new tab on the EDT, unless the run was stopped first. Waits for it, uninterruptibly. */
    private void open(VerificationRunner.Run run, LoadedModel loaded, TAPNLens lens) {
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            try {
                // stop() runs on the EDT too, so the run is either stopped before the tab opens or finished with it
                if (stopRequested()) {
                    status = Status.STOPPED;
                    return;
                }
                openOnEdt(run, loaded, lens);
            } catch (Throwable t) {
                System.err.println("Opening the unfolded net of agent run " + run.id() + " failed:");
                t.printStackTrace();
                if (status != Status.FINISHED) fail("TAPAAL could not open the unfolded net (" + t.getMessage() + ").");
            } finally {
                done.countDown();
            }
        });
        boolean interrupted = false;
        while (done.getCount() > 0) {
            try {
                done.await();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void openOnEdt(VerificationRunner.Run run, LoadedModel loaded, TAPNLens lens) throws ToolException {
        PetriNetTab tab = new PetriNetTab(loaded.network(), loaded.templates(), loaded.queries(),
            new TAPNLens(lens.isTimed(), lens.isGame(), false, lens.isStochastic()));
        tab.setInitialName(run.netName().replaceFirst("(?i)\\.tapn$", "") + "-unfolded");
        String queries = PetriNetTab.checkQueriesQuietly(tab);
        tab.setNetChanged(true); // a new, unsaved net: closing it asks the user
        AgentTabs.add(tab); // closeTab lets the agent close it while it is untouched
        PetriNetTab before = null;
        try {
            before = workspace.selectedTab();
        } catch (ToolException noTab) {
            // no tab is open: the new one is selected
        }
        // before is the tab shown. The new tab is selected, as TAPAAL's Unfold net does ...
        // the chat conversation's net, while open: the new tab gets a conversation of its own
        PetriNetTab own;
        String key = conversation; // the conversation of no net makes the new tab its net
        try {
            own = OnEdt.inConversation(conversation, workspace::ownTab);
        } catch (ToolException conversationsNetClosed) {
            own = null; // it ends: the new tab is TAPAAL's, as for the terminal agent
            key = null;
        }
        OnEdt.inConversation(key, () -> {
            workspace.open(tab, false);
            return null;
        });
        // The tab is open: from here on the run has finished with it, and what fails only adds a note.
        unfolded = new WeakReference<>(tab);
        unfoldedName = tab.getTabTitle();
        selected = true;
        status = Status.FINISHED;
        synchronized (this) {
            if (!queries.isEmpty()) notes.add(queries);
        }
        try {
            if (before != null && before != run.tab() && workspace.allTabs().contains(before)) {
                workspace.select(before); // ... unless the user or agent has moved on to another tab
                selected = false;
            }
        } catch (Throwable t) {
            System.err.println("Keeping the selected tab after agent unfolding run " + run.id() + " failed:");
            t.printStackTrace();
            note("TAPAAL could not select the tab that was selected before (" + t.getMessage() + ").");
        }
        if (own != null) ownConversation = WorkspaceTools.ownConversation(tab, own, selected);
        try {
            // where TAPAAL would ask the user whether to lay the net out automatically (the engines usually give positions)
            if (tab.network().paintNet() && !tab.currentTemplate().getHasPositionalInfo()
                && tab.currentTemplate().guiModel().getPlaces().length + tab.currentTemplate().guiModel().getTransitions().length > 0) {
                note("The unfolded net has no layout; improveLayout can lay out its components.");
            }
        } catch (Throwable t) {
            System.err.println("Checking the layout of the unfolded net of agent run " + run.id() + " failed:");
            t.printStackTrace();
        }
    }

    private synchronized void note(String text) {
        notes.add(text);
    }

    private static File temp(List<File> files, String prefix, String suffix) throws IOException {
        File f = File.createTempFile(prefix, suffix);
        files.add(f);
        return f;
    }

    private static List<String> lines(BufferedReader reader) throws IOException {
        List<String> lines = new ArrayList<>();
        if (reader == null) return lines;
        String line;
        while ((line = reader.readLine()) != null) lines.add(line);
        return lines;
    }

    private static String excerpt(String text) {
        return text.length() > 600 ? text.substring(0, 600) + " ..." : text;
    }
}
