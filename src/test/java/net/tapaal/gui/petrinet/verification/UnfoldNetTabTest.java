package net.tapaal.gui.petrinet.verification;

import dk.aau.cs.Messenger;
import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.ModelLoader;
import dk.aau.cs.verification.VerifyTAPN.VerifyPN;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import pipe.gui.FileFinder;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import javax.swing.SwingUtilities;
import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The GUI's unfolding builds and opens the unfolded net's tab on the event thread, after the work in the
 * background is done, and opens nothing when it was cancelled. Before, a plain thread opened the tab while
 * the worker spun waiting for it, and Cancel stopped that thread with Thread.stop (which throws on Java 20+).
 */
class UnfoldNetTabTest {

    private static final Messenger SILENT = new Messenger() {
        public void displayInfoMessage(String message) {}
        public void displayInfoMessage(String message, String title) {}
        public void displayErrorMessage(String message) {}
        public void displayErrorMessage(String message, String title) {}
        public void displayWrappedErrorMessage(String message, String title) {}
    };

    /** An UnfoldNet whose tab is recorded instead of shown in the main window. */
    private static class RecordingUnfold extends UnfoldNet {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<PetriNetTab> opened = new AtomicReference<>();
        final AtomicBoolean openedOnEdt = new AtomicBoolean();
        final LoadedModel fakeResult;

        RecordingUnfold(PetriNetTab oldTab, LoadedModel fakeResult) {
            super(new VerifyPN(new FileFinder(), SILENT), SILENT, oldTab.getGuiModels(), true, true, false);
            this.fakeResult = fakeResult;
        }

        @Override
        protected String doInBackground() throws Exception {
            if (fakeResult == null) {
                return super.doInBackground();
            }
            assertFalse(SwingUtilities.isEventDispatchThread());
            unfoldedModel = fakeResult;
            return null;
        }

        @Override
        void openUnfoldedTab(PetriNetTab tab) {
            openedOnEdt.set(SwingUtilities.isEventDispatchThread());
            opened.set(tab);
        }

        final AtomicReference<Throwable> doneFailed = new AtomicReference<>();

        @Override
        protected void done() {
            try {
                super.done();
            } catch (Throwable t) {
                doneFailed.set(t);
            } finally {
                done.countDown();
            }
        }
    }

    private static LoadedModel loadExample(String name) throws Exception {
        return TestTabs.onEdt(() -> new ModelLoader().load(new File("src/main/resources/Example nets/" + name)));
    }

    @Test
    void theUnfoldedTabIsBuiltAndOpenedOnTheEventThread() throws Exception {
        PetriNetTab oldTab = TestTabs.load("referendum-colored.tapn");
        RecordingUnfold unfold = new RecordingUnfold(oldTab, loadExample("referendum-colored.tapn"));
        unfold.execute(oldTab.network(), oldTab);

        assertTrue(unfold.done.await(30, TimeUnit.SECONDS), "the unfolding finished");
        assertNull(unfold.doneFailed.get(), () -> "done() threw " + unfold.doneFailed.get());
        assertNotNull(unfold.opened.get(), "the unfolded net's tab was opened");
        assertTrue(unfold.openedOnEdt.get(), "the tab was opened on the event thread");
        assertTrue(unfold.opened.get().getTabTitle().contains("-unfolded"), unfold.opened.get().getTabTitle());
    }

    @Test
    void aCancelledUnfoldingOpensNoTab() throws Exception {
        PetriNetTab oldTab = TestTabs.load("referendum-colored.tapn");
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        LoadedModel result = loadExample("referendum-colored.tapn");
        RecordingUnfold unfold = new RecordingUnfold(oldTab, result) {
            @Override
            protected String doInBackground() throws Exception {
                started.countDown();
                release.await(30, TimeUnit.SECONDS);
                unfoldedModel = result;
                return null;
            }
        };
        unfold.execute(oldTab.network(), oldTab);
        assertTrue(started.await(30, TimeUnit.SECONDS));
        assertTrue(unfold.cancel(true));
        release.countDown();

        assertTrue(unfold.done.await(30, TimeUnit.SECONDS), "the unfolding finished");
        assertNull(unfold.doneFailed.get(), () -> "done() threw " + unfold.doneFailed.get());
        assertNull(unfold.opened.get(), "a cancelled unfolding opens no tab");
    }

    private static Set<String> unfoldFiles() {
        String[] names = new File(System.getProperty("java.io.tmpdir")).list((d, n) ->
            n.startsWith("modelInUnfold") || n.startsWith("queryInUnfold") || n.startsWith("modelOut") || n.startsWith("queryOut"));
        return new TreeSet<>(Arrays.asList(names == null ? new String[0] : names));
    }

    /** The unfolding's own files (the net and query given to the engine, and the engine's output) are deleted when it ends. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void anUnfoldingLeavesNoFilesBehind() throws Exception {
        Field path = VerifyPN.class.getDeclaredField("verifypnpath");
        path.setAccessible(true);
        Object before = path.get(null);
        path.set(null, "/bin/echo"); // prints its arguments: no net comes out, so the unfolding fails
        try {
            PetriNetTab oldTab = TestTabs.load("referendum-colored.tapn");
            Set<String> filesBefore = unfoldFiles();
            AtomicReference<String> shown = new AtomicReference<>();
            RecordingUnfold unfold = new RecordingUnfold(oldTab, null) {
                @Override
                void showErrorMessage(String error) {
                    shown.set(error);
                }
            };
            unfold.execute(oldTab.network(), oldTab);

            assertTrue(unfold.done.await(30, TimeUnit.SECONDS), "the unfolding finished");
            assertNull(unfold.doneFailed.get(), () -> "done() threw " + unfold.doneFailed.get());
            assertNull(unfold.opened.get(), "no tab without an unfolded net");
            assertEquals(filesBefore, unfoldFiles(), "no unfolding files left in the temp folder");
        } finally {
            path.set(null, before);
        }
    }

    @Test
    void aFailureBuildingTheTabIsShownAsAnUnfoldingError() throws Exception {
        PetriNetTab oldTab = TestTabs.load("referendum-colored.tapn");
        AtomicReference<String> shown = new AtomicReference<>();
        RecordingUnfold unfold = new RecordingUnfold(oldTab, loadExample("referendum-colored.tapn")) {
            @Override
            PetriNetTab createUnfoldedTab(LoadedModel loadedModel) {
                throw new IllegalStateException("cannot build the tab");
            }

            @Override
            void showErrorMessage(String error) {
                shown.set(error);
            }
        };
        unfold.execute(oldTab.network(), oldTab);

        assertTrue(unfold.done.await(30, TimeUnit.SECONDS), "the unfolding finished");
        assertNull(unfold.doneFailed.get(), () -> "done() threw " + unfold.doneFailed.get());
        assertNull(unfold.opened.get(), "no tab was opened");
        assertEquals("cannot build the tab", shown.get(), "the failure was shown to the user");
    }

    /**
     * With the real verifypn (system property tapaal.test.engineDir: a folder holding verifypn-*), the whole
     * unfolding of a colored example ends with its tab, opened on the event thread with every place unfolded.
     */
    @Test
    void unfoldingWithVerifypnOpensTheUnfoldedNetOnTheEventThread() throws Exception {
        String dir = System.getProperty("tapaal.test.engineDir");
        assumeTrue(dir != null, "no engine folder given (tapaal.test.engineDir)");
        File[] engines = new File(dir).listFiles((d, n) -> n.startsWith("verifypn"));
        assumeTrue(engines != null && engines.length > 0, "no verifypn in " + dir);

        Field path = VerifyPN.class.getDeclaredField("verifypnpath");
        path.setAccessible(true);
        Object before = path.get(null);
        path.set(null, engines[0].getAbsolutePath());
        try {
            PetriNetTab oldTab = TestTabs.load("referendum-colored.tapn");
            RecordingUnfold unfold = new RecordingUnfold(oldTab, null);
            unfold.execute(oldTab.network(), oldTab);

            assertTrue(unfold.done.await(60, TimeUnit.SECONDS), "the unfolding finished");
            PetriNetTab tab = unfold.opened.get();
            assertNotNull(tab, "the unfolded net's tab was opened");
            assertTrue(unfold.openedOnEdt.get(), "the tab was opened on the event thread");
            assertNull(unfold.doneFailed.get(), () -> "done() threw " + unfold.doneFailed.get());
            assertFalse(tab.getLens().isColored(), "the unfolded net is not colored");
            int places = TestTabs.onEdt(() -> tab.network().allTemplates().stream().mapToInt(t -> t.places().size()).sum());
            assertTrue(places > 0, "the unfolded net has places");
        } finally {
            path.set(null, before);
        }
    }
}
