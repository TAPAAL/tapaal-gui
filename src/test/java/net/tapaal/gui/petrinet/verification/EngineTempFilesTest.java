package net.tapaal.gui.petrinet.verification;

import dk.aau.cs.Messenger;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.simulation.TimedArcPetriNetTrace;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.NameMapping;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerificationOptions;
import dk.aau.cs.verification.VerificationResult;
import dk.aau.cs.verification.VerifyTAPN.ExportedVerifyTAPNModel;
import dk.aau.cs.verification.VerifyTAPN.TestEngines;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import net.tapaal.gui.petrinet.TAPNLens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import pipe.gui.FileFinder;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A verification deletes the model and query files it wrote for the engine (named verifyta*) when the engine is
 * done. Before, every verification left both in the temp folder. The engine here is /bin/echo, so the run ends at
 * once with no answer; the files must be gone all the same.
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

    /** VerifyDTAPN that records the model and query files it hands the engine. */
    private static final class RecordingVerifyDTAPN extends VerifyDTAPN {
        String modelFile;
        String queryFile;

        RecordingVerifyDTAPN() {
            super(new FileFinder(), SILENT);
        }

        @Override
        protected VerificationResult<TimedArcPetriNetTrace> verify(VerificationOptions options, Tuple<TimedArcPetriNet, NameMapping> model, ExportedVerifyTAPNModel exportedModel, dk.aau.cs.model.tapn.TAPNQuery query, TAPNQuery dataLayerQuery, TAPNLens lens) {
            modelFile = exportedModel.modelFile();
            queryFile = exportedModel.queryFile();
            assertTrue(new File(modelFile).exists() && new File(queryFile).exists(), "the files exist while the engine runs");
            return super.verify(options, model, exportedModel, query, dataLayerQuery, lens);
        }
    }

    @Test
    void aVerificationLeavesNoEngineFilesBehind() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery query = tab.queries().iterator().next();
        Verifier.createTempFile(); // as a verification run does first

        String before = TestEngines.setVerifyDTAPNPath("/bin/echo");
        try {
            RecordingVerifyDTAPN verifier = new RecordingVerifyDTAPN();
            TestTabs.runOnEdt(() -> {
                TAPNComposer composer = new TAPNComposer(SILENT, tab.getGuiModels(), tab.getLens(), false, true);
                Tuple<TimedArcPetriNet, NameMapping> model = composer.transformModel(tab.network());
                dk.aau.cs.model.tapn.TAPNQuery modelQuery = new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty().copy(), query.getCapacity());
                assertNotNull(verifier.verify(Verifier.getVerificationOptions(query, false), model, modelQuery, composer.getGuiModel(), query, tab.getLens()), "echo answered");
            });

            assertNotNull(verifier.modelFile, "the engine was given a model file");
            assertFalse(new File(verifier.modelFile).exists(), "the model file is deleted: " + verifier.modelFile);
            assertFalse(new File(verifier.queryFile).exists(), "the query file is deleted: " + verifier.queryFile);
        } finally {
            TestEngines.setVerifyDTAPNPath(before);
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

        String before = TestEngines.setVerifyDTAPNPath("/bin/echo");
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
            TestEngines.setVerifyDTAPNPath(before);
        }
    }
}
