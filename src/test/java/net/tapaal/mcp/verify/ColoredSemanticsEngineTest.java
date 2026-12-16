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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the colors guide says colored nets mean, checked with verifypn and the simulator: free variables, ++ and -- wrapping
 * around, order in guards, and inhibitor arcs blocking by their weight on one color or on all colors.
 */
@Tag("engine")
class ColoredSemanticsEngineTest {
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

    private void open(String example) throws Exception {
        VerifyingToolsTest.useEngines();
        tab = TestTabs.load(example);
        var workspace = TestTabs.workspace(tab);
        verifying.clear();
        for (Tool t : VerifyingTools.all(workspace, new VerificationRunner(workspace))) verifying.put(t.name(), t);
    }

    /**
     * With weight and expression out of step, as older nets can have them: the engines ignore an output arc's weight and an
     * inhibitor arc's count, and block by the inhibitor arc's weight. verifypn (untimed) and verifydtapn (timed) alike.
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"referendum-colored.tapn", "referendum-timed-colored.tapn"})
    void theEnginesReadTheWeightOfInhibitorArcsOnly(String example) throws Exception {
        open(example);
        call("editNet", "{\"operations\": ["
            + "{\"op\": \"addColorType\", \"name\": \"Col\", \"colors\": [\"red\", \"green\", \"blue\"]},"
            + "{\"op\": \"addComponent\", \"name\": \"P\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"H\", \"type\": \"Col\", \"marking\": \"2'red + 1'blue\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"I\", \"tokens\": 3},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"IW\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"Out\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"F2\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"F3\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"W\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"R2\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"R3\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"IW\", \"to\": \"W\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"I\", \"to\": \"R2\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"I\", \"to\": \"R3\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"W\", \"to\": \"Out\", \"expression\": \"1'dot\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"R2\", \"to\": \"F2\", \"expression\": \"1'dot\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"R3\", \"to\": \"F3\", \"expression\": \"1'dot\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"H\", \"to\": \"R2\", \"expression\": \"3'red\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"H\", \"to\": \"R3\", \"expression\": \"3'red\"}"
            + "]}");
        // out of step: W's output arc weight 2 with 1'dot, R2's inhibitor weight 2 with 3'red (R3 keeps weight 3)
        TestTabs.runOnEdt(() -> {
            var p = tab.network().getTAPNByName("P");
            for (var a : p.outputArcs()) if (a.source().name().equals("W")) a.setWeight(new dk.aau.cs.model.tapn.IntWeight(2));
            for (var a : p.inhibitorArcs()) if (a.destination().name().equals("R2")) a.setWeight(new dk.aau.cs.model.tapn.IntWeight(2));
        });
        call("editQueries", "{\"operations\": ["
            + "{\"op\": \"add\", \"name\": \"two out\", \"text\": \"EF P.Out >= 2\"},"
            + "{\"op\": \"add\", \"name\": \"r2\", \"text\": \"EF P.F2 >= 1\"},"
            + "{\"op\": \"add\", \"name\": \"r3\", \"text\": \"EF P.F3 >= 1\"}]}");
        String results = verify("two out", "r2", "r3");
        assertTrue(results.contains("\"two out\": not satisfied"), "W fires once and puts one token, not its weight's two: " + results);
        assertTrue(results.contains("\"r2\": not satisfied"), "weight 2 blocks at 2 red tokens, whatever the count: " + results);
        assertTrue(results.contains("\"r3\": satisfied"), "weight 3 does not block at 2 red tokens: " + results);
        String fired = call("startSimulation", "{}");
        fired = call("fire", "{\"transition\": \"P.W\"}");
        assertTrue(fired.contains("P.Out: 1") || fired.contains("P.Out: 1'dot"), "W puts one token, not its weight's two: " + fired);
        call("stopSimulation", "{}");
    }

    @Test
    void colorsMeanWhatTheGuideSays() throws Exception {
        open("referendum-colored.tapn");
        call("editNet", "{\"operations\": ["
            + "{\"op\": \"addColorType\", \"name\": \"Col\", \"colors\": [\"red\", \"green\", \"blue\"]},"
            + "{\"op\": \"addColorType\", \"name\": \"Num\", \"range\": [1, 4]},"
            + "{\"op\": \"addVariable\", \"name\": \"x\", \"type\": \"Col\"},"
            + "{\"op\": \"addVariable\", \"name\": \"y\", \"type\": \"Col\"},"
            + "{\"op\": \"addVariable\", \"name\": \"n\", \"type\": \"Num\"},"
            + "{\"op\": \"addComponent\", \"name\": \"P\"},"
            // a variable only on an output arc, or only in the guard, is a free choice
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"A\", \"type\": \"Col\", \"marking\": \"1'red\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"B\", \"type\": \"Col\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"Free\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"A\", \"to\": \"Free\", \"expression\": \"1'x\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Free\", \"to\": \"B\", \"expression\": \"1'y\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"S\", \"tokens\": 1},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"G\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"Guarded\", \"guard\": \"x != red\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"S\", \"to\": \"Guarded\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Guarded\", \"to\": \"G\", \"expression\": \"1'dot\"},"
            // -- wraps around: 1-- is 4
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"N\", \"type\": \"Num\", \"marking\": \"1'1\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"M\", \"type\": \"Num\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"Down\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"N\", \"to\": \"Down\", \"expression\": \"1'n\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Down\", \"to\": \"M\", \"expression\": \"1'n--\"},"
            // < follows the declared order: red < blue
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"C\", \"type\": \"Col\", \"marking\": \"1'red + 1'blue\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"L\", \"type\": \"Col\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"Less\", \"guard\": \"x < y\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"C\", \"to\": \"Less\", \"expression\": \"1'x + 1'y\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Less\", \"to\": \"L\", \"expression\": \"1'y\"},"
            // inhibitor arcs: 2'red blocks at 2 red tokens, 3'red does not; 3'Col.all blocks at 3 tokens, 4'Col.all does not
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"H\", \"type\": \"Col\", \"marking\": \"2'red + 1'blue\"},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"I\", \"tokens\": 4},"
            + "{\"op\": \"addPlace\", \"component\": \"P\", \"name\": \"Fired\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"Red2\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"Red3\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"All3\"},"
            + "{\"op\": \"addTransition\", \"component\": \"P\", \"name\": \"All4\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"H\", \"to\": \"Red2\", \"expression\": \"2'red\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"H\", \"to\": \"Red3\", \"expression\": \"3'red\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"H\", \"to\": \"All3\", \"expression\": \"3'Col.all\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"H\", \"to\": \"All4\", \"expression\": \"4'Col.all\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"I\", \"to\": \"Red2\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"I\", \"to\": \"Red3\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"I\", \"to\": \"All3\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"I\", \"to\": \"All4\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Red2\", \"to\": \"Fired\", \"expression\": \"1'dot\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Red3\", \"to\": \"Fired\", \"expression\": \"1'dot\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"All3\", \"to\": \"Fired\", \"expression\": \"1'dot\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"All4\", \"to\": \"Fired\", \"expression\": \"1'dot\"}"
            + "]}");
        call("editQueries", "{\"operations\": ["
            + "{\"op\": \"add\", \"name\": \"free green\", \"text\": \"EF P.B.green >= 1\"},"
            + "{\"op\": \"add\", \"name\": \"wrap\", \"text\": \"EF P.M.4 >= 1\"},"
            + "{\"op\": \"add\", \"name\": \"less blue\", \"text\": \"EF P.L.blue >= 1\"},"
            + "{\"op\": \"add\", \"name\": \"less red\", \"text\": \"EF P.L.red >= 1\"},"
            + "{\"op\": \"add\", \"name\": \"red2\", \"text\": \"EF P.Red2\"},"
            + "{\"op\": \"add\", \"name\": \"red3\", \"text\": \"EF P.Red3\"},"
            + "{\"op\": \"add\", \"name\": \"all3\", \"text\": \"EF P.All3\"},"
            + "{\"op\": \"add\", \"name\": \"all4\", \"text\": \"EF P.All4\"}"
            + "]}");
        String results = verify("free green", "wrap", "less blue", "less red", "red2", "red3", "all3", "all4");
        assertTrue(results.contains("\"free green\": satisfied"), results);
        assertTrue(results.contains("\"wrap\": satisfied"), results);
        assertTrue(results.contains("\"less blue\": satisfied") && results.contains("\"less red\": not satisfied"), results);
        assertTrue(results.contains("\"red2\": not satisfied") && results.contains("\"red3\": satisfied"), "2 red tokens block 2'red, not 3'red: " + results);
        assertTrue(results.contains("\"all3\": not satisfied") && results.contains("\"all4\": satisfied"), "3 tokens block 3'Col.all, not 4'Col.all: " + results);

        String state = call("startSimulation", "{}");
        assertTrue(state.contains("P.Free (x = red, y = red; x = red, y = green; x = red, y = blue)"), "y is a free choice: " + state);
        assertTrue(state.contains("P.Guarded (x = green; x = blue)"), "x only in the guard is a free choice within it: " + state);
        assertTrue(state.contains("P.Red3 (no variables)") && state.contains("P.All4 (no variables)"), state);
        assertFalse(state.contains("P.Red2 ") || state.contains("P.All3 "), "2 red tokens block Red2, 3 tokens block All3: " + state);
        call("stopSimulation", "{}");
    }
}
