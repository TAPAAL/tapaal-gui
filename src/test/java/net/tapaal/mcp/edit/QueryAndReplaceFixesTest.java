package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.IntBound;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.translations.ReductionOption;
import net.tapaal.gui.petrinet.verification.EngineFeature;
import net.tapaal.gui.petrinet.verification.EngineSupportOptions;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.query;
import static org.junit.jupiter.api.Assertions.*;

/** The second phase-2 review's findings on queries, constants, replacing and shared elements, on real tabs, headless. */
class QueryAndReplaceFixesTest {

    private static ToolResult ok(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        ToolResult result = EditQueriesTest.call(tab, tool, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result;
    }

    private static ToolResult ok(PetriNetTab tab, String tool, Map<String, Object> args) throws Exception {
        ToolResult result = ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call(args);
        assertFalse(result.isError(), result.text());
        return result;
    }

    private static List<String> names(PetriNetTab tab) {
        List<String> names = new ArrayList<>();
        tab.queries().forEach(q -> names.add(q.getName()));
        return names;
    }

    private static List<TAPNQuery> list(PetriNetTab tab) {
        List<TAPNQuery> queries = new ArrayList<>();
        tab.queries().forEach(queries::add);
        return queries;
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    /** The model XML a reading tool answers with, without the "Net: ..." line. */
    private static String xml(PetriNetTab tab, String tool, Map<String, Object> args) throws Exception {
        String answer = ok(tab, tool, args).text();
        return answer.substring(answer.indexOf('\n') + 1);
    }

    // ---------------------------------------------------------------- H-1: undo keeps the user's later query changes

    @Test
    void undoAndRedoOfEditQueriesKeepQueriesTheUserAddedOrEditedSince() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF IntroExample.P1 >= 1\"}, "
                + "{\"op\": \"update\", \"query\": \"Target Reachable\", \"name\": \"Renamed\"}]}");
            assertEquals(List.of("Renamed", "Agent"), names(tab));
            TAPNQuery renamed = query(tab, "Renamed");

            // the user adds a query and edits the renamed one in the dialog: neither is an undo step
            TAPNQuery users = renamed.copy();
            users.setName("Users");
            tab.getQueryPane().addQuery(users);
            TAPNQuery edited = renamed.copy();
            edited.setName("Edited");
            edited.setUid(renamed.getUid());
            List<TAPNQuery> queries = list(tab);
            queries.set(queries.indexOf(renamed), edited);
            tab.getQueryPane().setQueries(queries);

            tab.getUndoManager().undo();
            assertEquals(List.of("Edited", "Users"), names(tab));
            assertSame(edited, list(tab).get(0));
            assertSame(users, list(tab).get(1));

            tab.getUndoManager().redo();
            assertEquals(List.of("Edited", "Agent", "Users"), names(tab));
            assertSame(edited, list(tab).get(0));
        });
    }

    @Test
    void undoPutsDeletedAndMovedQueriesBackAroundAQueryTheUserAdded() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"B\", \"text\": \"EF IntroExample.P1 >= 1\"}, "
                + "{\"op\": \"add\", \"name\": \"C\", \"text\": \"EF IntroExample.P2 >= 1\"}, "
                + "{\"op\": \"update\", \"query\": \"Target Reachable\", \"name\": \"A\"}]}");
            assertEquals(List.of("A", "B", "C"), names(tab));
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"move\", \"query\": \"C\", \"before\": \"A\"}, {\"op\": \"delete\", \"query\": \"B\"}]}");
            assertEquals(List.of("C", "A"), names(tab));

            TAPNQuery users = query(tab, "A").copy();
            users.setName("U");
            tab.getQueryPane().addQuery(users);

            tab.getUndoManager().undo();
            assertEquals(List.of("A", "B", "C", "U"), names(tab));
            tab.getUndoManager().redo();
            assertEquals(List.of("C", "A", "U"), names(tab));
        });
    }

    // ---------------------------------------------------------------- M-1 / L-10: active is TAPAAL's to derive

    @Test
    void activeIsNoFieldOfEditQueriesAndComponentActivationUpdatesQueriesInTheSameStep() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            assertFalse(EditQueries.SCHEMA.contains("\"active\""));
            assertFalse(EditQueries.DESCRIPTION.contains("active?"));
            ToolResult refused = ToolCatalog.build(TestTabs.workspace(tab)).get("editQueries").handler().call(Map.of("operations",
                List.of(Map.of("op", "add", "text", "EF Sender.Sender_A >= 1", "active", false))));
            assertTrue(refused.isError());
            assertTrue(refused.text().contains("`active` is not a field of add"), refused.text());

            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Uses Sender\", \"text\": \"EF Sender.Sender_A >= 1\"}]}");
            TAPNQuery q = query(tab, "Uses Sender");
            assertTrue(q.isActive());
            String sender = uid(tab, tab.network().getTAPNByName("Sender"));

            UndoManager undo = tab.getUndoManager();
            int steps = undo.undoableCount();
            String answer = ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + sender + "\", \"active\": false}]}").text();
            assertEquals(steps + 1, undo.undoableCount());
            assertFalse(q.isActive());
            assertTrue(answer.contains("query " + uid(tab, q) + " \"Uses Sender\" now inactive"), answer);

            undo.undo();
            assertTrue(q.isActive());
            assertTrue(tab.network().getTAPNByName("Sender").isActive());
            undo.redo();
            assertFalse(q.isActive());
        });
    }

    // ---------------------------------------------------------------- M-2: EF and EG on games

    @Test
    void efAndEgQueriesAreRefusedOnGames() throws Exception {
        PetriNetTab tab = TestTabs.load("game-harddisk.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(tab, "editQueries",
                "{\"operations\": [{\"op\": \"add\", \"text\": \"EF stream_requests.Fail >= 1\"}]}");
            assertTrue(error.contains("EF and EG queries are not supported for games"), error);
            error = assertRefused(tab, "replaceText", "{\"target\": \"Never Fail\", \"old\": \"AG\", \"new\": \"EG\"}");
            assertTrue(error.contains("EF and EG queries are not supported for games"), error);
        });
    }

    // ---------------------------------------------------------------- M-3: options follow the query text

    @Test
    void aNewTextGetsAnEngineThatSupportsItAndUndoRestoresTheOptions() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = query(tab, "Target Reachable");
            // the user picked verifytapn, which cannot verify EG, and breadth-first search
            q.setReductionOption(ReductionOption.VerifyTAPN);
            q.setSearchOption(TAPNQuery.SearchOption.BFS);
            assertFalse(EngineSupportOptions.fromReductionOption(ReductionOption.VerifyTAPN).supports(EngineFeature.EG_OR_AF));

            String answer = ok(tab, "replaceText", "{\"target\": \"Target Reachable\", \"old\": \"EF\", \"new\": \"EG\"}").text();
            assertTrue(q.getQuery().startsWith("EG "), q.getQuery());
            ReductionOption engine = q.getReductionOption();
            assertNotEquals(ReductionOption.VerifyTAPN, engine);
            assertTrue(EngineSupportOptions.fromReductionOption(engine).supports(EngineFeature.EG_OR_AF), engine.toString());
            assertNotEquals(TAPNQuery.SearchOption.BFS, q.getSearchOption());
            assertTrue(answer.contains("Options adjusted as the query dialog does: engine VerifyTAPN → " + engine), answer);

            tab.getUndoManager().undo();
            assertTrue(q.getQuery().startsWith("EF "), q.getQuery());
            assertEquals(ReductionOption.VerifyTAPN, q.getReductionOption());
            assertEquals(TAPNQuery.SearchOption.BFS, q.getSearchOption());
            tab.getUndoManager().redo();
            assertEquals(engine, q.getReductionOption());

            // editQueries adjusts the same way
            tab.getUndoManager().undo();
            String updated = ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"Target Reachable\", "
                + "\"text\": \"EG IntroExample.Target = 1\"}]}").text();
            assertEquals(engine, q.getReductionOption());
            assertTrue(updated.contains("engine VerifyTAPN → " + engine), updated);
            tab.getUndoManager().undo();
            assertEquals(ReductionOption.VerifyTAPN, q.getReductionOption());
            assertEquals(TAPNQuery.SearchOption.BFS, q.getSearchOption());
        });
    }

    // ---------------------------------------------------------------- M-5: fresh bounds for a constant's new value

    @Test
    void replaceTextChecksAConstantAgainstBoundsRebuiltAfterTheUsersUndo() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedInputArc arc = tab.network().allTemplates().get(0).inputArcs().iterator().next();
            String arcUid = uid(tab, arc);
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"c\", \"value\": 3}]}");
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arcUid + "\", \"weight\": \"c\"}]}");
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arcUid + "\", \"weight\": 1}]}");
            // the bounds now say c is unused; the user's undo puts the weight c back without rebuilding them
            tab.getUndoManager().undo();
            assertEquals("c", arc.getWeight().nameForSaving(true));

            String error = assertRefused(tab, "replaceText", "{\"target\": \"c\", \"old\": \"3\", \"new\": \"0\"}");
            assertTrue(error.contains("it must be from 1 to "), error);
        });
    }

    // ---------------------------------------------------------------- L-2 / L-3: constants

    @Test
    void integerConstantsAreKeptSortedAndRealOnesNeedAStochasticNet() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"zz\", \"value\": 1}, "
                + "{\"op\": \"addConstant\", \"name\": \"aa\", \"value\": 2}]}");
            List<String> names = new ArrayList<>();
            for (Constant c : tab.network().constants()) names.add(c.name());
            assertEquals(List.of("aa", "zz"), names);

            String error = assertRefused(tab, "editNet", "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"r\", \"value\": 5, \"real\": true}]}");
            assertTrue(error.contains("real: true makes a real constant, but real constants exist only in stochastic nets"), error);
        });
    }

    // ---------------------------------------------------------------- L-4: a color type not named after its color

    @Test
    void aColorTypeCannotBeRenamedToOneOfItsColors() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            String error = assertRefused(tab, "editNet", "{\"operations\": [{\"op\": \"updateColorType\", \"name\": \"packetType\", \"newName\": \"web\"}]}");
            assertTrue(error.contains("color type packetType cannot be named `web`: it has a color of that name."), error);
        });
    }

    // ---------------------------------------------------------------- L-9: per-color invariants

    @Test
    void aTokenAgeMustSatisfyItsColorsInvariant() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"Ab\", \"colors\": [\"a\", \"b\"]}, "
                + "{\"op\": \"addPlace\", \"name\": \"Aged\", \"type\": \"Ab\"}]}");
            TimedPlace place = null;
            for (TimedArcPetriNet c : tab.network().allTemplates()) {
                if (c.getPlaceByName("Aged") != null) place = c.getPlaceByName("Aged");
            }
            ColorType ab = tab.network().getColorTypeByName("Ab");
            Color a = ab.getColorByName("a");
            place.setCtiList(new ArrayList<>(List.of(new ColoredTimeInvariant(true, new IntBound(2), a))));
            String uid = uid(tab, place);

            String error = assertRefused(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid + "\", \"marking\": \"1'a@5\"}]}");
            assertTrue(error.contains("age 5 of color a breaks the place's invariant"), error);
            assertTrue(error.contains("for that color"), error);
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid + "\", \"marking\": \"1'a@2 + 1'b@5\"}]}");
        });
    }

    // ---------------------------------------------------------------- M-6 / L-6 / L-5: replacing

    @Test
    void replaceModelReportsKeptUidsWithANewName() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String target = uid(tab, tab.network().allTemplates().get(0).getPlaceByName("Target"));
            String changed = xml(tab, "getModel", Map.of("format", "xml")).replace("\"Target\"", "\"Goal\"");
            String answer = ok(tab, "replaceModel", Map.of("xml", changed)).text();
            assertTrue(answer.contains("uid " + target + " now names Goal (was Target)."), answer);
        });
    }

    @Test
    void aTransportArcWithBothEndsRenamedKeepsItsUidUnreported() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-transport.tapn");
        TestTabs.runOnEdt(() -> {
            TransportArc arc = null;
            for (TimedArcPetriNet c : tab.network().allTemplates()) {
                for (TransportArc t : c.transportArcs()) {
                    if (arc == null && !t.source().isShared() && !t.destination().isShared() && t.source() != t.destination()) arc = t;
                }
            }
            assertNotNull(arc);
            String arcUid = uid(tab, arc);
            String from = arc.source().name();
            String to = arc.destination().name();
            String transition = arc.transition().name();
            String changed = xml(tab, "getModel", Map.of("format", "xml"))
                .replace("\"" + from + "\"", "\"" + from + "_new\"").replace("\"" + to + "\"", "\"" + to + "_new\"");
            String answer = ok(tab, "replaceModel", Map.of("xml", changed)).text();
            assertFalse(answer.contains("New uids"), answer);
            assertTrue(answer.contains("now names " + from + "_new (was " + from + ")."), answer);
            TransportArc after = null;
            for (TimedArcPetriNet c : tab.network().allTemplates()) {
                for (TransportArc t : c.transportArcs()) {
                    if (t.source().name().equals(from + "_new") && t.transition().name().equals(transition)) after = t;
                }
            }
            assertNotNull(after);
            assertEquals(arcUid, uid(tab, after));
        });
    }

    @Test
    void replaceComponentKeepsAnUnreadableQueryAsACopySoUndoRestoresTheOriginal() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery original = query(tab, "Target Reachable");
            ReductionOption engine = original.getReductionOption();
            String component = xml(tab, "getComponent", Map.of("component", "IntroExample", "format", "xml"));
            ok(tab, "replaceComponent", Map.of("component", "IntroExample", "xml", component.replace("\"Target\"", "\"Goal\"")));

            TAPNQuery kept = query(tab, "Target Reachable");
            assertNotSame(original, kept);
            assertEquals(original.getUid(), kept.getUid());
            assertEquals(original.getQuery(), kept.getQuery());
            assertEquals(original.getSearchOption(), kept.getSearchOption());
            assertEquals(original.isSiphontrapEnabled(), kept.isSiphontrapEnabled());
            // what TAPAAL's check after loading would adjust stays with the copy
            kept.setReductionOption(ReductionOption.VerifyTAPN);

            tab.getUndoManager().undo();
            assertSame(original, query(tab, "Target Reachable"));
            assertEquals(engine, original.getReductionOption());
        });
    }

    // ---------------------------------------------------------------- shared elements in colored and stochastic nets

    /** Shares {@code transition} with a new transition in a new component, under the name {@code shared}. */
    private static SharedTransition shareWithNewComponent(PetriNetTab tab, String transition, String shared) throws Exception {
        ok(tab, "editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Other\"}, "
            + "{\"op\": \"addTransition\", \"component\": \"Other\", \"name\": \"Twin\"}, "
            + "{\"op\": \"share\", \"target\": \"" + transition + "\", \"sharedName\": \"" + shared + "\"}, "
            + "{\"op\": \"share\", \"target\": \"Other.Twin\", \"sharedName\": \"" + shared + "\"}]}");
        SharedTransition s = tab.network().getSharedTransitionByName(shared);
        assertEquals(2, s.transitions().size());
        return s;
    }

    @Test
    void aSharedTransitionsDistributionAndWeightReachEveryCopy() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            SharedTransition s = shareWithNewComponent(tab, "Produce", "Shared");
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, s) + "\", "
                + "\"distribution\": {\"type\": \"uniform\", \"parameters\": {\"a\": 1, \"b\": 2}}, \"weight\": 2.5}]}");
            for (TimedTransition t : s.transitions()) {
                assertEquals("uniform(1.0,2.0)", t.getDistribution().summary(), t.model().name());
                assertEquals("2.5", t.getWeight().nameForSaving(true), t.model().name());
            }
        });
    }

    @Test
    void aSharedTransitionsGuardReachesEveryCopy() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            SharedTransition s = shareWithNewComponent(tab, "Forward", "Shared");
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, s) + "\", \"guard\": \"pck != web\"}]}");
            for (TimedTransition t : s.transitions()) {
                assertNotNull(t.getGuard(), t.model().name());
                assertEquals("pck != web", t.getGuard().toString(), t.model().name());
            }
        });
    }

    /** "component: arc ends expression" for every arc at a place named {@code place}, and the place's marking and color invariants. */
    private static List<String> around(PetriNetTab tab, String place) {
        List<String> lines = new ArrayList<>();
        for (TimedArcPetriNet c : tab.network().allTemplates()) {
            for (TimedInputArc a : c.inputArcs()) {
                if (a.source().name().equals(place)) lines.add(c.name() + ": " + place + " -> " + a.destination().name() + " " + a.getArcExpression());
            }
            for (TimedOutputArc a : c.outputArcs()) {
                if (a.destination().name().equals(place)) lines.add(c.name() + ": " + a.source().name() + " -> " + place + " " + a.getExpression());
            }
            TimedPlace p = c.getPlaceByName(place);
            if (p != null) lines.add(c.name() + ": " + place + " type " + p.getColorType().getName() + " marking " + p.getTokensAsExpression()
                + " tokens " + p.tokens() + " cti " + p.getCtiList());
        }
        return lines;
    }

    @Test
    void aSharedPlacesNewTypeResetsItsArcsInEveryComponentAndUndoRestoresThemExactly() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", "{\"operations\": [{\"op\": \"addComponent\", \"name\": \"Other\"}, "
                + "{\"op\": \"addPlace\", \"component\": \"Other\", \"name\": \"Twin\"}, "
                + "{\"op\": \"addTransition\", \"component\": \"Other\", \"name\": \"Feed\"}, "
                + "{\"op\": \"share\", \"target\": \"P3\", \"sharedName\": \"Pool\"}, "
                + "{\"op\": \"share\", \"target\": \"Other.Twin\", \"sharedName\": \"Pool\"}, "
                + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Other.Feed\", \"to\": \"Other.Pool\"}, "
                + "{\"op\": \"update\", \"target\": \"Other.Pool\", \"tokens\": 2}]}");
            TimedPlace pool = tab.network().getSharedPlaceByName("Pool");
            pool.setCtiList(new ArrayList<>(List.of(new ColoredTimeInvariant(true, new IntBound(4), Color.STAR_COLOR))));
            List<String> before = around(tab, "Pool");
            assertTrue(before.stream().filter(line -> line.contains(" -> ")).map(line -> line.substring(0, line.indexOf(':'))).distinct().count() >= 2,
                "arcs at the shared place in two components: " + before);

            ok(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"" + uid(tab, pool) + "\", \"type\": \"packetType\"}]}");
            for (String line : around(tab, "Pool")) {
                if (line.contains(" -> ")) assertTrue(line.endsWith(" 1'ssh"), "arc reset to the new type's first color: " + line);
            }

            tab.getUndoManager().undo();
            assertEquals(before, around(tab, "Pool"));
        });
    }

    // ---------------------------------------------------------------- verifier: no repeated uid after the user's dialog edit

    /** Replaces {@code q} with an edited copy named {@code name}, as the query dialog does (QueryPane.updateQuery). */
    private static TAPNQuery editInDialog(PetriNetTab tab, TAPNQuery q, String name) {
        TAPNQuery edited = q.copy();
        edited.setName(name);
        edited.setActive(q.isActive());
        edited.setUid(q.getUid());
        List<TAPNQuery> queries = list(tab);
        queries.set(queries.indexOf(q), edited);
        tab.getQueryPane().setQueries(queries);
        return edited;
    }

    private static void assertUniqueUids(PetriNetTab tab) {
        List<String> uids = list(tab).stream().map(TAPNQuery::getUid).toList();
        assertEquals(uids.size(), uids.stream().distinct().count(), "repeated uid in " + uids + " " + names(tab));
    }

    @Test
    void undoingAnAddRemovesTheUsersEditOfTheQueryAndRedoPutsTheEditBackWithoutRepeatingItsUid() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF IntroExample.P1 >= 1\"}]}");
            TAPNQuery agents = query(tab, "Agent");
            assertNotNull(agents.getUid());
            TAPNQuery edited = editInDialog(tab, agents, "AgentEdited");
            assertEquals(List.of("Target Reachable", "AgentEdited"), names(tab));

            tab.getUndoManager().undo();
            assertEquals(List.of("Target Reachable"), names(tab));
            tab.getUndoManager().redo();
            assertEquals(List.of("Target Reachable", "AgentEdited"), names(tab));
            assertSame(edited, list(tab).get(1));
            assertUniqueUids(tab);
            tab.getUndoManager().undo();
            assertEquals(List.of("Target Reachable"), names(tab));
            tab.getUndoManager().redo();
            assertEquals(List.of("Target Reachable", "AgentEdited"), names(tab));
            assertSame(edited, list(tab).get(1));
            assertUniqueUids(tab);
        });
    }

    @Test
    void aLaterAgentEditOfTheUsersReplacementSurvivesUndoAndRedoOfTheAdd() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF IntroExample.P1 >= 1\"}]}");
            TAPNQuery edited = editInDialog(tab, query(tab, "Agent"), "AgentEdited");
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"AgentEdited\", \"name\": \"Again\", "
                + "\"text\": \"EF IntroExample.P2 >= 1\"}]}");
            assertEquals(List.of("Target Reachable", "Again"), names(tab));
            assertUniqueUids(tab);

            tab.getUndoManager().undo();
            assertEquals(List.of("Target Reachable", "AgentEdited"), names(tab));
            assertTrue(edited.getQuery().contains("P1"), edited.getQuery());
            assertUniqueUids(tab);
            tab.getUndoManager().undo();
            assertEquals(List.of("Target Reachable"), names(tab));
            tab.getUndoManager().redo();
            assertEquals(List.of("Target Reachable", "AgentEdited"), names(tab));
            assertSame(edited, list(tab).get(1));
            assertUniqueUids(tab);
            tab.getUndoManager().redo();
            assertEquals(List.of("Target Reachable", "Again"), names(tab));
            assertSame(edited, list(tab).get(1));
            assertTrue(edited.getQuery().contains("P2"), edited.getQuery());
            assertUniqueUids(tab);
        });
    }

    // ---------------------------------------------------------------- verifier: symmetry, skeleton analysis and TAR follow the text

    @Test
    void aNewTextTurnsOffSymmetryAndSkeletonAnalysisAsTheDialogDoesAndUndoRestoresThem() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Agent\", \"text\": \"EF IntroExample.P1 >= 1\"}, "
                + "{\"op\": \"add\", \"name\": \"Fresh\", \"text\": \"EG !(deadlock)\"}]}");
            TAPNQuery q = query(tab, "Agent");
            TAPNQuery fresh = query(tab, "Fresh");
            assertEquals(ReductionOption.VerifyDTAPN, q.getReductionOption());
            assertTrue(q.useSymmetry());
            assertTrue(q.useOverApproximation());

            String answer = ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"Agent\", \"text\": \"EG !(deadlock)\"}]}").text();
            assertFalse(q.useSymmetry());
            assertFalse(q.useOverApproximation());
            assertEquals(fresh.getReductionOption(), q.getReductionOption());
            assertEquals(fresh.useSymmetry(), q.useSymmetry());
            assertEquals(fresh.useOverApproximation(), q.useOverApproximation());
            assertTrue(answer.contains("symmetry reduction off") && answer.contains("skeleton analysis off"), answer);

            tab.getUndoManager().undo();
            assertTrue(q.useSymmetry());
            assertTrue(q.useOverApproximation());

            // back from an EG text the dialog checks skeleton analysis again, as for a new query with that text
            ok(tab, "replaceText", "{\"target\": \"Fresh\", \"old\": \"EG !(deadlock)\", \"new\": \"EF IntroExample.P1 >= 1\"}");
            assertTrue(fresh.useOverApproximation());
            assertEquals(q.useOverApproximation(), fresh.useOverApproximation());
        });
    }

    @Test
    void traceAbstractionRefinementIsTurnedOffForTextsItDoesNotSupport() throws Exception {
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = query(tab, "lock_A_and_B_free");
            q.setUseTarOption(true); // the user's choice in the dialog
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"lock_A_and_B_free\", \"text\": \"EF comp1.resB >= 1\"}]}");
            assertTrue(q.isTarOptionEnabled());

            String answer = ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"lock_A_and_B_free\", "
                + "\"text\": \"EG comp1.resB >= 1\"}]}").text();
            assertFalse(q.isTarOptionEnabled());
            assertTrue(answer.contains("trace abstraction refinement off"), answer);
            tab.getUndoManager().undo();
            assertTrue(q.isTarOptionEnabled());

            ok(tab, "replaceText", "{\"target\": \"lock_A_and_B_free\", \"old\": \"EF\", \"new\": \"AF\"}");
            assertFalse(q.isTarOptionEnabled());
            tab.getUndoManager().undo();
            assertTrue(q.isTarOptionEnabled());
        });
    }

    @Test
    void aQueryWithRawVerificationOptionsKeepsItsOptionsWhenItsTextChanges() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = query(tab, "Target Reachable");
            q.setReductionOption(ReductionOption.VerifyTAPN); // cannot verify EG, but raw options override the dialog
            q.setSearchOption(TAPNQuery.SearchOption.BFS);
            q.setRawVerification(true);
            q.setRawVerificationPrompt("--k-bound 3");
            SetQueriesCommand.Options before = SetQueriesCommand.Options.of(q);

            String updated = ok(tab, "editQueries", "{\"operations\": [{\"op\": \"update\", \"query\": \"Target Reachable\", "
                + "\"text\": \"EG !(deadlock)\"}]}").text();
            assertTrue(q.getQuery().startsWith("EG "), q.getQuery());
            assertEquals(before, SetQueriesCommand.Options.of(q));
            assertTrue(updated.contains("text EF IntroExample.Target = 1 → EG !(deadlock).\n"), updated); // no option changes after the text
            tab.getUndoManager().undo();
            assertTrue(q.getQuery().startsWith("EF "), q.getQuery());
            assertEquals(before, SetQueriesCommand.Options.of(q));

            String replaced = ok(tab, "replaceText", "{\"target\": \"Target Reachable\", \"old\": \"EF\", \"new\": \"EG\"}").text();
            assertTrue(q.getQuery().startsWith("EG "), q.getQuery());
            assertEquals(before, SetQueriesCommand.Options.of(q));
            assertFalse(replaced.contains("Options adjusted"), replaced);
            tab.getUndoManager().undo();
            assertTrue(q.getQuery().startsWith("EF "), q.getQuery());
            assertEquals(before, SetQueriesCommand.Options.of(q));
            assertTrue(q.getRawVerification());
        });
    }
}
