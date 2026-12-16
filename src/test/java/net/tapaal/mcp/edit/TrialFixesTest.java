package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;
import pipe.gui.petrinet.PetriNetTab;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** The fixes of the bugs found in the hands-on trial of the editing tools, on real tabs, headless. */
class TrialFixesTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        Tool t = ToolCatalog.build(TestTabs.workspace(tab)).get(tool);
        return t.handler().call((Map<String, Object>) Json.parse(argumentsJson));
    }

    private static ToolResult ok(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        ToolResult result = call(tab, tool, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result;
    }

    // ---------------------------------------------------------------- 1: new queries save as TAPAAL loads them

    private static String save(TimedArcPetriNetNetwork network, Iterable<Template> templates, Iterable<TAPNQuery> queries, TAPNLens lens) throws Exception {
        TimedArcPetriNetNetworkWriter writer = new TimedArcPetriNetNetworkWriter(network, templates, queries, network.constants(), lens);
        writer.setWriteUids(true);
        return writer.savePNML().toString(StandardCharsets.UTF_8);
    }

    /** The attributes of the saved {@code <query>} named {@code name}. */
    private static Map<String, String> queryAttributes(String xml, String name) throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        NodeList queries = document.getElementsByTagName("query");
        for (int i = 0; i < queries.getLength(); i++) {
            Element query = (Element) queries.item(i);
            if (!query.getAttribute("name").equals(name)) continue;
            Map<String, String> attributes = new TreeMap<>();
            NamedNodeMap all = query.getAttributes();
            for (int j = 0; j < all.getLength(); j++) attributes.put(all.item(j).getNodeName(), all.item(j).getNodeValue());
            return attributes;
        }
        throw new AssertionError("no query " + name + " in the saved net");
    }

    /**
     * Adds a query with editQueries, saves the net, opens the saved file as TAPAAL does and saves it again: the query
     * must be saved the same both times (a query the dialog made is saved with the options TAPAAL gives it on loading),
     * with no option missing ("null") and a query type.
     */
    private static void assertNewQuerySavesStably(String example, String operation) throws Exception {
        PetriNetTab tab = TestTabs.load(example);
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [" + operation + "]}");
            String saved = save(tab.network(), tab.allTemplates(), tab.queries(), tab.getLens());
            Map<String, String> first = queryAttributes(saved, "Agent");
            assertFalse(first.containsValue("null"), example + ": " + first);
            assertNotEquals("Default", first.get("type"), example + ": " + first);
            if (first.containsKey("hashTableSize")) assertEquals("MB_16", first.get("hashTableSize"), example);
            if (first.containsKey("extrapolationOption")) assertEquals("AUTOMATIC", first.get("extrapolationOption"), example);

            LoadedModel reloaded = new TapnXmlLoader().load(new ByteArrayInputStream(saved.getBytes(StandardCharsets.UTF_8)));
            TAPNQuery made = EditQueriesTest.query(tab, "Agent");
            TAPNQuery loaded = reloaded.queries().stream().filter(q -> q.getName().equals("Agent")).findFirst()
                .orElseThrow(() -> new AssertionError(example + ": the saved query does not load: " + first + " " + reloaded.getMessages()));
            assertEquals(made.getCategory(), loaded.getCategory(), example);
            assertEquals(made.getHashTableSize(), loaded.getHashTableSize(), example);
            assertEquals(made.getExtrapolationOption(), loaded.getExtrapolationOption(), example);
            String again = save(reloaded.network(), reloaded.templates(), reloaded.queries(), reloaded.getLens());
            assertEquals(first, queryAttributes(again, "Agent"), example);
        });
    }

    @Test
    void newQueriesAreSavedWithTheOptionsTapaalLoads() throws Exception {
        assertNewQuerySavesStably("intro-example.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"AG P1 <= 2\"}");
        assertNewQuerySavesStably("intro-example.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EG IntroExample.P1 <= 2\"}");
        assertNewQuerySavesStably("ERK.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF comp1.RKIP >= 1\"}");
        assertNewQuerySavesStably("ERK.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"category\": \"LTL\", \"text\": \"A F comp1.RKIP >= 1\"}");
        assertNewQuerySavesStably("referendum-colored.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF !(deadlock)\"}");
        assertNewQuerySavesStably("cpn-packet.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF TAPN1.P3 > 0\"}");
        assertNewQuerySavesStably("game-harddisk.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"AG stream_requests.Fail <= 0\"}");
        assertNewQuerySavesStably("untimedGame.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"AG injection_components.p4_visited <= 1\"}");
        assertNewQuerySavesStably("stochastic-consumer-producer.tapn", "{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"F TAPN1.Store >= 3\"}");
    }

    // ---------------------------------------------------------------- 2: share and unshare keep invariant and marking

    /** What sharing or unsharing must keep: invariant, color invariants, tokens (color and age) and marking expression. */
    private static String state(TimedPlace p) {
        List<String> tokens = new ArrayList<>();
        for (TimedToken t : p.tokens()) tokens.add(t.getColor().getColorName() + "@" + t.age().stripTrailingZeros().toPlainString());
        tokens.sort(null);
        List<String> ctis = new ArrayList<>();
        for (ColoredTimeInvariant cti : p.getCtiList()) ctis.add(cti.toString());
        // an empty marking may be no expression or 0'dot (TAPAAL's own undo of making a place shared gives the latter)
        return "inv=" + p.invariant() + " ctis=" + ctis + " tokens=" + tokens + " count=" + p.numberOfTokens()
            + (tokens.isEmpty() ? "" : " expression=" + p.getTokensAsExpression());
    }

    private static void assertShareAndUnshareKeep(PetriNetTab tab, String component, String place) throws Exception {
        TimedArcPetriNet c = template(tab, component).model();
        String before = state(c.getPlaceByName(place));

        ok(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"" + component + "." + place + "\"}]}");
        assertTrue(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after share");
        tab.getUndoManager().undo();
        assertFalse(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after undoing share");
        tab.getUndoManager().redo();
        assertTrue(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after redoing share");

        ok(tab, "editNet", "{\"operations\": [{\"op\": \"unshare\", \"target\": \"" + component + "." + place + "\"}]}");
        assertFalse(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after unshare");
        tab.getUndoManager().undo();
        assertTrue(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after undoing unshare");
        tab.getUndoManager().redo();
        assertFalse(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after redoing unshare");

        // both in one call, and undoing that
        ok(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"" + component + "." + place + "\"}, "
            + "{\"op\": \"unshare\", \"target\": \"" + component + "." + place + "\"}]}");
        assertFalse(c.getPlaceByName(place).isShared());
        assertEquals(before, state(c.getPlaceByName(place)), "after share and unshare in one call");
        tab.getUndoManager().undo();
        assertEquals(before, state(c.getPlaceByName(place)), "after undoing share and unshare in one call");
    }

    @Test
    void shareUnshareAndRenameSayThatTheyRewroteTheQuery() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        String shared = ok(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"Sender.Sender_C\"}]}").text();
        assertTrue(shared.contains("\"Violation of Behaviour\" was rewritten to follow the change: "), shared);
        String formula = tab.queries().iterator().next().getProperty().toString();
        assertTrue(formula.contains("Sender_C") && !formula.contains("Sender.Sender_C"), formula);
        assertTrue(shared.contains(formula), shared);

        String unshared = ok(tab, "editNet", "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Sender_C\"}]}").text();
        assertTrue(unshared.contains("was rewritten to follow the change") && unshared.contains("Sender.Sender_C"), unshared);

        String renamed = ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Sender.Sender_C\", \"name\": \"Waiting\"}]}").text();
        assertTrue(renamed.contains("was rewritten to follow the change") && renamed.contains("Sender.Waiting"), renamed);

        String untouched = ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Sender.Sender_B\", \"tokens\": 2}]}").text();
        assertFalse(untouched.contains("rewritten"), untouched);
    }

    @Test
    void shareAndUnshareKeepTheInvariantAndTokens() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            assertEquals("<= 6", template(tab, "Sender").model().getPlaceByName("Sender_B").invariant().toString());
            assertShareAndUnshareKeep(tab, "Sender", "Sender_B");
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Sender.Sender_B\", \"tokens\": 2}]}");
            assertShareAndUnshareKeep(tab, "Sender", "Sender_B");
        });
    }

    @Test
    void shareAndUnshareKeepColoredInvariantsAndColoredTokens() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            TimedPlace voting = template(tab, "Referendum_timed_colored").model().getPlaceByName("voting");
            assertFalse(voting.getCtiList().isEmpty());
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"marking\": \"2'Voters1 + 1'Voters2@1\"}]}");
            assertShareAndUnshareKeep(tab, "Referendum_timed_colored", "voting");
        });
    }

    // ---------------------------------------------------------------- 3: no tool that does not exist is named

    @Test
    void theSimulationRefusalNamesNoMissingTool() {
        assertEquals("The net is in simulation mode, which you started: call stopSimulation first (it discards the run).", EditTransaction.IN_SIMULATION_BY_AGENT);
        assertEquals("The net is in simulation mode, which the user started: ask the user whether to stop the simulation; stopping discards the run.", EditTransaction.IN_SIMULATION_BY_USER);
        assertFalse(EditTransaction.VERIFYING.contains("stop it,"), EditTransaction.VERIFYING);
    }

    // ---------------------------------------------------------------- 4: valid choices mark elements added in the call

    @Test
    void choicesMarkElementsAddedInTheFailingCall() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult result = call(tab, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"X\"}, "
                + "{\"op\": \"addTransition\", \"name\": \"Y\"}, "
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Nope\", \"to\": \"Y\"}]}");
            assertTrue(result.isError(), result.text());
            assertTrue(result.text().contains("`Start`, "), result.text());
            assertTrue(result.text().contains("`X` (added in this call)"), result.text());
            assertFalse(result.text().contains("`Start` (added"), result.text());

            result = call(tab, "editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Extra\"}, "
                + "{\"op\": \"addPlace\", \"component\": \"Extra\", \"name\": \"Z\"}, "
                + "{\"op\": \"delete\", \"target\": \"Extra.Nope\"}]}");
            assertTrue(result.isError(), result.text());
            assertTrue(result.text().contains("`Z` (added in this call)"), result.text());

            result = call(tab, "editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Extra\"}, "
                + "{\"op\": \"addPlace\", \"component\": \"Nope\", \"name\": \"Z\"}]}");
            assertTrue(result.isError(), result.text());
            assertTrue(result.text().contains("`IntroExample`, `Extra` (added in this call)"), result.text());
        });
    }
}
