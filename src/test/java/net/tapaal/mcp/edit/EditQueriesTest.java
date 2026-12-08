package net.tapaal.mcp.edit;

import dk.aau.cs.translations.ReductionOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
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
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static org.junit.jupiter.api.Assertions.*;

/** editQueries on real tabs of the example nets, headless. */
class EditQueriesTest {

    /** Calls a tool on {@code tab} with the JSON arguments, validated against the tool's schema as the server does. Call on the EDT. */
    @SuppressWarnings("unchecked")
    static ToolResult call(PetriNetTab tab, String toolName, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get(toolName);
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertEquals(List.of(), JsonSchema.validateArguments(schema, args));
        return tool.handler().call(args);
    }

    private static ToolResult ok(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolResult result = call(tab, "editQueries", argumentsJson);
        assertFalse(result.isError(), result.text());
        return result;
    }

    /** "uid name: text active" per query, in list order. */
    static List<String> queries(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        for (TAPNQuery q : tab.queries()) {
            lines.add(Ids.of(tab.network(), q) + " " + q.getName() + ": " + q.getQuery() + (q.isActive() ? "" : " inactive"));
        }
        return lines;
    }

    static TAPNQuery query(PetriNetTab tab, String name) {
        for (TAPNQuery q : tab.queries()) {
            if (q.getName().equals(name)) return q;
        }
        throw new AssertionError("no query " + name + " in " + queries(tab));
    }

    /** Asserts the call fails, leaves the queries and the undo history as they were, and returns the error text. */
    static String assertRefused(PetriNetTab tab, String toolName, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = TestTabs.snapshot(tab);
        List<String> queries = queries(tab);
        int steps = undo.undoableCount();
        ToolResult result = call(tab, toolName, argumentsJson);
        assertTrue(result.isError(), result.text());
        String header = "Net: " + tab.getTabTitle() + "\n";
        assertTrue(result.text().startsWith(header + "Nothing was changed: "), result.text());
        assertEquals(before, TestTabs.snapshot(tab));
        assertEquals(queries, queries(tab));
        assertEquals(steps, undo.undoableCount());
        return result.text().substring(header.length());
    }

    @Test
    void addIsOneUndoStepWithTheDialogsDefaults() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            StringBuilder answer = new StringBuilder();
            assertOneUndoableStep(tab, () -> answer.append(ok(tab,
                "{\"operations\": [{\"op\": \"add\", \"name\": \"Bound\", \"text\": \"AG P1 <= 2\"}]}").text()));

            TAPNQuery q = query(tab, "Bound");
            String uid = Ids.of(tab.network(), q);
            assertTrue(answer.toString().contains("Added query " + uid + " \"Bound\": AG IntroExample.P1 <= 2."), answer.toString());
            assertTrue(answer.toString().endsWith("No problems.\n"), answer.toString());
            assertEquals("AG IntroExample.P1 <= 2", q.getQuery());
            assertTrue(q.isActive());
            assertEquals(NewQuery.DEFAULT_CAPACITY, q.getCapacity());
            assertEquals(TAPNQuery.TraceOption.NONE, q.getTraceOption());
            assertEquals(TAPNQuery.SearchOption.HEURISTIC, q.getSearchOption());
            assertEquals(ReductionOption.VerifyDTAPN, q.getReductionOption());
            assertTrue(q.useSymmetry());
            assertTrue(q.useGCD());
            assertFalse(q.useTimeDarts());
            assertTrue(q.usePTrie());
            assertTrue(q.useOverApproximation());
            assertTrue(q.useReduction());
            assertTrue(q.isStubbornReductionEnabled());
            assertEquals(TAPNQuery.QueryCategory.CTL, q.getCategory());

            // undo and redo keep the uid
            tab.getUndoManager().undo();
            tab.getUndoManager().redo();
            assertEquals(uid, Ids.of(tab.network(), query(tab, "Bound")));

            // NetSummary (getModel) shows it
            String summary = NetSummary.model(NetDocument.fromTab(tab), net.tapaal.mcp.model.IdSource.forNetwork(tab.network()));
            assertTrue(summary.contains(uid) && summary.contains("AG IntroExample.P1 <= 2"), summary);
            String model = call(tab, "getModel", "{}").text();
            assertTrue(model.contains(uid) && model.contains("\"Bound\"") && model.contains("AG IntroExample.P1 <= 2"), model);
        });
    }

    @Test
    void asNameResolvesInLaterOperations() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "{\"operations\": ["
                + "{\"op\": \"add\", \"as\": \"b\", \"name\": \"Busy\", \"text\": \"EF IntroExample.P2 >= 1\"}, "
                + "{\"op\": \"update\", \"query\": \"b\", \"name\": \"Renamed\"}, "
                + "{\"op\": \"move\", \"query\": \"b\", \"to\": 0}]}").text();
            List<String> names = new ArrayList<>();
            tab.queries().forEach(q -> names.add(q.getName()));
            assertEquals(List.of("Renamed", "Target Reachable"), names);
            TAPNQuery q = query(tab, "Renamed");
            assertTrue(q.isActive());
            String uid = Ids.of(tab.network(), q);
            assertTrue(answer.contains("Added query " + uid + " \"Busy\": EF IntroExample.P2 >= 1."), answer);
            assertTrue(answer.contains("Changed query " + uid + " \"Renamed\": name \"Busy\" → \"Renamed\"."), answer);
            assertTrue(answer.contains("Moved query " + uid + " \"Renamed\" from position 1 to 0 (of 2)."), answer);
            assertTrue(answer.contains("Added: b → " + uid), answer);
        });
    }

    @Test
    void updateDeleteAndMoveAreOneUndoStepAndUndoRestoresOrderTextAndUids() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": ["
                + "{\"op\": \"add\", \"name\": \"One\", \"text\": \"EF Sender.Sender_A >= 1\"}, "
                + "{\"op\": \"add\", \"name\": \"Two\", \"text\": \"AG MediumA <= 3\"}]}");
            List<String> before = queries(tab);
            assertEquals(3, before.size(), before.toString());
            String original = Ids.of(tab.network(), tab.queries().iterator().next());

            UndoManager undo = tab.getUndoManager();
            int steps = undo.undoableCount();
            String answer = ok(tab, "{\"operations\": ["
                + "{\"op\": \"update\", \"query\": \"One\", \"text\": \"EF Sender.Sender_B >= 2\"}, "
                + "{\"op\": \"delete\", \"query\": \"" + original + "\"}, "
                + "{\"op\": \"move\", \"query\": \"Two\", \"before\": \"One\"}]}").text();
            assertEquals(steps + 1, undo.undoableCount());
            assertTrue(answer.contains("Deleted query " + original + " \"Violation of Behaviour\"."), answer);
            assertTrue(answer.contains("text EF Sender.Sender_A >= 1 → EF Sender.Sender_B >= 2"), answer);
            List<String> after = queries(tab);
            assertEquals(2, after.size());
            assertTrue(after.get(0).contains(" Two: AG MediumA <= 3"), after.toString());
            assertTrue(after.get(1).contains(" One: EF Sender.Sender_B >= 2"), after.toString());

            undo.undo();
            assertEquals(before, queries(tab));
            undo.redo();
            assertEquals(after, queries(tab));
        });
    }

    @Test
    void aParseErrorChangesNothingAndNamesTheOperation() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(tab, "editQueries", "{\"operations\": ["
                + "{\"op\": \"add\", \"name\": \"Fine\", \"text\": \"EF IntroExample.P1 >= 1\"}, "
                + "{\"op\": \"add\", \"name\": \"Broken\", \"text\": \"EF ((IntroExample.P1\"}]}");
            assertTrue(error.startsWith("Nothing was changed: Operation 2 (add): the query text `EF ((IntroExample.P1` does not parse: "), error);
        });
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(tab, "editQueries",
                "{\"operations\": [{\"op\": \"add\", \"name\": \"Live\", \"text\": \"AG !deadlock\"}]}");
            assertTrue(error.endsWith("A negation needs parentheses: !(deadlock), not(Sender.Buf > 2)."), error);
            ok(tab, "{\"operations\": [{\"op\": \"add\", \"name\": \"Live\", \"text\": \"AG !(deadlock)\"}]}");
        });
        org.junit.jupiter.api.Assertions.assertEquals("", EditQueries.negationHint("EF (P1 != 2 and !(deadlock))"));
    }

    @Test
    void aParseErrorInAStochasticNetSaysHowAnSmcQueryIsWritten() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(tab, "editQueries",
                "{\"operations\": [{\"op\": \"add\", \"name\": \"Empty\", \"text\": \"PF[<=10] (Store = 0)\"}]}");
            assertTrue(error.startsWith("Nothing was changed: Operation 1 (add): the query text `PF[<=10] (Store = 0)` does not parse: "), error);
            assertTrue(error.endsWith(" In a stochastic net the query text is F or G followed by a proposition, like F P = 0 or "
                + "G TAPN1.P <= 5; there is no PF, PG, E, A or [<=10] in the text: set the time or step bound with setQueryOptions "
                + "(smc.timeBound, smc.stepBound)."), error);
            // the forms the hint gives parse
            ok(tab, "{\"operations\": [{\"op\": \"add\", \"name\": \"Empty\", \"text\": \"F Store = 0\"}, "
                + "{\"op\": \"add\", \"name\": \"Bounded\", \"text\": \"G TAPN1.Store <= 5\"}]}");
        });
        // other nets do not get it
        PetriNetTab timed = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(timed, "editQueries",
                "{\"operations\": [{\"op\": \"add\", \"text\": \"PF[<=10] (P1 = 0)\"}]}");
            assertFalse(error.contains("stochastic"), error);
        });
    }

    @Test
    void unknownPlaceInQueryTextIsRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(tab, "editQueries",
                "{\"operations\": [{\"op\": \"update\", \"query\": \"Target Reachable\", \"text\": \"EF IntroExample.Nowhere >= 1\"}]}");
            assertTrue(error.startsWith("Nothing was changed: Operation 1 (update): the query `EF IntroExample.Nowhere >= 1` is refused: uses places"), error);
            assertTrue(error.contains("IntroExample.Nowhere"), error);
        });
    }

    @Test
    void refusalsListTheChoices() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String uid = Ids.of(tab.network(), tab.queries().iterator().next());
            String error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"delete\", \"query\": \"Nope\"}]}");
            assertEquals("Nothing was changed: Operation 1 (delete): there is no query `Nope`. The queries are " + uid + " \"Target Reachable\".", error);
            error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"text\": \"EF IntroExample.P1 >= 1\", \"category\": \"LTL\"}]}");
            assertTrue(error.contains("`category` is only for untimed nets"), error);
            error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"move\", \"query\": \"" + uid + "\", \"to\": 3}]}");
            assertTrue(error.contains("`to` must be a position from 0 to 0"), error);
            error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"delete\", \"query\": \"" + uid + "\"}, "
                + "{\"op\": \"update\", \"query\": \"" + uid + "\", \"name\": \"X\"}]}");
            assertTrue(error.contains("Operation 2 (update): query " + uid + " was deleted by an earlier operation of this call."), error);
        });
    }

    @Test
    void duplicateNamesAreAllowedWithAWarning() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "{\"operations\": [{\"op\": \"add\", \"name\": \"Target Reachable\", \"text\": \"EF IntroExample.P3 >= 1\"}]}").text();
            assertTrue(answer.contains("Warning: queries "), answer);
            assertTrue(answer.contains("are all named \"Target Reachable\""), answer);
        });
    }

    @Test
    void untimedNetsGetCtlOrLtlQueriesForVerifyPn() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "{\"operations\": ["
                + "{\"op\": \"add\", \"name\": \"Some\", \"text\": \"EF comp1.RKIP >= 2\"}, "
                + "{\"op\": \"add\", \"name\": \"Lin\", \"category\": \"LTL\", \"text\": \"A F comp1.RKIP >= 1\"}]}").text();
            TAPNQuery ctl = query(tab, "Some");
            assertEquals(TAPNQuery.QueryCategory.CTL, ctl.getCategory());
            assertEquals(ReductionOption.VerifyPN, ctl.getReductionOption());
            assertEquals(TAPNQuery.SearchOption.RANDOMHEURISTIC, ctl.getSearchOption());
            assertTrue(ctl.isQueryReductionEnabled());
            assertTrue(ctl.isTarjan());
            TAPNQuery ltl = query(tab, "Lin");
            assertEquals(TAPNQuery.QueryCategory.LTL, ltl.getCategory());
            assertEquals(TAPNQuery.SearchOption.HEURISTIC, ltl.getSearchOption());
            assertTrue(answer.contains("(LTL)"), answer);
            assertTrue(answer.endsWith("No problems.\n"), answer);

            String error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"text\": \"EF comp1.NoSuchTransition\"}]}");
            assertTrue(error.contains("is refused: uses places or transitions that are not in the net"), error);
        });
    }

    @Test
    void defaultNamesAreNumbered() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "{\"operations\": [{\"op\": \"add\", \"text\": \"EF IntroExample.P1 >= 1\"}]}").text();
            Matcher m = Pattern.compile("Added query (q\\d+) \"Query 2\"").matcher(answer);
            assertTrue(m.find(), answer);
        });
    }

    @Test
    void aStochasticDeadlockQueryIsSavedSoTapaalCanLoadIt() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult added = call(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Dead\", \"text\": \"F deadlock\"}]}");
            assertFalse(added.isError(), added.text());
            assertInstanceOf(dk.aau.cs.TCTL.TCTLDeadlockNode.class, ((dk.aau.cs.TCTL.LTLFNode) query(tab, "Dead").getProperty()).getProperty(),
                "deadlock, not a transition named deadlock");
            String xml = NetDocument.fromTab(tab).toXml();
            var loaded = new dk.aau.cs.io.TapnXmlLoader().load(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertTrue(loaded.getMessages().isEmpty(), loaded.getMessages().toString());
            assertTrue(loaded.queries().stream().anyMatch(q -> q.getName().equals("Dead") && q.getQuery().equals("F deadlock")),
                loaded.queries().toString());
        });
    }
}
