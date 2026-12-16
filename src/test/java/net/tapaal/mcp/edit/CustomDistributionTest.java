package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.SMCUserDefinedDistribution;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static org.junit.jupiter.api.Assertions.*;

/** editNet's custom (user-defined) SMC distributions, on the stochastic example net, headless. */
class CustomDistributionTest {

    /** The transitions' distributions and the net's custom distributions. */
    private static String state(TimedArcPetriNetNetwork network) {
        List<String> lines = new ArrayList<>();
        for (TimedArcPetriNet net : network.allTemplates()) {
            for (TimedTransition t : net.transitions()) lines.add(t.name() + " " + t.getDistribution().summary());
        }
        for (SMCUserDefinedDistribution d : network.userDefinedDistributions()) lines.add("custom " + NetSummary.customDistributionText(d));
        return String.join("\n", lines);
    }

    private static String oneStep(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = state(tab.network());
        int steps = undo.undoableCount();
        ToolResult result = call(tab, "editNet", argumentsJson);
        assertFalse(result.isError(), result.text());
        String after = state(tab.network());
        assertNotEquals(before, after);
        assertEquals(steps + 1, undo.undoableCount());
        undo.undo();
        assertEquals(before, state(tab.network()));
        undo.redo();
        assertEquals(after, state(tab.network()));
        return result.text();
    }

    private static String refused(PetriNetTab tab, String argumentsJson) throws Exception {
        String before = state(tab.network());
        int steps = tab.getUndoManager().undoableCount();
        ToolResult result = call(tab, "editNet", argumentsJson);
        assertTrue(result.isError(), result.text());
        assertEquals(before, state(tab.network()));
        assertEquals(steps, tab.getUndoManager().undoableCount());
        return result.text();
    }

    private static String summary(PetriNetTab tab) {
        return NetSummary.model(NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()));
    }

    @Test
    void aCustomDistributionIsDefinedUsedAndReplacedAsOneUndoStepEach() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"Service\", \"values\": [1.5, 2, 4]}}}]}");
            assertTrue(answer.contains("custom distribution Service = 3 values: 1.5, 2, 4"), answer);
            assertTrue(answer.contains("distribution normal(1.5,0.3) -> custom(Service)"), answer);
            // (then how many layout problems the shipped drawing has)
            assertTrue(answer.replaceFirst("(?:\\d+ more layout problems? in [^\\n]*\\n)+$", "").endsWith("No problems.\n"), answer);
            assertTrue(summary(tab).contains("Custom distributions: Service = 3 values: 1.5, 2, 4\n"), summary(tab));

            // a second transition uses it by name; another call replaces the values for both
            oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Expire\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"Service\"}}}]}");
            answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Expire\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"Service\", \"values\": [3], \"randomStart\": true}}}]}");
            assertTrue(answer.contains("custom distribution Service = 1 value: 3 (random start) (was 3 values: 1.5, 2, 4)"), answer);
            assertTrue(summary(tab).contains("Custom distributions: Service = 1 value: 3 (random start)\n"), summary(tab));
        });
    }

    @Test
    void invalidCustomDistributionsAreRefusedAndLeaveTheNetAsItWas() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String op = "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": {\"type\": \"custom\", \"parameters\": %s}}]}";
            assertTrue(refused(tab, op.formatted("{\"name\": \"Nope\"}")).contains("there is no custom distribution `Nope`"));
            assertTrue(refused(tab, op.formatted("{\"name\": \"D\", \"values\": []}")).contains("non-empty list"));
            assertTrue(refused(tab, op.formatted("{\"name\": \"D\", \"values\": [1, -2]}")).contains("not a number >= 0"));
            assertTrue(refused(tab, op.formatted("{\"values\": [1]}")).contains("needs `name`"));
            assertTrue(refused(tab, op.formatted("{\"name\": \"D\", \"values\": [1], \"rate\": 2}")).contains("no parameter `rate`"));
            // all or none: the definition in the first operation is undone when the second fails
            String error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"D\", \"values\": [1]}}}, {\"op\": \"delete\", \"target\": \"NoSuchThing\"}]}");
            assertTrue(error.contains("Operation 2"), error);
            assertTrue(tab.network().userDefinedDistributions().isEmpty());
        });
    }

    @Test
    void nonFiniteValuesFromTapaalAreShownReportedAndReplaced() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            // TAPAAL's Manage distributions dialog and its loader accept Infinity and NaN
            tab.network().add(new SMCUserDefinedDistribution("Odd", List.of(1.0, Double.POSITIVE_INFINITY, Double.NaN)));
            assertTrue(summary(tab).contains("Custom distributions: Odd = 3 values: 1, Infinity, NaN\n"), summary(tab));
            String answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"Odd\"}}}]}");
            assertTrue(answer.contains("custom distribution `Odd` has a value that is not a finite number"), answer);
            answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"Odd\", \"values\": [2]}}}]}");
            assertTrue(answer.contains("custom distribution Odd = 1 value: 2 (was 3 values: 1, Infinity, NaN)"), answer);
            // (then how many layout problems the shipped drawing has)
            assertTrue(answer.replaceFirst("(?:\\d+ more layout problems? in [^\\n]*\\n)+$", "").endsWith("No problems.\n"), answer);
        });
    }

    @Test
    void aNameWithALineBreakIsRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String op = "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": {\"type\": \"custom\", \"parameters\": %s}}]}";
            assertTrue(refused(tab, op.formatted("{\"name\": \"Ser\\nvice\", \"values\": [1]}")).contains("must not contain"));
            assertTrue(refused(tab, op.formatted("{\"name\": \"Ser\\rvice\", \"values\": [1]}")).contains("or a line break"));
            assertTrue(refused(tab, op.formatted("{\"name\": \"a<b\", \"values\": [1]}")).contains("must not contain"));
        });
    }

    @Test
    void aCustomDistributionSurvivesSavingAndLoading() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            assertFalse(call(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": "
                + "{\"type\": \"custom\", \"parameters\": {\"name\": \"Service\", \"values\": [1.5, 2, 4], \"randomStart\": true}}}]}").isError());
            String xml = NetDocument.fromTab(tab).toXml();
            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            assertTrue(loaded.getMessages().isEmpty(), loaded.getMessages().toString());
            assertEquals(state(tab.network()), state(loaded.network()));
        });
    }
}
