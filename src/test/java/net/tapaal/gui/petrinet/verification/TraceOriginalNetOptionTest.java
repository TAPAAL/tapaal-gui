package net.tapaal.gui.petrinet.verification;

import dk.aau.cs.translations.ReductionOption;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** verifydtapn gets --trace-original-net for colored nets only, as verifypn does. */
class TraceOriginalNetOptionTest {

    @Test
    void anUncoloredNetVerifiedWithATraceGetsNoTraceOriginalNet() throws Exception {
        PetriNetTab tab = TestTabs.load("workflow-complaint.tapn");
        TAPNQuery query = tab.queries().iterator().next();
        assertEquals(ReductionOption.VerifyDTAPN, query.getReductionOption());
        query.setTraceOption(TAPNQuery.TraceOption.SOME);
        assertTrue(query.traceInOriginalNet(), "the default");
        Verifier.createTempFile(); // as a verification run does first

        assertFalse(Verifier.getVerificationOptions(query, false).toString().contains("--trace-original-net"));
        assertTrue(Verifier.getVerificationOptions(query, true).toString().contains("--trace-original-net"));
    }
}
