package net.tapaal.gui.petrinet.verification;

import dk.aau.cs.Messenger;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.NameMapping;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerificationOptions;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import pipe.gui.FileFinder;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A verification deletes the model and query files it wrote for the engine (named verifyta*) when the engine is
 * done. Before, every verification left both in the temp folder. The engine here is /bin/echo, which prints its
 * arguments, so the run ends at once with no answer; the files must be gone all the same.
 */
@DisabledOnOs(OS.WINDOWS)
class EngineTempFilesTest {

    private static final Messenger SILENT = new Messenger() {
        public void displayInfoMessage(String message) {}
        public void displayInfoMessage(String message, String title) {}
        public void displayErrorMessage(String message) {}
        public void displayErrorMessage(String message, String title) {}
        public void displayWrappedErrorMessage(String message, String title) {}
    };

    private static Set<String> engineFiles() {
        String[] names = new File(System.getProperty("java.io.tmpdir")).list((d, n) -> n.startsWith("verifyta"));
        return new TreeSet<>(Arrays.asList(names == null ? new String[0] : names));
    }

    @Test
    void aVerificationLeavesNoEngineFilesBehind() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery query = tab.queries().iterator().next();
        Verifier.createTempFile(); // as a verification run does first

        Field path = VerifyDTAPN.class.getDeclaredField("verifydtapnpath");
        path.setAccessible(true);
        Object before = path.get(null);
        path.set(null, "/bin/echo");
        try {
            Set<String> filesBefore = engineFiles();
            String[] passedFiles = TestTabs.onEdt(() -> {
                TAPNComposer composer = new TAPNComposer(SILENT, tab.getGuiModels(), tab.getLens(), false, true);
                Tuple<TimedArcPetriNet, NameMapping> model = composer.transformModel(tab.network());
                dk.aau.cs.model.tapn.TAPNQuery modelQuery = new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty().copy(), query.getCapacity());
                var result = new VerifyDTAPN(new FileFinder(), SILENT).verify(Verifier.getVerificationOptions(query, false), model, modelQuery, composer.getGuiModel(), query, tab.getLens());
                assertNotNull(result, "echo answered");
                // echo prints the arguments: the last two are the model and query files
                String[] words = result.errorMessage().trim().split("\\s+");
                return new String[] { words[words.length - 2], words[words.length - 1] };
            });

            assertTrue(passedFiles[0].contains("verifyta") && passedFiles[1].contains("verifyta"), Arrays.toString(passedFiles));
            assertFalse(new File(passedFiles[0]).exists(), "the model file is deleted: " + passedFiles[0]);
            assertFalse(new File(passedFiles[1]).exists(), "the query file is deleted: " + passedFiles[1]);
            assertEquals(filesBefore, engineFiles(), "no new engine files in the temp folder");
        } finally {
            path.set(null, before);
        }
    }

    /**
     * With unfolding (a trace of a colored net), the engine is also given files for the unfolded net and queries;
     * those are deleted too when the verification ends.
     */
    @Test
    void aVerificationWithUnfoldingLeavesNoUnfoldedFilesBehind() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery query = tab.queries().iterator().next().copy();
        query.setTraceOption(TAPNQuery.TraceOption.SOME);
        query.setTraceInOriginalNet(false); // the trace is read from the unfolded net
        Verifier.createTempFile();

        Field path = VerifyDTAPN.class.getDeclaredField("verifydtapnpath");
        path.setAccessible(true);
        Object before = path.get(null);
        path.set(null, "/bin/echo");
        try {
            String[] unfoldedFiles = TestTabs.onEdt(() -> {
                VerificationOptions options = Verifier.getVerificationOptions(query, true);
                String[] files = { options.unfoldedModelPath(), options.unfoldedQueriesPath() };
                assertNotNull(files[0], "the options name an unfolded net file");
                assertTrue(new File(files[0]).exists() && new File(files[1]).exists(), "the unfolded files exist before the run");

                TAPNComposer composer = new TAPNComposer(SILENT, tab.getGuiModels(), tab.getLens(), false, true);
                Tuple<TimedArcPetriNet, NameMapping> model = composer.transformModel(tab.network());
                var modelQuery = new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty().copy(), query.getCapacity());
                assertNotNull(new VerifyDTAPN(new FileFinder(), SILENT).verify(options, model, modelQuery, composer.getGuiModel(), query, tab.getLens()), "echo answered");
                return files;
            });

            assertFalse(new File(unfoldedFiles[0]).exists(), "the unfolded net file is deleted: " + unfoldedFiles[0]);
            assertFalse(new File(unfoldedFiles[1]).exists(), "the unfolded queries file is deleted: " + unfoldedFiles[1]);
        } finally {
            path.set(null, before);
        }
    }
}
