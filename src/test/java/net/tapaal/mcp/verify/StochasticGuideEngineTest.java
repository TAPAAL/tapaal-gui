package net.tapaal.mcp.verify;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How a stochastic net runs, as the stochastic guide's section 2 says, checked with verifydtapn's SMC on nets built
 * with editNet in their own component of the stochastic example net (its own component made inactive): a delay starts
 * when the arc interval opens, transitions race, a transition fires one at a time and forgets its delay when disabled,
 * weights break ties, an invariant stops a run instead of forcing a firing, the default distribution is constant 1,
 * and a hypothesis test answers satisfied or not satisfied. Every estimate runs with a seed and without parallel runs.
 */
@Tag("engine")
class StochasticGuideEngineTest {
    private PetriNetTab tab;
    private final Map<String, Tool> verifying = new HashMap<>();

    @SuppressWarnings("unchecked")
    private String call(String tool, String json) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(json);
        return TestTabs.onEdt(() -> {
            var result = ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call(args);
            assertFalse(result.isError(), result.text());
            return result.text();
        });
    }

    /** The stochastic example net with its own component inactive and an empty component S. */
    private void openEmptyStochastic() throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load("stochastic-consumer-producer.tapn");
        var workspace = TestTabs.workspace(tab);
        verifying.clear();
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) verifying.put(t.name(), t);
        call("editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"TAPN1\", \"active\": false},"
            + "{\"op\": \"addComponent\", \"name\": \"S\"}]}");
    }

    /** Adds the SMC query {@code text} as {@code name} with the given options, a seed and no parallel runs. */
    private void query(String name, String text, String options) throws Exception {
        call("editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"" + name + "\", \"text\": \"" + text + "\"}]}");
        call("setQueryOptions", "{\"query\": \"" + name + "\", \"options\": {\"smc.seed\": \"7\", \"smc.parallel\": \"off\""
            + (options.isEmpty() ? "" : ", " + options) + "}}");
    }

    /** The results of verifying {@code queries}, once the run has finished. */
    @SuppressWarnings("unchecked")
    private String verify(String... queries) throws Exception {
        String list = String.join("\", \"", queries);
        String text = verifying.get("verifyQueries").handler().call((Map<String, Object>) Json.parse("{\"queries\": [\"" + list + "\"]}")).text();
        var run = java.util.regex.Pattern.compile("Run (r\\d+):").matcher(text);
        assertTrue(run.find(), text);
        String id = run.group(1);
        while (text.contains("still running")) {
            text = verifying.get("getVerificationResults").handler().call(Map.of("runId", id, "waitSeconds", (long) VerifyingTools.MAX_WAIT_SECONDS)).text();
        }
        return text;
    }

    /** The estimate verifyQueries gives for query {@code name}. */
    private static double probability(String results, String name) {
        var m = java.util.regex.Pattern.compile("\"" + name + "\": probability ([0-9.eE-]+) ± ").matcher(results);
        assertTrue(m.find(), "no estimate for " + name + ": " + results);
        return Double.parseDouble(m.group(1));
    }

    private static void assertAbout(double expected, double actual, String what) {
        assertEquals(expected, actual, 0.06, what);
    }

    /** P with {@code tokens} tokens (and invariant), transition T taking it through an arc with {@code interval} into Out. */
    private void oneTransition(int tokens, String invariant, String interval, String transition) throws Exception {
        call("editNet", "{\"operations\": ["
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"P\", \"tokens\": " + tokens
            + (invariant.isEmpty() ? "" : ", \"invariant\": \"" + invariant + "\"") + "},"
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"Out\"},"
            + "{\"op\": \"addTransition\", \"component\": \"S\", \"name\": \"T\"" + transition + "},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.P\", \"to\": \"S.T\", \"interval\": \"" + interval + "\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.T\", \"to\": \"S.Out\"}]}");
    }

    /** Transitions A and B race for the token in P, putting it into A or B. */
    private void race(String a, String b) throws Exception {
        call("editNet", "{\"operations\": ["
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"P\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"InA\"},"
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"InB\"},"
            + "{\"op\": \"addTransition\", \"component\": \"S\", \"name\": \"A\"" + a + "},"
            + "{\"op\": \"addTransition\", \"component\": \"S\", \"name\": \"B\"" + b + "},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.P\", \"to\": \"S.A\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.P\", \"to\": \"S.B\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.A\", \"to\": \"S.InA\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.B\", \"to\": \"S.InB\"}]}");
    }

    private static String constant(double value) {
        return ", \"distribution\": {\"type\": \"constant\", \"parameters\": {\"value\": " + value + "}}";
    }

    private static String exponential(double rate) {
        return ", \"distribution\": {\"type\": \"exponential\", \"parameters\": {\"rate\": " + rate + "}}";
    }

    @Test
    void aDelayStartsWhenTheArcIntervalOpensAndATooLongOneNeverEnds() throws Exception {
        openEmptyStochastic();
        oneTransition(1, "", "[5,10]", constant(2));
        query("by6", "F S.Out = 1", "\"smc.timeBound\": 6");
        query("by8", "F S.Out = 1", "\"smc.timeBound\": 8");
        String results = verify("by6", "by8");
        assertEquals(0, probability(results, "by6"), 1e-9, "[5,10] and constant 2: not yet at 6");
        assertEquals(1, probability(results, "by8"), 1e-9, "[5,10] and constant 2: fired at 7");

        openEmptyStochastic();
        oneTransition(1, "", "[5,10]", constant(7));
        query("never", "F S.Out = 1", "\"smc.timeBound\": 100");
        assertEquals(0, probability(verify("never"), "never"), 1e-9, "5 + 7 is past 10: the token is too old");
    }

    @Test
    void transitionsRaceAndWeightsOnlyBreakTies() throws Exception {
        openEmptyStochastic();
        race(exponential(1), exponential(3));
        query("b", "F S.InB = 1", "\"smc.timeBound\": 100");
        assertAbout(0.75, probability(verify("b"), "b"), "rates 1 and 3: B wins 3 times in 4");

        openEmptyStochastic();
        race(constant(1) + ", \"weight\": 1", constant(1) + ", \"weight\": 3");
        query("b", "F S.InB = 1", "\"smc.timeBound\": 100");
        assertAbout(0.75, probability(verify("b"), "b"), "a tie, weights 1 and 3");

        openEmptyStochastic();
        race(constant(1) + ", \"weight\": 100", constant(1) + ", \"weight\": \"inf\"");
        query("b", "F S.InB = 1", "\"smc.timeBound\": 100");
        assertEquals(1, probability(verify("b"), "b"), 1e-9, "inf wins every tie");

        openEmptyStochastic();
        race(constant(0) + ", \"weight\": 1", constant(1) + ", \"weight\": \"inf\"");
        query("a", "F S.InA = 1", "\"smc.timeBound\": 100");
        assertEquals(1, probability(verify("a"), "a"), 1e-9, "the transition due first fires, whatever the weights");
    }

    @Test
    void aTransitionFiresOneAtATime() throws Exception {
        openEmptyStochastic();
        oneTransition(3, "", "[0,inf)", constant(1));
        query("twoBy1", "F S.Out >= 2", "\"smc.timeBound\": 1");
        query("threeBy3", "F S.Out = 3", "\"smc.timeBound\": 3");
        String results = verify("twoBy1", "threeBy3");
        assertEquals(0, probability(results, "twoBy1"), 1e-9, "not three at once at time 1");
        assertEquals(1, probability(results, "threeBy3"), 1e-9, "at 1, 2 and 3");
    }

    @Test
    void aDisabledTransitionForgetsItsDelay() throws Exception {
        openEmptyStochastic();
        // T needs 1.5 time units with the gate open; Close takes the gate at 1, Open gives it back at 2, Close takes it at 3
        call("editNet", "{\"operations\": ["
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"P\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"Gate\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"Closed\"},"
            + "{\"op\": \"addPlace\", \"component\": \"S\", \"name\": \"Out\"},"
            + "{\"op\": \"addTransition\", \"component\": \"S\", \"name\": \"T\"" + constant(1.5) + "},"
            + "{\"op\": \"addTransition\", \"component\": \"S\", \"name\": \"Close\"" + constant(1) + "},"
            + "{\"op\": \"addTransition\", \"component\": \"S\", \"name\": \"Open\"" + constant(1) + "},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.P\", \"to\": \"S.T\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.Gate\", \"to\": \"S.T\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.T\", \"to\": \"S.Gate\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.T\", \"to\": \"S.Out\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.Gate\", \"to\": \"S.Close\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.Close\", \"to\": \"S.Closed\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S.Closed\", \"to\": \"S.Open\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"S.Open\", \"to\": \"S.Gate\"}]}");
        query("t", "F S.Out = 1", "\"smc.timeBound\": 3");
        assertEquals(0, probability(verify("t"), "t"), 1e-9, "re-enabled at 2, T samples 1.5 again: 3.5 is too late");
    }

    @Test
    void anInvariantStopsTheRunInsteadOfForcingAFiring() throws Exception {
        openEmptyStochastic();
        oneTransition(1, "<= 3", "[0,inf)", constant(5));
        query("fires", "F S.Out = 1", "\"smc.timeBound\": 100");
        query("stuck", "F deadlock", "\"smc.timeBound\": 100");
        String results = verify("fires", "stuck");
        assertEquals(0, probability(results, "fires"), 1e-9, "constant 5 runs past the invariant <= 3");
        assertEquals(1, probability(results, "stuck"), 1e-9, "the time-lock at 3 is a deadlock");

        openEmptyStochastic();
        oneTransition(1, "<= 3", "[0,inf)", exponential(0.1));
        query("fires", "F S.Out = 1", "\"smc.timeBound\": 100");
        assertAbout(1 - Math.exp(-0.3), probability(verify("fires"), "fires"), "only delays under 3 fire: 26%");
    }

    @Test
    void theDefaultDistributionIsConstantOneAndUrgentIsConstantZero() throws Exception {
        openEmptyStochastic();
        race("", exponential(1));
        query("a", "F S.InA = 1", "\"smc.timeBound\": 100");
        assertAbout(Math.exp(-1), probability(verify("a"), "a"), "A, at 1, wins when B's delay is over 1: e^-1");

        openEmptyStochastic();
        race(", \"urgent\": true", exponential(10));
        query("a", "F S.InA = 1", "\"smc.timeBound\": 100");
        assertEquals(1, probability(verify("a"), "a"), 1e-9, "the urgent transition fires at once");
    }

    @Test
    void geometricCountsFailuresCustomGoesInOrderAndTriangularIgnoresB() throws Exception {
        openEmptyStochastic();
        // geometric p = 1: no failed try, so a delay of 0, before a constant 0.5
        race(", \"distribution\": {\"type\": \"geometric\", \"parameters\": {\"p\": 1}}", constant(0.5));
        query("a", "F S.InA = 1", "\"smc.timeBound\": 100");
        assertEquals(1, probability(verify("a"), "a"), 1e-9, "geometric counts the failures before the success");

        openEmptyStochastic();
        // custom [1, 5], in order: the first firing at 1, the second 5 later at 6
        oneTransition(2, "", "[0,inf)", ", \"distribution\": {\"type\": \"custom\", \"parameters\": {\"name\": \"steps\", \"values\": [1, 5]}}");
        query("twoBy5", "F S.Out = 2", "\"smc.timeBound\": 5");
        query("twoBy6", "F S.Out = 2", "\"smc.timeBound\": 6");
        String results = verify("twoBy5", "twoBy6");
        assertEquals(0, probability(results, "twoBy5"), 1e-9, "not a random draw from the list");
        assertEquals(1, probability(results, "twoBy6"), 1e-9, "1, then 5");

        openEmptyStochastic();
        // triangular a = 0, b = 10, c = 1: verifydtapn samples on [0, 1] only (when it honours b, change the guide)
        oneTransition(1, "", "[0,inf)", ", \"distribution\": {\"type\": \"triangular\", \"parameters\": {\"a\": 0, \"b\": 10, \"c\": 1}}");
        query("by1", "F S.Out = 1", "\"smc.timeBound\": 1");
        assertEquals(1, probability(verify("by1"), "by1"), 1e-9, "b is ignored: every delay is at most c");
    }

    @Test
    void aHypothesisTestAnswersSatisfiedOrNotSatisfied() throws Exception {
        openEmptyStochastic();
        oneTransition(1, "", "[0,inf)", exponential(1)); // fires within 1 with chance 0.63
        query("atLeastHalf", "F S.Out = 1", "\"smc.timeBound\": 1, \"smc.type\": \"qualitative\", \"smc.probability\": 0.5");
        query("atLeast07", "F S.Out = 1", "\"smc.timeBound\": 1, \"smc.type\": \"qualitative\", \"smc.probability\": 0.7");
        String results = verify("atLeastHalf", "atLeast07");
        assertTrue(results.contains("\"atLeastHalf\": satisfied"), results);
        assertTrue(results.contains("\"atLeast07\": not satisfied"), results);
    }
}
