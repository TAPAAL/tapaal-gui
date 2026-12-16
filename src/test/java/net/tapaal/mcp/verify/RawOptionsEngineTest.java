package net.tapaal.mcp.verify;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.ModelChecker;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.edit.TestTabs;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A colored net verified with engine options the user wrote in the query dialog, with a trace. */
@Tag("engine")
class RawOptionsEngineTest {
    @ParameterizedTest
    @CsvSource({"referendum-colored.tapn, VerifyPN", "referendum-timed-colored.tapn, VerifyDTAPN", "referendum-timed-colored.tapn, VerifyTAPN"})
    void theTraceNeedsTheUnfoldedNetTheAnswerDoesNot(String example, ReductionOption engine) throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load(example);
        TAPNQuery query = tab.queries().iterator().next();
        String component = tab.network().allTemplates().get(0).name();
        query.setProperty(TAPAALQueryParser.parse("EF " + component + ".voted_no = 1"));
        query.setCapacity(20); // a token per voter
        query.setReductionOption(engine);
        query.setTraceOption(TAPNQuery.TraceOption.SOME);
        query.setUseOverApproximation(false);
        query.setTraceInOriginalNet(false);
        // what the dialog writes in its text field
        String text = Verifier.getVerificationOptions(query, true, "").toString();
        assertTrue(text.contains("--write-unfolded-net"), text);

        assertNotNull(verify(tab, query, text).getTrace(), "the trace is read on the unfolded net");
        String onlyNet = text.replaceAll("--write-unfolded-queries \\S+", "");
        assertFalse(verify(tab, query, onlyNet).error());
        String neither = onlyNet.replaceAll("--write-unfolded-net \\S+", "");
        assertNull(verify(tab, query, neither).getTrace());
    }

    private static dk.aau.cs.verification.VerificationResult<dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace> verify(PetriNetTab tab, TAPNQuery query, String text)
            throws Exception {
        query.setRawVerification(true);
        query.setRawVerificationPrompt(text);
        ModelChecker checker = Verifier.getModelChecker(query);
        assertTrue(checker.setup());
        AgentVerificationWorker worker = new AgentVerificationWorker(checker, new VerificationRunner.AgentMessenger(), tab.getGuiModels(), "", new ArrayList<>());
        TestTabs.runOnEdt(() -> worker.execute(Verifier.getVerificationOptions(query, true, ""), tab.network(),
            new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty(), query.getCapacity()), query, tab.getLens()));
        var result = worker.result.get(60, TimeUnit.SECONDS);
        assertFalse(result.error(), text + "\n" + result.errorMessage());
        assertTrue(result.getQueryResult().isQuerySatisfied(), text + "\n" + result.getRawOutput());
        return result;
    }
}
