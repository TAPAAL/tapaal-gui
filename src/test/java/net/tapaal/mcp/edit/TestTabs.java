package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import javax.swing.SwingUtilities;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Real {@link PetriNetTab}s for headless tests: loads the shipped example nets and runs code on the EDT,
 * where the GUI model is edited.
 */
public final class TestTabs {
    private TestTabs() {}

    /** Loads {@code src/main/resources/Example nets/<exampleName>} into a new tab, on the EDT. */
    public static PetriNetTab load(String exampleName) throws Exception {
        File file = new File("src/main/resources/Example nets/" + exampleName);
        return onEdt(() -> PetriNetTab.createNewTabFromFile(file));
    }

    /** A workspace whose selected tab is {@code tab}, for running tools on it. */
    public static Workspace workspace(PetriNetTab tab) {
        return new Workspace() {
            @Override
            public NetDocument selected() {
                return NetDocument.fromTab(tab);
            }

            @Override
            public PetriNetTab selectedTab() {
                return tab;
            }

            @Override
            public IdSource ids(NetDocument doc) {
                return IdSource.forNetwork(doc.network());
            }

            @Override
            public EditorContext context() {
                Template shown = tab.currentTemplate();
                return new EditorContext(List.of(tab.getTabTitle()), 0, selected(), shown == null ? null : shown.model(), List.of());
            }
        };
    }

    /** Runs {@code task} on the EDT and returns its result; an exception it throws is rethrown here. */
    public static <T> T onEdt(Callable<T> task) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            return task.call();
        }
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    result.set(task.call());
                } catch (Exception e) {
                    failure.set(e);
                }
            });
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Error) {
                throw (Error) e.getCause();
            }
            throw e;
        }
        if (failure.get() != null) {
            throw failure.get();
        }
        return result.get();
    }

    /** Runs {@code task} on the EDT; an exception it throws is rethrown here. */
    public static void runOnEdt(ThrowingRunnable task) throws Exception {
        onEdt(() -> {
            task.run();
            return null;
        });
    }

    /**
     * A text snapshot of what an edit can change: per component its places, transitions, arcs and number of drawn
     * objects, then the shared places/transitions, constants and queries. Lines are sorted, as undo may put an element
     * back at another position in its list. Two snapshots are equal when undo restored the model.
     */
    public static String snapshot(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        TimedArcPetriNetNetwork network = tab.network();
        for (Template template : tab.allTemplates()) {
            TimedArcPetriNet net = template.model();
            String c = net.name() + ": ";
            for (TimedPlace p : net.places()) {
                lines.add(c + "place " + p.name() + (p.isShared() ? " shared" : "") + " tokens=" + p.numberOfTokens() + " inv=" + p.invariant());
            }
            for (TimedTransition t : net.transitions()) {
                lines.add(c + "transition " + t.name() + (t.isShared() ? " shared" : "") + (t.isUrgent() ? " urgent" : ""));
            }
            for (TimedInputArc a : net.inputArcs()) {
                lines.add(c + "input " + a.source().name() + "->" + a.destination().name() + " " + a.interval() + " w=" + a.getWeight());
            }
            for (TimedOutputArc a : net.outputArcs()) {
                lines.add(c + "output " + a.source().name() + "->" + a.destination().name() + " w=" + a.getWeight());
            }
            for (TimedInhibitorArc a : net.inhibitorArcs()) {
                lines.add(c + "inhibitor " + a.source().name() + "->" + a.destination().name());
            }
            for (TransportArc a : net.transportArcs()) {
                lines.add(c + "transport " + a.source().name() + "->" + a.transition().name() + "->" + a.destination().name() + " " + a.interval());
            }
            int drawn = 0;
            for (PetriNetObject ignored : template.guiModel().getPetriNetObjects()) {
                drawn++;
            }
            lines.add(c + "drawn objects=" + drawn);
        }
        network.sharedPlaces().forEach(p -> lines.add("shared place " + p.name()));
        network.sharedTransitions().forEach(t -> lines.add("shared transition " + t.name()));
        network.constants().forEach(k -> lines.add("constant " + k));
        for (TAPNQuery q : tab.queries()) {
            lines.add("query " + q.getName() + ": " + q.getProperty());
        }
        Collections.sort(lines);
        return String.join("\n", lines);
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
