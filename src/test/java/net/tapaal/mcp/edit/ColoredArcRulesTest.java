package net.tapaal.mcp.edit;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInhibitorArc;
import dk.aau.cs.model.tapn.TimedInputArc;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The arcs of colored nets, as TAPAAL's arc editor and engines have them: the number of tokens is in the expression (no
 * weight), an inhibitor arc names one color, or all colors, and its weight is the threshold, and a new color type of a
 * place names every arc it rewrites.
 */
class ColoredArcRulesTest {
    private PetriNetTab tab;

    @SuppressWarnings("unchecked")
    private ToolResult call(String tool, String json) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(json);
        return TestTabs.onEdt(() -> ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call(args));
    }

    private String edit(String operations) throws Exception {
        ToolResult result = call("editNet", "{\"operations\": [" + operations + "]}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    /** The refusal of {@code operations}; the net and its undo history are unchanged. */
    private String refused(String operations) throws Exception {
        String before = component();
        int steps = TestTabs.onEdt(() -> tab.getUndoManager().undoableCount());
        ToolResult result = call("editNet", "{\"operations\": [" + operations + "]}");
        assertTrue(result.isError(), result.text());
        assertTrue(result.text().contains("Nothing was changed: "), result.text());
        assertEquals(before, component());
        assertEquals(steps, (int) TestTabs.onEdt(() -> tab.getUndoManager().undoableCount()));
        return result.text();
    }

    private String component() throws Exception {
        return call("getComponent", "{\"component\": \"Probe\"}").text();
    }

    /** The line of getComponent that lists the arc from {@code from} to {@code to}. */
    private String arc(String from, String to) throws Exception {
        for (String line : component().split("\n")) {
            line = line.strip().replaceAll(" +", " ");
            if (line.contains(" " + from + " -> " + to + " ") || line.endsWith(" " + from + " -> " + to)) return line;
        }
        throw new AssertionError("no arc " + from + " -> " + to + " in " + component());
    }

    @BeforeEach
    void open() throws Exception {
        tab = TestTabs.load("referendum-colored.tapn");
        edit("{\"op\": \"addColorType\", \"name\": \"Col\", \"colors\": [\"red\", \"green\", \"blue\"]},"
            + "{\"op\": \"addColorType\", \"name\": \"Num\", \"range\": [1, 4]},"
            + "{\"op\": \"addVariable\", \"name\": \"x\", \"type\": \"Col\"},"
            + "{\"op\": \"addComponent\", \"name\": \"Probe\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Probe\", \"name\": \"Q\", \"type\": \"Col\", \"marking\": \"2'red + 1'blue\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Probe\", \"name\": \"D\", \"tokens\": 1},"
            + "{\"op\": \"addTransition\", \"component\": \"Probe\", \"name\": \"T\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Probe\", \"name\": \"U\"}");
    }

    @Test
    void onlyInhibitorArcsHaveAWeight() throws Exception {
        String rule = EditNet.COLORED_WEIGHT;
        assertTrue(refused("{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Q\", \"to\": \"T\", \"weight\": 2, \"expression\": \"1'x\"}").contains(rule));
        assertTrue(refused("{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"T\", \"to\": \"D\", \"weight\": 2}").contains(rule), "dot arcs too");
        edit("{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Q\", \"to\": \"T\", \"expression\": \"2'x\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"T\", \"to\": \"D\", \"expression\": \"2'dot\"}");
        assertTrue(refused("{\"op\": \"update\", \"target\": \"" + arcId("Q", "T") + "\", \"weight\": 2}").contains(rule));
        assertEquals("input Q -> T expr 2'x", arc("Q", "T").replaceFirst("^a\\d+ ", ""));
        assertEquals("output T -> D expr 2'dot", arc("T", "D").replaceFirst("^a\\d+ ", ""));
    }

    private String arcId(String from, String to) throws Exception {
        return arc(from, to).split(" ")[0];
    }

    @Test
    void anInhibitorArcNamesOneColorAndItsWeightIsTheThreshold() throws Exception {
        String added = edit("{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"Q\", \"to\": \"T\", \"expression\": \"3'red\"}");
        assertTrue(added.contains("weight 3 expression 3'red"), added);
        assertTrue(arc("Q", "T").endsWith("inhibitor Q -> T weight 3 expr 3'red"), arc("Q", "T"));
        // a new weight keeps the expression's number equal to it, as TAPAAL's arc editor does
        String id = arcId("Q", "T");
        String updated = edit("{\"op\": \"update\", \"target\": \"" + id + "\", \"weight\": 2}");
        assertTrue(updated.contains("weight 3 -> 2") && updated.contains("expression 3'red -> 2'red"), updated);
        // weight and the color alone
        edit("{\"op\": \"delete\", \"target\": \"" + id + "\"}, "
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"Q\", \"to\": \"T\", \"weight\": 2, \"expression\": \"1'blue\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"Q\", \"to\": \"U\", \"expression\": \"3'Col.all\"}");
        assertTrue(arc("Q", "T").endsWith("weight 2 expr 2'blue"), arc("Q", "T"));
        assertTrue(arc("Q", "U").endsWith("weight 3 expr 3'Col.all"), arc("Q", "U"));
        // refused: a variable, several colors, a weight that disagrees with the number
        String rule = "an inhibitor arc in a colored net names one color, like 1'red, or all colors of its place's type, like 1'Col.all";
        String u = arcId("Q", "U");
        assertTrue(refused("{\"op\": \"update\", \"target\": \"" + u + "\", \"expression\": \"1'x\"}").contains("uses a variable: " + rule));
        assertTrue(refused("{\"op\": \"update\", \"target\": \"" + u + "\", \"expression\": \"1'red + 1'blue\"}").contains("names more than one color: " + rule));
        assertTrue(refused("{\"op\": \"update\", \"target\": \"" + u + "\", \"weight\": 2, \"expression\": \"3'red\"}").contains("disagree"));
        assertTrue(refused("{\"op\": \"update\", \"target\": \"" + u + "\", \"expression\": \"0'red\"}").contains("weight must be at least 1"));
        // 1'blue alone changes the color and keeps the threshold
        String recolored = edit("{\"op\": \"update\", \"target\": \"" + u + "\", \"expression\": \"1'blue\"}");
        assertTrue(recolored.contains("expression 3'Col.all -> 3'blue") && !recolored.contains("weight 3 ->"), recolored);
        // without an expression: any color, the weight alone
        edit("{\"op\": \"delete\", \"target\": \"" + u + "\"}, {\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"Q\", \"to\": \"U\", \"weight\": 4}");
        assertTrue(arc("Q", "U").endsWith("inhibitor Q -> U weight 4"), arc("Q", "U"));
    }

    @Test
    void aKindChangeFollowsTheRules() throws Exception {
        edit("{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Q\", \"to\": \"T\", \"expression\": \"2'red\"},"
            + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Q\", \"to\": \"U\", \"expression\": \"1'x\"}");
        // input 2'red -> inhibitor: blocked by 2 red tokens, weight 2
        String t = edit("{\"op\": \"update\", \"target\": \"" + arcId("Q", "T") + "\", \"kind\": \"inhibitor\"}");
        assertTrue(t.contains("weight 1 -> 2"), t);
        assertTrue(arc("Q", "T").endsWith("inhibitor Q -> T weight 2 expr 2'red"), arc("Q", "T"));
        // input 1'x -> inhibitor needs a color
        assertTrue(refused("{\"op\": \"update\", \"target\": \"" + arcId("Q", "U") + "\", \"kind\": \"inhibitor\"}")
            .contains("the arc's expression 1'x uses a variable, which an inhibitor arc cannot have: give it an expression"));
        edit("{\"op\": \"update\", \"target\": \"" + arcId("Q", "U") + "\", \"kind\": \"inhibitor\", \"expression\": \"1'green\"}");
        assertTrue(arc("Q", "U").endsWith("inhibitor Q -> U expr 1'green"), arc("Q", "U"));
        // inhibitor -> input: the expression counts the tokens, and the weight goes back to 1
        String back = edit("{\"op\": \"update\", \"target\": \"" + arcId("Q", "T") + "\", \"kind\": \"input\"}");
        assertTrue(back.contains("weight 2 -> 1 (in a colored net only inhibitor arcs have a weight"), back);
        assertTrue(arc("Q", "T").endsWith("input Q -> T expr 2'red"), arc("Q", "T"));
    }

    @Test
    void aNewColorTypeNamesEveryArcItRewrites() throws Exception {
        edit("{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Q\", \"to\": \"T\", \"expression\": \"1'x\"},"
            + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"U\", \"to\": \"Q\", \"expression\": \"2'blue\"}");
        String in = arcId("Q", "T"), out = arcId("U", "Q");
        String answer = edit("{\"op\": \"update\", \"target\": \"Q\", \"type\": \"Num\"}");
        assertTrue(answer.contains("type Col -> Num"), answer);
        assertTrue(answer.contains("input arc " + in + " (Q -> T) in Probe expression 1'x -> 1'1 (its place has a new color type)"), answer);
        assertTrue(answer.contains("output arc " + out + " (U -> Q) in Probe expression 2'blue -> 1'1 (its place has a new color type)"), answer);
        assertTrue(answer.contains("marking 2'red + 1'blue -> empty"), answer);
    }

    @Test
    void checkSyntaxFlagsWhatTheEnginesWouldNotTake() throws Exception {
        edit("{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Q\", \"to\": \"T\", \"expression\": \"1'x\"},"
            + "{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"Q\", \"to\": \"U\", \"expression\": \"1'red\"}");
        // as a net saved by older TAPAAL versions, or edited by hand, can have them
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet probe = tab.network().getTAPNByName("Probe");
            for (TimedInputArc a : probe.inputArcs()) a.setWeight(new IntWeight(2));
            for (TimedInhibitorArc a : probe.inhibitorArcs()) {
                a.setExpression(ArcExpressionParser.parse("1'red + 1'blue", a.source().getColorType(), tab.network()));
            }
        });
        // such an arc can still be moved and relabelled
        edit("{\"op\": \"update\", \"target\": \"" + arcId("Q", "U") + "\", \"nameOffsetX\": 5, \"nameOffsetY\": 5}");
        String problems = call("checkSyntax", "{}").text();
        assertTrue(problems.contains("weight 2 is ignored in a colored net, which counts tokens by the arc's expression"), problems);
        assertTrue(problems.contains("inhibitor arc expression 1'red + 1'blue names more than one color"), problems);
    }
}
