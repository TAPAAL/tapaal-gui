package net.tapaal.mcp.verify;

import dk.aau.cs.TCTL.LTLANode;
import dk.aau.cs.TCTL.LTLENode;
import dk.aau.cs.TCTL.TCTLAFNode;
import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.TCTLEGNode;
import dk.aau.cs.TCTL.TCTLTrueNode;
import dk.aau.cs.model.tapn.TAPNQuery;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.verification.BoundednessAnalysisResult;
import dk.aau.cs.verification.QueryResult;
import dk.aau.cs.verification.VerificationResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How a run's answer is worded, on made-up engine results: inconclusive exactly when TAPAAL's result dialog shows the
 * inconclusive or rerun icon (VerifyTAPNIconSelector). No engine is needed.
 */
class DescribeResultTest {
    /** 5 tokens in the net with 3 extra; the engine needed {@code used}. */
    private static String describe(TCTLAbstractProperty property, boolean satisfied, int used, String arguments) {
        BoundednessAnalysisResult bounds = new BoundednessAnalysisResult(5, used, 3);
        QueryResult q = new QueryResult(satisfied, bounds, new TAPNQuery(property, 3), false);
        VerificationResult<TAPNNetworkTrace> result = new VerificationResult<>(q, null, 10, arguments);
        return VerificationRunner.describe(result, null);
    }

    private static boolean inconclusive(String text) {
        return text.contains("inconclusive");
    }

    @Test
    void egAndAfAreInconclusiveWhenTheNetMayBeUnbounded() {
        TCTLAbstractProperty eg = new TCTLEGNode(new TCTLTrueNode());
        TCTLAbstractProperty af = new TCTLAFNode(new TCTLTrueNode());
        for (boolean satisfied : new boolean[]{true, false}) {
            assertTrue(inconclusive(describe(eg, satisfied, 6, "")), "EG " + satisfied + " unbounded");
            assertTrue(inconclusive(describe(af, satisfied, 6, "")), "AF " + satisfied + " unbounded");
        }
        assertEquals("satisfied", describe(eg, true, 5, ""));
        assertEquals("not satisfied", describe(af, false, 4, ""));
        assertEquals("satisfied for markings with at most 5 tokens (6 were needed): inconclusive; raise the extra tokens "
            + "and verify again", describe(eg, true, 6, ""));
    }

    @Test
    void ltlAAndEAreInconclusiveWhenTheBoundWasTooSmall() {
        TCTLAbstractProperty a = new LTLANode(new TCTLTrueNode());
        TCTLAbstractProperty e = new LTLENode(new TCTLTrueNode());
        // A satisfied (E not satisfied) holds only for the bound the engine used (-k 3) when it needed more tokens
        assertTrue(inconclusive(describe(a, true, 4, "-k 3")));
        assertTrue(inconclusive(describe(e, false, 4, "--k-bound 3")));
        assertEquals("satisfied", describe(a, true, 4, "-k 4"));
        assertEquals("satisfied", describe(a, true, 9, ""), "no bound");
        assertEquals("not satisfied", describe(a, false, 9, "-k 3"), "a counterexample is a counterexample");
        assertEquals("satisfied", describe(e, true, 9, "-k 3"), "a witness is a witness");
        assertEquals("not satisfied", describe(e, false, 3, "-k 3"));
    }

    @Test
    void aStochasticSimulationIsReportedAsSuch() {
        net.tapaal.gui.petrinet.verification.TAPNQuery query = new net.tapaal.gui.petrinet.verification.TAPNQuery("sim", 3,
            new TCTLEFNode(new TCTLTrueNode()), net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption.NONE,
            net.tapaal.gui.petrinet.verification.TAPNQuery.SearchOption.HEURISTIC, dk.aau.cs.translations.ReductionOption.VerifyDTAPN,
            false, false, false, false, net.tapaal.gui.petrinet.verification.TAPNQuery.HashTableSize.MB_16,
            net.tapaal.gui.petrinet.verification.TAPNQuery.ExtrapolationOption.AUTOMATIC, false);
        query.setCategory(net.tapaal.gui.petrinet.verification.TAPNQuery.QueryCategory.SMC);
        query.setVerificationType(net.tapaal.gui.petrinet.verification.TAPNQuery.VerificationType.SIMULATE);
        QueryResult q = new QueryResult(true, new BoundednessAnalysisResult(5, 5, 3), new TAPNQuery(new TCTLEFNode(new TCTLTrueNode()), 3), false);
        java.util.Map<String, TAPNNetworkTrace> runs = new java.util.LinkedHashMap<>();
        runs.put("T1", new dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace(-1));
        runs.put("T2", new dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace(-1));
        runs.put("T3", new dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace(-1));
        VerificationResult<TAPNNetworkTrace> three = new VerificationResult<>(q, runs, 10, new dk.aau.cs.verification.NullStats(), false, "", null, null);
        assertEquals("simulation finished (3 runs; the first run's trace is kept)", VerificationRunner.describe(three, query), "never \"satisfied\"");
        VerificationResult<TAPNNetworkTrace> one = new VerificationResult<>(q, new dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace(-1), 10, "");
        assertEquals("simulation finished (1 run)", VerificationRunner.describe(one, query));
    }

    @Test
    void efAndAgAsBefore() {
        TCTLAbstractProperty ef = new TCTLEFNode(new TCTLTrueNode());
        TCTLAbstractProperty ag = new TCTLAGNode(new TCTLTrueNode());
        assertEquals("satisfied", describe(ef, true, 9, ""));
        assertTrue(inconclusive(describe(ef, false, 9, "")));
        assertEquals("not satisfied", describe(ef, false, 5, ""));
        assertTrue(inconclusive(describe(ag, true, 9, "")));
        assertEquals("not satisfied", describe(ag, false, 9, ""));
        assertTrue(inconclusive(describe(ag, false, 9, "-k 3")), "AG violated only beyond the bound used");
    }

    /** A CTL query of verifypn with trace option {@code trace}. */
    private static net.tapaal.gui.petrinet.verification.TAPNQuery traced(TCTLAbstractProperty property,
                                                                         net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption trace) {
        return new net.tapaal.gui.petrinet.verification.TAPNQuery("q", 3, property, trace,
            net.tapaal.gui.petrinet.verification.TAPNQuery.SearchOption.HEURISTIC, dk.aau.cs.translations.ReductionOption.VerifyPN,
            false, false, false, false, net.tapaal.gui.petrinet.verification.TAPNQuery.HashTableSize.MB_16,
            net.tapaal.gui.petrinet.verification.TAPNQuery.ExtrapolationOption.AUTOMATIC, false);
    }

    private static boolean expected(TCTLAbstractProperty property, boolean satisfied, net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption trace) {
        QueryResult q = new QueryResult(satisfied, new BoundednessAnalysisResult(5, 5, 3), new TAPNQuery(property, 3), false);
        return VerificationRunner.traceExpected(new VerificationResult<>(q, null, 10, ""), traced(property, trace));
    }

    @Test
    void aMissingWitnessOrCounterexampleIsReportedAsTapaalDoes() {
        var some = net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption.SOME;
        var none = net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption.NONE;
        TCTLAbstractProperty ef = new TCTLEFNode(new TCTLTrueNode());
        TCTLAbstractProperty ag = new TCTLAGNode(new TCTLTrueNode());
        assertTrue(expected(ef, true, some), "a satisfied EF has a witness");
        assertTrue(expected(ag, false, some), "a violated AG has a counterexample");
        assertTrue(expected(new LTLANode(new TCTLTrueNode()), false, some));
        assertTrue(expected(new LTLENode(new TCTLTrueNode()), true, some));
        assertTrue(!expected(ef, false, some) && !expected(ag, true, some), "no witness, no counterexample");
        assertTrue(!expected(ef, true, none), "no trace asked for");
        // verifypn stops writing a trace with an error on stderr, after the answer
        String note = VerificationRunner.missingTrace("FORMULA check1 TRUE\n\nTrace:\n<trace>\n\t<marking>\nERROR: _namedSortTypes is missing color type: 'Dec'\n");
        assertEquals("; a trace exists but could not be generated by the engine (it stopped writing the trace with the error: "
            + "_namedSortTypes is missing color type: 'Dec'); TAPAAL shows the user the same", note);
        assertEquals("; a trace exists but could not be generated by the engine; TAPAAL shows the user the same",
            VerificationRunner.missingTrace("FORMULA q TRUE\n"));
    }
}
