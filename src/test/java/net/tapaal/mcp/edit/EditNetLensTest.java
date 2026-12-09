package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** editNet's declaration operations and the fields of colored, stochastic and game nets, on real tabs of the example nets. */
class EditNetLensTest {

    @SuppressWarnings("unchecked")
    private static ToolResult edit(PetriNetTab tab, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertEquals(List.of(), JsonSchema.validateArguments(schema, args));
        return tool.handler().call(args);
    }

    /** TestTabs.snapshot plus what these operations change: declarations, colors, guards, expressions and SMC fields. */
    private static String snapshot(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        lines.add(TestTabs.snapshot(tab));
        var network = tab.network();
        for (ColorType ct : network.colorTypes()) lines.add("color type " + ct.getName() + " " + DeclarationOps.colorTypeText(ct));
        for (Variable v : network.variables()) lines.add("variable " + v.getName() + " " + v.getColorType().getName());
        network.realConstants().forEach(c -> lines.add("real constant " + c));
        for (Template template : tab.allTemplates()) {
            TimedArcPetriNet net = template.model();
            for (TimedPlace p : net.places()) {
                List<String> tokens = new ArrayList<>();
                for (TimedToken t : p.tokens()) tokens.add(t.getColor().getColorName() + "@" + t.age());
                lines.add("place " + p.name() + " type " + p.getColorType().getName() + " expr " + p.getTokensAsExpression() + " tokens " + tokens
                    + " cti " + p.getCtiList().size());
            }
            for (TimedTransition t : net.transitions()) {
                lines.add("transition " + t.name() + " guard " + t.getGuard() + " dist " + t.getDistribution().summary() + " weight "
                    + t.getWeight().nameForSaving(true) + " mode " + t.getFiringMode() + " uncontrollable " + t.isUncontrollable());
            }
            for (TimedInputArc a : net.inputArcs()) lines.add("input " + a.source().name() + " " + a.getArcExpression());
            for (TimedOutputArc a : net.outputArcs()) lines.add("output " + a.destination().name() + " " + a.getExpression());
            for (TransportArc a : net.transportArcs()) lines.add("transport " + a.getInputExpression() + " " + a.getOutputExpression());
        }
        Collections.sort(lines);
        return String.join("\n", lines);
    }

    /** Runs the edit, checks it is one undo step that undo reverts and redo repeats, and returns its answer. */
    private static String oneStep(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = snapshot(tab);
        int steps = undo.undoableCount();
        ToolResult result = edit(tab, argumentsJson);
        assertFalse(result.isError(), result.text());
        String after = snapshot(tab);
        assertNotEquals(before, after, "the edit changed nothing");
        assertEquals(steps + 1, undo.undoableCount(), "the edit is not exactly one undo step");
        undo.undo();
        assertEquals(before, snapshot(tab), "undo did not restore the model");
        undo.redo();
        assertEquals(after, snapshot(tab), "redo did not repeat the edit");
        return result.text();
    }

    /** Asserts the edit fails, changes nothing, and returns the error text. */
    private static String refused(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = snapshot(tab);
        int steps = undo.undoableCount();
        ToolResult result = edit(tab, argumentsJson);
        assertTrue(result.isError(), result.text());
        String header = "Net: " + tab.getTabTitle() + "\n";
        assertTrue(result.text().startsWith(header + "Nothing was changed: "), result.text());
        assertEquals(before, snapshot(tab));
        assertEquals(steps, undo.undoableCount());
        return result.text().substring(header.length());
    }

    private static String summary(PetriNetTab tab) {
        return NetSummary.model(NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()));
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    private static TimedArcPetriNet net(PetriNetTab tab) {
        return tab.allTemplates().iterator().next().model();
    }

    // ---------------------------------------------------------------- constants

    @Test
    void constantsAreAddedUpdatedAndDeletedAsOneUndoStepEach() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String text = oneStep(tab, "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"k\", \"value\": 3},"
                + "{\"op\": \"update\", \"target\": \"P3\", \"invariant\": \"<= k\"}]}");
            assertTrue(text.contains("Added constant k = 3."), text);
            assertTrue(summary(tab).contains("Constants: k = 3"), summary(tab));

            text = oneStep(tab, "{\"operations\": [{\"op\": \"updateConstant\", \"name\": \"k\", \"value\": 7, \"newName\": \"bound\"}]}");
            assertTrue(text.contains("Updated constant k = 3 -> bound = 7."), text);
            assertEquals("<= bound", net(tab).getPlaceByName("P3").invariant().toString());
            assertTrue(summary(tab).contains("Constants: bound = 7"), summary(tab));

            text = refused(tab, "{\"operations\": [{\"op\": \"deleteConstant\", \"name\": \"bound\"}]}");
            assertTrue(text.contains("Operation 1 (deleteConstant): constant bound is used: invariant of place "
                + uid(tab, net(tab).getPlaceByName("P3")) + " P3. Change those first."), text);

            text = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P3\", \"invariant\": \"< inf\"},"
                + "{\"op\": \"deleteConstant\", \"name\": \"bound\"}]}");
            assertTrue(text.contains("Deleted constant bound = 7."), text);
            assertFalse(summary(tab).contains("Constants:"), summary(tab));

            text = refused(tab, "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"r\", \"value\": 0.5}]}");
            assertTrue(text.contains("real constants exist only in stochastic nets, and this is a timed-arc Petri net."), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"deleteConstant\", \"name\": \"nope\"}]}");
            assertTrue(text.contains("there is no constant `nope`. The constants are none."), text);
        });
    }

    @Test
    void aConstantInUseCannotBeDeletedOrGetABreakingValue() throws Exception {
        PetriNetTab tab = TestTabs.load("game-harddisk.tapn");
        TestTabs.runOnEdt(() -> {
            String text = refused(tab, "{\"operations\": [{\"op\": \"deleteConstant\", \"name\": \"D\"}]}");
            assertTrue(text.startsWith("Nothing was changed: Operation 1 (deleteConstant): constant D is used: "), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"D\", \"value\": 1}]}");
            assertTrue(text.contains("`D` is already the name of a constant."), text);
        });
    }

    // ---------------------------------------------------------------- color types and variables

    @Test
    void colorTypesAndVariablesAreDeclaredChangedAndDeleted() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            String text = oneStep(tab, "{\"operations\": ["
                + "{\"op\": \"addColorType\", \"name\": \"Color\", \"colors\": [\"red\", \"blue\"]},"
                + "{\"op\": \"addColorType\", \"name\": \"Num\", \"range\": [1, 4]},"
                + "{\"op\": \"addColorType\", \"name\": \"Pair\", \"product\": [\"Color\", \"Num\"]},"
                + "{\"op\": \"addVariable\", \"name\": \"x\", \"type\": \"Color\"}]}");
            assertTrue(text.contains("Added color type Color = {red, blue}.\nAdded color type Num = {1..4}.\n"
                + "Added color type Pair = <Color, Num>.\nAdded variable x in Color.\n"), text);
            String summary = summary(tab);
            assertTrue(summary.contains("  Color = {red, blue}\n  Num = {1..4}\n  Pair = <Color, Num>\n"), summary);
            assertTrue(summary.contains("Variables: pck in packetType, x in Color"), summary);

            text = oneStep(tab, "{\"operations\": ["
                + "{\"op\": \"updateColorType\", \"name\": \"Color\", \"newName\": \"Col\", \"colors\": [\"red\", \"blue\", \"green\"]},"
                + "{\"op\": \"updateVariable\", \"name\": \"x\", \"newName\": \"y\"}]}");
            assertTrue(text.contains("Updated color type Color = {red, blue} -> Col = {red, blue, green}."), text);
            assertTrue(text.contains("Updated variable x in Col -> y in Col."), text);
            summary = summary(tab);
            assertTrue(summary.contains("  Col = {red, blue, green}\n  Num = {1..4}\n  Pair = <Col, Num>\n"), summary);
            assertTrue(summary.contains("y in Col"), summary);

            text = refused(tab, "{\"operations\": [{\"op\": \"deleteVariable\", \"name\": \"pck\"}]}");
            assertTrue(text.startsWith("Nothing was changed: Operation 1 (deleteVariable): variable pck is used: "), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"deleteColorType\", \"name\": \"Col\"}]}");
            assertTrue(text.contains("color type Col is used: Color type Col is used in product type Pair; Color type Col is used in variable y."), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"deleteColorType\", \"name\": \"packetType\"}]}");
            assertTrue(text.contains("Color type packetType is used in place P1"), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"Other\", \"colors\": [\"web\"]}]}");
            assertTrue(text.contains("`web` is already the name of a color."), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"updateColorType\", \"name\": \"packetType\", \"colors\": [\"ssh\", \"vpn\"]}]}");
            assertTrue(text.contains("colors that would go away are still used: web is used on arc from P2 to External."), text);

            text = oneStep(tab, "{\"operations\": [{\"op\": \"deleteColorType\", \"name\": \"Pair\"},"
                + "{\"op\": \"deleteVariable\", \"name\": \"y\"}, {\"op\": \"deleteColorType\", \"name\": \"Col\"}]}");
            assertTrue(text.contains("Deleted color type Pair = <Col, Num>.\nDeleted variable y.\nDeleted color type Col = {red, blue, green}."), text);
            assertFalse(summary(tab).contains("Col ="), summary(tab));
        });
    }

    // ---------------------------------------------------------------- colored elements

    @Test
    void placesTransitionsAndArcsTakeTypesMarkingsGuardsAndExpressions() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = net(tab);
            String a2 = null;
            for (TimedOutputArc a : net.outputArcs()) {
                if (a.destination().name().equals("P1")) a2 = uid(tab, a);
            }
            String text = oneStep(tab, "{\"operations\": ["
                + "{\"op\": \"addPlace\", \"name\": \"Queue\", \"type\": \"packetType\", \"marking\": \"2'web + 1'ssh@3\"},"
                + "{\"op\": \"addTransition\", \"name\": \"Take\", \"guard\": \"pck != web\"},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Queue\", \"to\": \"Take\", \"expression\": \"1'pck\"},"
                + "{\"op\": \"update\", \"target\": \"P1\", \"marking\": \"1'vpn\"},"
                + "{\"op\": \"update\", \"target\": \"Forward\", \"guard\": \"pck = ssh or pck = vpn\"},"
                + "{\"op\": \"update\", \"target\": \"" + a2 + "\", \"expression\": \"1'pck + 1'web\"}]}");
            assertTrue(text.contains(", type packetType, marking 2'web + 1'ssh (ages web@0, web@0, ssh@3)."), text);
            assertTrue(text.contains("Take at "), text);
            assertTrue(text.contains(", guard pck != web."), text);
            assertTrue(text.contains("(Queue -> Take) expression 1'pck."), text);
            assertTrue(text.contains("P1: marking empty -> 1'vpn."), text);
            assertTrue(text.contains("Forward: guard none -> pck = ssh or pck = vpn."), text);
            assertTrue(text.contains("expression 2'pck -> 1'pck + 1'web."), text);
            assertTrue(text.contains("No problems."), text);
            String summary = summary(tab);
            assertTrue(summary.contains("Queue  type packetType  tokens 2'web@0 + 1'ssh@3"), summary);
            assertTrue(summary.contains("type packetType  tokens 1'vpn"), summary);
            assertTrue(summary.contains("guard pck = ssh or pck = vpn"), summary);
            assertTrue(summary.contains("expr 1'pck + 1'web"), summary);
        });
    }

    @Test
    void aNewTypeResetsThePlacesArcs() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            String text = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P3\", \"type\": \"packetType\", \"marking\": \"1'web\"}]}");
            assertTrue(text.contains("P3: type dot -> packetType, output arc a20 (External -> P3) expression 1'dot -> 1'ssh "
                + "(its place has a new color type), marking empty -> 1'web."), "it names the arc it rewrote: " + text);
            String summary = summary(tab);
            assertTrue(summary.contains("External -> P3  expr 1'ssh"), summary);
        });
    }

    @Test
    void parseAndTypeErrorsChangeNothingAndNameTheOperation() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            String text = refused(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Q\"},"
                + "{\"op\": \"update\", \"target\": \"Forward\", \"guard\": \"pck = purple\"}]}");
            assertTrue(text.startsWith("Nothing was changed: Operation 2 (update): guard `pck = purple` is not valid: "), text);

            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P1\", \"marking\": \"1'dot\"}]}");
            assertTrue(text.startsWith("Nothing was changed: Operation 1 (update): marking `1'dot` does not parse for color type packetType: "), text);

            text = refused(tab, "{\"operations\": [{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Drop\", \"to\": \"P2\", \"expression\": \"1'red\"}]}");
            assertTrue(text.startsWith("Nothing was changed: Operation 1 (addArc): arc expression `1'red` is not valid for place P2 (color type packetType): "), text);

            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P1\", \"tokens\": 2}]}");
            assertTrue(text.contains("the place has color type packetType; give its tokens as marking, like \"2'ssh\", not as tokens."), text);

            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P1\", \"type\": \"Nope\"}]}");
            assertTrue(text.contains("there is no color type `Nope`. The color types are dot, packetType."), text);

            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P1\", \"marking\": \"1'pck\"}]}");
            assertTrue(text.contains("uses variables; a marking has only colors."), text);
        });
    }

    // ---------------------------------------------------------------- lenses

    @Test
    void fieldsOfOtherKindsOfNetsAreRefusedWithTheReason() throws Exception {
        PetriNetTab timed = TestTabs.load("intro-example.tapn");
        PetriNetTab colored = TestTabs.load("cpn-packet.tapn");
        PetriNetTab stochastic = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String text = refused(timed, "{\"operations\": [{\"op\": \"update\", \"target\": \"T1\", \"guard\": \"x = red\"}]}");
            assertEquals("Nothing was changed: Operation 1 (update): `guard` is only for colored nets; this is a timed-arc Petri net.", text);
            text = refused(timed, "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"C\", \"colors\": [\"a\"]}]}");
            assertEquals("Nothing was changed: Operation 1 (addColorType): addColorType is only for colored nets; this is a timed-arc Petri net.", text);
            text = refused(timed, "{\"operations\": [{\"op\": \"update\", \"target\": \"T1\", \"weight\": 2}]}");
            assertTrue(text.contains("`weight` on a transition is only for stochastic nets; this is a timed-arc Petri net."), text);
            text = refused(colored, "{\"operations\": [{\"op\": \"update\", \"target\": \"Enter\", \"distribution\": {\"type\": \"constant\", \"parameters\": {\"value\": 1}}}]}");
            assertTrue(text.contains("`distribution` is only for stochastic nets; this is a colored timed-arc Petri net."), text);
            text = refused(stochastic, "{\"operations\": [{\"op\": \"addTransition\", \"controllable\": false}]}");
            assertTrue(text.contains("`controllable` is only for games; this is a stochastic timed-arc Petri net."), text);
            text = refused(stochastic, "{\"operations\": [{\"op\": \"addPlace\", \"marking\": \"1'dot\"}]}");
            assertTrue(text.contains("`marking` is only for colored nets"), text);
        });
    }

    // ---------------------------------------------------------------- stochastic

    @Test
    void stochasticTransitionsTakeDistributionWeightAndFiringMode() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String text = oneStep(tab, "{\"operations\": ["
                + "{\"op\": \"addConstant\", \"name\": \"r\", \"value\": 0.25},"
                + "{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": {\"type\": \"uniform\", \"parameters\": {\"a\": 1, \"b\": 2}},"
                + " \"weight\": 2.5, \"firingMode\": \"Oldest\"},"
                + "{\"op\": \"addTransition\", \"name\": \"Leak\", \"distribution\": {\"type\": \"exponential\", \"parameters\": {\"rate\": \"r\"}}, \"weight\": \"inf\"}]}");
            assertTrue(text.contains("Added real constant r = 0.25."), text);
            assertTrue(text.contains("Produce: distribution normal(1.5,0.3) -> uniform(1.0,2.0), weight 1.0 -> 2.5, firing mode Random -> Oldest."), text);
            assertTrue(text.contains(", distribution exponential(r), weight inf."), text);
            String summary = summary(tab);
            assertTrue(summary.contains("Constants: r = 0.25"), summary);
            assertTrue(summary.contains("distribution uniform(1.0,2.0)  weight 2.5  firing oldest"), summary);
            assertTrue(summary.contains("distribution exponential(r)  weight inf"), summary);

            text = refused(tab, "{\"operations\": [{\"op\": \"deleteConstant\", \"name\": \"r\"}]}");
            assertTrue(text.contains("constant r is used: distribution of transition "), text);

            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": {\"type\": \"poisson\"}}]}");
            assertTrue(text.contains("distribution type `poisson` is not one of constant (value), uniform (a, b), exponential (rate), normal (mean, stddev), "
                + "gamma (shape, scale), erlang (shape, scale), discreteUniform (a, b), geometric (p), triangular (a, b, c), lognormal (logMean, logStddev), "
                + "custom (name, values?, randomStart?)."), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": {\"type\": \"normal\", \"parameters\": {\"mean\": 1}}}]}");
            assertTrue(text.contains("a normal distribution needs the parameters mean, stddev; `stddev` is missing."), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"distribution\": {\"type\": \"uniform\", \"parameters\": {\"a\": 3, \"b\": 2}}}]}");
            assertTrue(text.contains("the uniform distribution is invalid: it needs 0 <= a <= b."), text);
            text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Produce\", \"weight\": -1}]}");
            assertTrue(text.contains("a transition weight must be 0 or more."), text); // 0 is allowed, as in TAPAAL's editor
        });
    }

    // ---------------------------------------------------------------- games

    @Test
    void gameTransitionsCanBeMadeControllableOrNot() throws Exception {
        PetriNetTab tab = TestTabs.load("game-harddisk.tapn");
        TestTabs.runOnEdt(() -> {
            AtomicReference<TimedTransition> t1 = new AtomicReference<>();
            for (Template template : tab.allTemplates()) {
                if (template.model().getTransitionByName("T1") != null) t1.set(template.model().getTransitionByName("T1"));
            }
            assertTrue(t1.get().isUncontrollable());
            String component = t1.get().model().name();
            String text = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, t1.get()) + "\", \"controllable\": true},"
                + "{\"op\": \"addTransition\", \"component\": \"" + component + "\", \"name\": \"Env\", \"controllable\": false}]}");
            assertTrue(text.contains("T1 in " + component + ": now controllable.") || text.contains("T1: now controllable."), text);
            assertTrue(text.contains("Env in " + component), text);
            assertTrue(text.contains(", uncontrollable."), text);
            assertFalse(t1.get().isUncontrollable());
            assertTrue(t1.get().model().getTransitionByName("Env").isUncontrollable());
            assertTrue(summary(tab).contains("Env  uncontrollable") || summary(tab).matches("(?s).*Env\\s+uncontrollable.*"), summary(tab));
        });
    }
}
