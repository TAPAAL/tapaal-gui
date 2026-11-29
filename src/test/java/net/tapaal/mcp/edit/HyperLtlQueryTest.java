package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static net.tapaal.mcp.edit.EditQueriesTest.query;
import static org.junit.jupiter.api.Assertions.*;

/** HyperLTL queries through editQueries and replaceText, on real tabs of the example nets, headless. */
class HyperLtlQueryTest {
    private static final String TEXT = "A T1 (A T2 (G (T1.comp1.RKIP = T2.comp1.RKIP)))";

    private static ToolResult ok(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        ToolResult result = call(tab, tool, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result;
    }

    /** What these edits change in a query: text, category, trace list and the options the dialog sets for HyperLTL. */
    private static String state(PetriNetTab tab) {
        StringBuilder out = new StringBuilder();
        for (TAPNQuery q : tab.queries()) {
            out.append(q.getName()).append(": ").append(q.getQuery()).append(' ').append(q.getCategory()).append(' ')
                .append(q.getTraceList()).append(' ').append(q.getSearchOption()).append(" tarjan ").append(q.isTarjan()).append('\n');
        }
        return out.toString();
    }

    @Test
    void aHyperLtlQueryIsAddedAsOneUndoStepWithTheDialogsOptions() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            String before = state(tab);
            int steps = undo.undoableCount();
            String answer = ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", "
                + "\"text\": \"" + TEXT + "\"}]}").text();
            assertTrue(answer.contains("(HyperLTL)"), answer);
            assertTrue(answer.endsWith("No problems.\n"), answer);
            TAPNQuery q = query(tab, "Hyper");
            assertEquals(TAPNQuery.QueryCategory.HyperLTL, q.getCategory());
            assertEquals(List.of("T1", "T2"), q.getTraceList());
            assertEquals(TAPNQuery.SearchOption.DFS, q.getSearchOption());
            assertFalse(q.isTarjan());
            assertEquals(steps + 1, undo.undoableCount());
            String after = state(tab);
            undo.undo();
            assertEquals(before, state(tab));
            undo.redo();
            assertEquals(after, state(tab));
        });
    }

    @Test
    void aHyperLtlQuerysTextIsChangedByEditQueriesAndReplaceText() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", \"text\": \"" + TEXT + "\"}]}");
            UndoManager undo = tab.getUndoManager();
            String before = state(tab);
            String answer = ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"Hyper\", "
                + "\"text\": \"A T1 (A T3 (F (T1.comp1.RKIP = T3.comp1.ERKPP)))\"}]}").text();
            assertTrue(answer.contains("traces T1, T2, T3"), answer);
            assertTrue(query(tab, "Hyper").getQuery().contains("T1.comp1.RKIP = T3.comp1.ERKPP"), query(tab, "Hyper").getQuery());
            assertEquals(List.of("T1", "T2", "T3"), query(tab, "Hyper").getTraceList());
            undo.undo();
            assertEquals(before, state(tab));
            undo.redo();

            ok(tab, "replaceText", "{\"target\": \"Hyper\", \"old\": \"T3.comp1.ERKPP\", \"new\": \"T3.comp1.RKIP\"}");
            assertTrue(query(tab, "Hyper").getQuery().contains("T1.comp1.RKIP = T3.comp1.RKIP"), query(tab, "Hyper").getQuery());
            assertEquals(TAPNQuery.QueryCategory.HyperLTL, query(tab, "Hyper").getCategory());
        });
    }

    @Test
    void invalidHyperLtlIsRefusedWithTheReason() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            String add = "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", \"text\": \"%s\"}]}";
            String error = assertRefused(tab, "editQueries", add.formatted("A T1 (G (T1.comp1.RKIP >"));
            assertTrue(error.contains("does not parse") && error.contains("column"), error);
            error = assertRefused(tab, "editQueries", add.formatted("A T1 (E T2 (G (T1.comp1.RKIP = T2.comp1.RKIP)))"));
            assertTrue(error.contains("cannot alternate between A and E"), error);
            error = assertRefused(tab, "editQueries", add.formatted("A T1 (G (T2.comp1.RKIP = 1))"));
            assertTrue(error.contains("no quantifier"), error);
            error = assertRefused(tab, "editQueries", add.formatted("A T1 (G (T1.comp1.NoSuchPlace = 1))"));
            assertTrue(error.contains("not in the net"), error);
            // all or none: a valid operation before the refused one is not kept
            error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Fine\", \"text\": \"EF comp1.RKIP >= 1\"}, "
                + "{\"op\": \"add\", \"category\": \"HyperLTL\", \"text\": \"A T1 (A T1 (G T1.comp1.RKIP = 1))\"}]}");
            assertTrue(error.contains("Operation 2"), error);

            ok(tab, "editQueries", add.formatted(TEXT));
            error = assertRefused(tab, "replaceText", "{\"target\": \"Hyper\", \"old\": \"A T2\", \"new\": \"E T2\"}");
            assertTrue(error.contains("cannot alternate"), error);
        });
        PetriNetTab timed = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(timed, "editQueries", "{\"operations\": [{\"op\": \"add\", \"category\": \"HyperLTL\", \"text\": \"" + TEXT + "\"}]}");
            assertTrue(error.contains("only for untimed nets"), error);
        });
        PetriNetTab game = TestTabs.load("untimedGame.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(game, "editQueries", "{\"operations\": [{\"op\": \"add\", \"category\": \"HyperLTL\", \"text\": \"" + TEXT + "\"}]}");
            assertTrue(error.contains("not for games"), error);
        });
    }

    @Test
    void hyperLtlNamesAreNeverShortenedAndParseErrorsSaySo() throws Exception {
        assertTrue(EditQueries.DESCRIPTION.contains("names are never shortened: every place is Trace.Component.Place and every "
            + "transition Trace.Component.Transition"), EditQueries.DESCRIPTION);
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            String hint = "in HyperLTL names are never shortened";
            // a short name (unique in the net) works in CTL, but HyperLTL's grammar needs Trace.Component.Place
            String error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"category\": \"HyperLTL\", "
                + "\"text\": \"A T1 (G (T1.RKIP = 1))\"}]}");
            assertTrue(error.contains("does not parse") && error.contains(hint), error);
            // the parser has no implication and blames the inner quantifier, so the hint names the missing ->
            error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"category\": \"HyperLTL\", "
                + "\"text\": \"A T1 (A T2 ((G (T1.comp1.RKIP = T2.comp1.RKIP)) -> (G (T1.comp1.ERK = T2.comp1.ERK))))\"}]}");
            assertTrue(error.contains("does not parse") && error.contains("there is no -> or <->, so write a -> b as !a or b"), error);
            error = assertRefused(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"text\": \"EF (RKIP >\"}]}");
            assertTrue(error.contains("does not parse") && !error.contains(hint), error);

            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", \"text\": \"" + TEXT + "\"}]}");
            error = assertRefused(tab, "replaceText", "{\"target\": \"Hyper\", \"old\": \"T2.comp1.RKIP\", \"new\": \"T2.RKIP\"}");
            assertTrue(error.contains("does not parse") && error.contains(hint), error);
        });
    }

    @Test
    void aHyperLtlQuerySurvivesSavingAndLoading() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", \"text\": \"" + TEXT + "\"}]}");
            TAPNQuery made = query(tab, "Hyper");
            String xml = NetDocument.fromTab(tab).toXml();
            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            assertTrue(loaded.getMessages().isEmpty(), loaded.getMessages().toString());
            TAPNQuery back = loaded.queries().stream().filter(q -> q.getName().equals("Hyper")).findFirst()
                .orElseThrow(() -> new AssertionError("the HyperLTL query does not load"));
            assertEquals(made.getQuery(), back.getQuery());
            assertEquals(TAPNQuery.QueryCategory.HyperLTL, back.getCategory());
            assertEquals(made.getTraceList(), back.getTraceList());
            assertEquals(made.getSearchOption(), back.getSearchOption());
            assertEquals(made.isTarjan(), back.isTarjan());
        });
    }
}
