package pipe.gui.petrinet;

import javax.swing.SwingUtilities;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Real {@link PetriNetTab}s for tests: loads nets into tabs and runs code on the EDT, where the GUI
 * model is edited.
 */
public final class TestTabs {
    private TestTabs() {}

    /** Loads {@code src/main/resources/Example nets/<exampleName>} into a new tab, on the EDT. */
    public static PetriNetTab load(String exampleName) throws Exception {
        File file = new File("src/main/resources/Example nets/" + exampleName);
        return onEdt(() -> PetriNetTab.createNewTabFromFile(file));
    }

    /** Loads the net in {@code xml} (a .tapn document) into a new tab named {@code name}, on the EDT. */
    public static PetriNetTab fromXml(String xml, String name) throws Exception {
        return onEdt(() -> PetriNetTab.createNewTabFromInputStream(
            new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), name, false));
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

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
