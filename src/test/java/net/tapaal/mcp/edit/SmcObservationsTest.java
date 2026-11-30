package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.verification.observations.Observation;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static net.tapaal.mcp.edit.EditQueriesTest.query;
import static org.junit.jupiter.api.Assertions.*;

/** SMC observations of stochastic queries through getQueryOptions and setQueryOptions, headless. */
class SmcObservationsTest {
    private static final String QUERY = "Stays under capacity";

    private static String observe(PetriNetTab tab, String query, String operationsJson) throws Exception {
        ToolResult result = call(tab, "setQueryOptions", "{\"query\": \"" + query + "\", \"observations\": " + operationsJson + "}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String refused(PetriNetTab tab, String query, String operationsJson) throws Exception {
        TAPNQuery q = query(tab, query);
        List<String> before = observations(q);
        String text = assertRefused(tab, "setQueryOptions", "{\"query\": \"" + query + "\", \"observations\": " + operationsJson + "}");
        assertEquals(before, observations(q));
        return text;
    }

    /** "name: expression enabled" per observation, in order. */
    private static List<String> observations(TAPNQuery q) {
        List<String> out = new ArrayList<>();
        for (Observation o : q.getSmcSettings().getObservations()) out.add(o + " " + o.isEnabled());
        return out;
    }

    @Test
    void addChangeAndDeleteAreEachOneUndoStepWithUndoAndRedo() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            TAPNQuery q = query(tab, QUERY);
            String none = call(tab, "getQueryOptions", "{\"query\": \"" + QUERY + "\"}").text();
            assertTrue(none.contains("Observations: none (add them with setQueryOptions' observations)"), none);
            int steps = undo.undoableCount();

            String added = observe(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Stock\", \"expression\": \"TAPN1.Store\"}, "
                + "{\"op\": \"add\", \"name\": \"Mixed total\", \"expression\": \"2 * TAPN1.Store + TAPN1.Waste\", \"enabled\": false}]");
            assertTrue(added.contains("Added observation \"Stock\": TAPN1.Store to query q"), added);
            assertTrue(added.contains("Added observation \"Mixed total\": "), added);
            assertTrue(added.contains("(not monitored) to query"), added);
            assertFalse(added.contains("Changed query"), added);
            assertEquals(steps + 1, undo.undoableCount());
            List<String> afterAdd = observations(q);
            assertEquals(2, afterAdd.size());
            assertEquals("Stock: TAPN1.Store true", afterAdd.get(0));
            assertTrue(afterAdd.get(1).startsWith("Mixed total: ") && afterAdd.get(1).endsWith(" false"), afterAdd.toString());

            String shown = call(tab, "getQueryOptions", "{\"query\": \"" + QUERY + "\"}").text();
            assertTrue(shown.contains("Observations (2; change them with setQueryOptions' observations):\n  \"Stock\": TAPN1.Store\n"), shown);
            assertTrue(shown.contains("(not monitored)"), shown);
            String model = call(tab, "getModel", "{}").text();
            assertTrue(model.contains("2 observations"), model);

            String changed = observe(tab, QUERY, "[{\"op\": \"update\", \"name\": \"Stock\", \"newName\": \"Stock level\", "
                + "\"expression\": \"TAPN1.Store - 1\"}, {\"op\": \"update\", \"name\": \"Mixed total\", \"enabled\": true}]");
            assertTrue(changed.contains("Changed observation \"Stock\" of query q"), changed);
            assertTrue(changed.contains("name \"Stock\" → \"Stock level\"; expression TAPN1.Store → TAPN1.Store - 1"), changed);
            assertTrue(changed.contains("Changed observation \"Mixed total\"") && changed.contains("monitored off → on"), changed);
            assertEquals(steps + 2, undo.undoableCount());
            List<String> afterChange = observations(q);
            assertTrue(afterChange.get(0).startsWith("Stock level: TAPN1.Store - 1"), afterChange.toString());
            assertTrue(afterChange.get(1).endsWith(" true"), afterChange.toString());

            String deleted = observe(tab, QUERY, "[{\"op\": \"delete\", \"name\": \"Stock level\"}]");
            assertTrue(deleted.contains("Deleted observation \"Stock level\""), deleted);
            assertEquals(steps + 3, undo.undoableCount());
            assertEquals(1, observations(q).size());

            undo.undo();
            assertEquals(afterChange, observations(q));
            undo.undo();
            assertEquals(afterAdd, observations(q));
            undo.undo();
            assertEquals(List.of(), observations(q));
            undo.redo();
            assertEquals(afterAdd, observations(q));
            undo.redo();
            assertEquals(afterChange, observations(q));

            // options and observations together are one step
            String both = call(tab, "setQueryOptions", "{\"query\": \"" + QUERY + "\", \"options\": {\"smc.timeBound\": 50}, "
                + "\"observations\": [{\"op\": \"delete\", \"name\": \"Mixed total\"}]}").text();
            assertTrue(both.contains("smc.timeBound 100 → 50") && both.contains("Deleted observation \"Mixed total\""), both);
            assertEquals(steps + 3, undo.undoableCount());
            undo.undo();
            assertEquals(100, q.getSmcSettings().timeBound);
            assertEquals(afterChange, observations(q));
        });
    }

    @Test
    void invalidNamesExpressionsAndNonStochasticQueriesAreRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            observe(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Stock\", \"expression\": \"TAPN1.Store\"}]");
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Stock\", \"expression\": \"TAPN1.Waste\"}]")
                .contains("an observation named \"Stock\" already exists"));
            // all or none: the first add is taken back with the refused second one
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Waste\", \"expression\": \"TAPN1.Waste\"}, "
                + "{\"op\": \"update\", \"name\": \"Waste\", \"newName\": \"Stock\"}]").contains("Observation operation 2 (update)"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"a  b\", \"expression\": \"TAPN1.Waste\"}]")
                .contains("the observation name `a  b` is invalid"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"x-y\", \"expression\": \"TAPN1.Waste\"}]")
                .contains("is invalid"));
            String parse = refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Bad\", \"expression\": \"TAPN1.Store +\"}]");
            assertTrue(parse.contains("the expression `TAPN1.Store +` does not parse") && parse.contains("Component.Place"), parse);
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Bad\", \"expression\": \"TAPN1.Nowhere\"}]")
                .contains("names a place that does not exist"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Bad\", \"expression\": \"Nonet.Store\"}]")
                .contains("names a place that does not exist"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Bad\", \"expression\": \"TAPN1.Store.red\"}]")
                .contains("but the net is not colored"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Bad\"}]").contains("`expression` is missing"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"update\", \"name\": \"Nope\", \"enabled\": false}]")
                .contains("no observation \"Nope\"; the query's observations are \"Stock\""));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"update\", \"name\": \"Stock\"}]").contains("give newName, expression or enabled"));
            assertTrue(refused(tab, QUERY, "[{\"op\": \"delete\", \"name\": \"Stock\", \"expression\": \"TAPN1.Store\"}]")
                .contains("`expression` is not a field of delete"));
        });

        PetriNetTab timed = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String text = assertRefused(timed, "setQueryOptions", "{\"query\": \"Target Reachable\", \"observations\": "
                + "[{\"op\": \"add\", \"name\": \"A\", \"expression\": \"IntroExample.P1\"}]}");
            assertTrue(text.contains("observations are only for queries of stochastic nets (SMC)") && text.contains("is on a timed net"), text);
            assertFalse(call(timed, "getQueryOptions", "{\"query\": \"Target Reachable\"}").text().contains("Observations"));
        });
    }

    @Test
    void observationsSurviveSavingAndLoading() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            observe(tab, QUERY, "[{\"op\": \"add\", \"name\": \"Stock level\", \"expression\": \"2 * (TAPN1.Store + 1) - TAPN1.Waste\"}, "
                + "{\"op\": \"add\", \"name\": \"Waste\", \"expression\": \"TAPN1.Waste\", \"enabled\": false}]");
            List<String> made = observations(query(tab, QUERY));
            String xml = NetDocument.fromTab(tab).toXml();
            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            assertTrue(loaded.getMessages().isEmpty(), loaded.getMessages().toString());
            TAPNQuery reloaded = loaded.queries().stream().filter(q -> q.getName().equals(QUERY)).findFirst().orElseThrow();
            assertEquals(made, observations(reloaded));
        });
    }

    @Test
    void colorsOfAColoredStochasticNetAreChecked() throws Exception {
        String xml = Files.readString(Path.of("src/main/resources/Example nets/referendum-timed-colored.tapn"))
            .replace("isTimed=\"true\"/>", "isStochastic=\"true\" isTimed=\"true\"/>")
            .replaceAll("(?m)^\\s*<query .*/>\\s*$", "");
        PetriNetTab tab = TestTabs.onEdt(() -> PetriNetTab.createNewTabQuietly(
            new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "colored-stochastic", true, new ArrayList<>()));
        TestTabs.runOnEdt(() -> {
            assertTrue(tab.getLens().isColored() && tab.getLens().isStochastic());
            ToolResult added = call(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Votes\", "
                + "\"text\": \"F Referendum_timed_colored.voted_no >= 6\"}]}");
            assertFalse(added.isError(), added.text());
            String ok = observe(tab, "Votes", "[{\"op\": \"add\", \"name\": \"No votes\", \"expression\": \"Referendum_timed_colored.voted_no\"}, "
                + "{\"op\": \"add\", \"name\": \"First voter\", \"expression\": \"Referendum_timed_colored.voted_no.Voters1\"}]");
            assertTrue(ok.contains("Added observation \"First voter\": Referendum_timed_colored.voted_no.Voters1"), ok);
            String bad = refused(tab, "Votes", "[{\"op\": \"add\", \"name\": \"Nobody\", \"expression\": \"Referendum_timed_colored.voted_no.Nobody\"}]");
            assertTrue(bad.contains("gives color Nobody for place voted_no, which is not a color of its type Voters (Voters1, "), bad);
            String saved = NetDocument.fromTab(tab).toXml();
            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(saved.getBytes(StandardCharsets.UTF_8)));
            TAPNQuery reloaded = loaded.queries().stream().filter(q -> q.getName().equals("Votes")).findFirst().orElseThrow();
            assertEquals(observations(query(tab, "Votes")), observations(reloaded));
        });
    }
}
