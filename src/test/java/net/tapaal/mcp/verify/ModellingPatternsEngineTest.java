package net.tapaal.mcp.verify;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The modelling guide's building blocks, built with editNet as the guide describes them and checked with verifypn: a lock
 * gives mutual exclusion (and without the arc that gives it back, the processes get stuck), a bounded buffer with
 * free slots never holds more than its size, and a shared place carries messages between components.
 */
@Tag("engine")
class ModellingPatternsEngineTest {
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

    /** An untimed net whose own component is inactive, so only what the test builds is verified. */
    private void openEmptyUntimed() throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load("two-phase-locking.tapn");
        var workspace = TestTabs.workspace(tab);
        verifying.clear();
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) verifying.put(t.name(), t);
        call("editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"comp1\", \"active\": false}]}");
    }

    private static String process(String p, String lockBack) {
        return "{\"op\": \"addPlace\", \"component\": \"Mutex\", \"name\": \"Idle_" + p + "\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"Mutex\", \"name\": \"CS_" + p + "\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Mutex\", \"name\": \"Enter_" + p + "\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Mutex\", \"name\": \"Leave_" + p + "\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Mutex.Idle_" + p + "\", \"to\": \"Mutex.Enter_" + p + "\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Mutex.Lock\", \"to\": \"Mutex.Enter_" + p + "\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Mutex.Enter_" + p + "\", \"to\": \"Mutex.CS_" + p + "\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Mutex.CS_" + p + "\", \"to\": \"Mutex.Leave_" + p + "\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Mutex.Leave_" + p + "\", \"to\": \"Mutex.Idle_" + p + "\"}"
            + lockBack.replace("P", p);
    }

    @Test
    void aLockGivesMutualExclusionAndALockNotGivenBackGetsStuck() throws Exception {
        openEmptyUntimed();
        String back = ",{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Mutex.Leave_P\", \"to\": \"Mutex.Lock\"}";
        call("editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Mutex\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Mutex\", \"name\": \"Lock\", \"tokens\": 1},"
            + process("A", back) + "," + process("B", "") + "]}");
        call("editQueries", "{\"operations\": ["
            + "{\"op\": \"add\", \"name\": \"mutex\", \"text\": \"AG Mutex.CS_A + Mutex.CS_B <= 1\"},"
            + "{\"op\": \"add\", \"name\": \"stuck\", \"text\": \"EF deadlock\"}]}");
        String results = verify("mutex", "stuck");
        assertTrue(results.contains("\"mutex\": satisfied"), "the lock gives mutual exclusion: " + results);
        assertTrue(results.contains("\"stuck\": satisfied"), "B never gives the lock back, so the net gets stuck: " + results);
    }

    @Test
    void aBoundedBufferNeverHoldsMoreThanItsSize() throws Exception {
        openEmptyUntimed();
        call("editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Buffer\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Buffer\", \"name\": \"Items\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Buffer\", \"name\": \"FreeSlots\", \"tokens\": 3},"
            + "{\"op\": \"addTransition\", \"component\": \"Buffer\", \"name\": \"Put\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Buffer\", \"name\": \"Get\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Buffer.FreeSlots\", \"to\": \"Buffer.Put\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Buffer.Put\", \"to\": \"Buffer.Items\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Buffer.Items\", \"to\": \"Buffer.Get\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Buffer.Get\", \"to\": \"Buffer.FreeSlots\"}]}");
        call("editQueries", "{\"operations\": ["
            + "{\"op\": \"add\", \"name\": \"bounded\", \"text\": \"AG Buffer.Items <= 3\"},"
            + "{\"op\": \"add\", \"name\": \"full\", \"text\": \"EF Buffer.Items = 3\"},"
            + "{\"op\": \"add\", \"name\": \"sum\", \"text\": \"AG Buffer.Items + Buffer.FreeSlots = 3\"}]}");
        String results = verify("bounded", "full", "sum");
        assertTrue(results.contains("\"bounded\": satisfied") && results.contains("\"full\": satisfied")
            && results.contains("\"sum\": satisfied"), results);
    }

    @Test
    void aSharedPlaceCarriesMessagesBetweenComponents() throws Exception {
        openEmptyUntimed();
        call("editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Sender\"}, {\"op\": \"addComponent\", \"name\": \"Receiver\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Sender\", \"name\": \"Ready\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"Sender\", \"name\": \"Channel\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Sender\", \"name\": \"Send\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Sender.Ready\", \"to\": \"Sender.Send\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Sender.Send\", \"to\": \"Sender.Channel\"},"
            // the receiver's place of the same name joins the shared place when the sender's is shared
            + "{\"op\": \"addPlace\", \"component\": \"Receiver\", \"name\": \"Channel\"},"
            + "{\"op\": \"share\", \"target\": \"Sender.Channel\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Receiver\", \"name\": \"Got\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Receiver\", \"name\": \"Receive\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Channel\", \"to\": \"Receiver.Receive\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Receiver.Receive\", \"to\": \"Receiver.Got\"}]}");
        call("editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"delivered\", \"text\": \"EF Receiver.Got = 1\"}]}");
        String results = verify("delivered");
        assertTrue(results.contains("\"delivered\": satisfied"), "the message crosses the shared place: " + results);
    }

    /**
     * Two machines and one technician: CTL AG (EF Working1) ("machine 1 can always still work again") holds, while LTL
     * A G F Working1 ("it will always work again") fails with a trace in which machine 2 gets the technician forever.
     */
    @Test
    void canAlwaysAgainHoldsButWillAlwaysAgainFailsWithAStarvationTrace() throws Exception {
        openEmptyUntimed();
        StringBuilder ops = new StringBuilder("{\"op\": \"addComponent\", \"name\": \"Shop\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Shop\", \"name\": \"Technician\", \"tokens\": 1}");
        for (String m : List.of("1", "2")) {
            ops.append(",{\"op\": \"addPlace\", \"component\": \"Shop\", \"name\": \"Working").append(m).append("\", \"tokens\": 1}");
            for (String p : List.of("Broken", "Repairing")) ops.append(",{\"op\": \"addPlace\", \"component\": \"Shop\", \"name\": \"").append(p).append(m).append("\"}");
            for (String t : List.of("Breakdown", "StartRepair", "EndRepair")) ops.append(",{\"op\": \"addTransition\", \"component\": \"Shop\", \"name\": \"").append(t).append(m).append("\"}");
            String[][] arcs = {{"input", "Working", "Breakdown"}, {"output", "Breakdown", "Broken"}, {"input", "Broken", "StartRepair"},
                {"input", "Technician", "StartRepair"}, {"output", "StartRepair", "Repairing"}, {"input", "Repairing", "EndRepair"},
                {"output", "EndRepair", "Working"}, {"output", "EndRepair", "Technician"}};
            for (String[] a : arcs) {
                String from = a[1].equals("Technician") ? "Shop.Technician" : "Shop." + a[1] + m;
                String to = a[2].equals("Technician") ? "Shop.Technician" : "Shop." + a[2] + m;
                ops.append(",{\"op\": \"addArc\", \"kind\": \"").append(a[0]).append("\", \"from\": \"").append(from).append("\", \"to\": \"").append(to).append("\"}");
            }
        }
        call("editNet", "{\"operations\": [" + ops + "]}");
        call("editQueries", "{\"operations\": ["
            + "{\"op\": \"add\", \"name\": \"can\", \"text\": \"AG (EF Shop.Working1 = 1)\"},"
            + "{\"op\": \"add\", \"name\": \"will\", \"category\": \"LTL\", \"text\": \"A G F Shop.Working1 = 1\"},"
            + "{\"op\": \"add\", \"name\": \"response\", \"category\": \"LTL\", \"text\": \"A G (!(Shop.Broken1 = 1) or F (Shop.Working1 = 1))\"}]}");
        call("setQueryOptions", "{\"query\": \"will\", \"options\": {\"trace\": \"some\"}}");
        String results = verify("can", "will", "response");
        assertTrue(results.contains("\"can\": satisfied"), results);
        assertTrue(results.contains("\"will\": not satisfied"), "machine 2 can keep the technician busy forever: " + results);
        assertTrue(results.contains("\"response\": not satisfied"), results);
        String trace = call("getTrace", "{\"query\": \"will\"}");
        assertTrue(trace.contains("loops back"), "the counterexample is an infinite run: " + trace);
    }
}
