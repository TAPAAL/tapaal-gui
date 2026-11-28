package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.verification.SMCSettings;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.TimedPlaceMarkingEditCommand;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** The fixes of the review of the editing tools: each finding's scenario, on real tabs, headless. */
class ReviewFixesTest {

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

    private static ToolResult refused(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        String before = TestTabs.snapshot(tab);
        int steps = tab.getUndoManager().undoableCount();
        ToolResult result = call(tab, tool, argumentsJson);
        assertTrue(result.isError(), result.text());
        assertEquals(before, TestTabs.snapshot(tab));
        assertEquals(steps, tab.getUndoManager().undoableCount());
        assertFalse(tab.guiModelManager.inTransaction());
        return result;
    }

    private static String edit(String... operations) {
        return "{\"operations\": [" + String.join(", ", operations) + "]}";
    }

    private static String quoted(String text) {
        return Json.write(text);
    }

    private static String modelXml(PetriNetTab tab) throws Exception {
        String answer = ok(tab, "getModel", "{\"format\": \"xml\"}").text();
        return answer.substring(answer.indexOf('\n') + 1);
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    private static TimedArcPetriNet intro(PetriNetTab tab) {
        return template(tab, "IntroExample").model();
    }

    // ---------------------------------------------------------------- H1: the user's half-drawn arc

    private static Object arcController(PetriNetTab tab) throws Exception {
        Field field = PetriNetTab.class.getDeclaredField("managerRef");
        field.setAccessible(true);
        return ((net.tapaal.helpers.Reference.MutableReference<?>) field.get(tab)).get();
    }

    /** The arc tool's field {@code name} (its place or transition of the first click). */
    private static Field field(Object controller, String name) throws Exception {
        Field f = controller.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** The state after the user's first click with the arc tool on {@code place} (headless, so without the drawn prototype). */
    private static void firstClick(Object controller, TimedPlaceComponent place) throws Exception {
        field(controller, "place").set(controller, place);
    }

    @Test
    void anAgentEditCancelsTheUsersHalfDrawnArc() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            tab.setMode(PetriNetTab.DrawTool.ARC);
            Object controller = arcController(tab);
            assertEquals("CanvasArcDrawController", controller.getClass().getSimpleName());

            // the user clicked P3; the agent deletes it; the user's next click must not finish an arc from P3
            firstClick(controller, TabEditing.place(template(tab, "IntroExample"), "P3"));
            ok(tab, "editNet", edit("{\"op\": \"delete\", \"target\": \"P3\"}"));
            assertNull(field(controller, "place").get(controller));

            // replaceModel swaps the whole net: a first click on the old net is dropped too
            firstClick(controller, TabEditing.place(template(tab, "IntroExample"), "P1"));
            ok(tab, "replaceModel", "{\"xml\": " + quoted(modelXml(tab)) + "}");
            assertNull(field(controller, "place").get(controller));

            // a failed agent edit cancels it as well (it may have changed the net before failing)
            firstClick(controller, TabEditing.place(template(tab, "IntroExample"), "P1"));
            refused(tab, "editNet", edit("{\"op\": \"delete\", \"target\": \"P1\"}", "{\"op\": \"delete\", \"target\": \"NoSuchThing\"}"));
            assertNull(field(controller, "place").get(controller));
        });
    }

    // ---------------------------------------------------------------- H2: uids from the agent's XML

    private static Document parse(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(xml)));
    }

    private static String write(Document doc) throws Exception {
        StringWriter out = new StringWriter();
        TransformerFactory.newInstance().newTransformer().transform(new DOMSource(doc), new StreamResult(out));
        return out.toString();
    }

    private static Element placeElement(Document doc, String name) {
        NodeList places = doc.getElementsByTagName("place");
        for (int i = 0; i < places.getLength(); i++) {
            Element p = (Element) places.item(i);
            if (name.equals(p.getAttribute("name"))) return p;
        }
        throw new AssertionError("no place " + name);
    }

    /** A copy of place {@code of} named {@code name} with uid {@code uid}, inserted before {@code of}. */
    private static String withExtraPlace(String xml, String of, String name, String uid) throws Exception {
        Document doc = parse(xml);
        Element original = placeElement(doc, of);
        Element copy = (Element) original.cloneNode(true);
        copy.setAttribute("name", name);
        copy.setAttribute("id", name);
        copy.setAttribute("positionX", "900");
        copy.setAttribute("uid", uid);
        original.getParentNode().insertBefore(copy, original);
        return write(doc);
    }

    @Test
    void replaceModelIgnoresTheXmlsUidCounterAndForeignUids() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            int nextUid = tab.network().nextUid();
            String xml = withExtraPlace(modelXml(tab), "P1", "Huge", "p999999998").replaceFirst("nextUid=\"\\d+\"", "nextUid=\"999999999\"");
            String answer = ok(tab, "replaceModel", "{\"xml\": " + quoted(xml) + "}").text();
            assertTrue(answer.contains("New uids for 1 element whose uid was not theirs: p999999998 (Huge)."), answer);
            assertTrue(tab.network().nextUid() < nextUid + 10, "counter " + tab.network().nextUid());
            String huge = uid(tab, intro(tab).getPlaceByName("Huge"));
            assertTrue(Integer.parseInt(huge.substring(1)) >= nextUid, huge);
            // the net can still be saved and edited
            modelXml(tab);
            ok(tab, "editNet", edit("{\"op\": \"addPlace\", \"name\": \"More\"}"));
            // the new elements count as handed out (L8)
            assertTrue(tab.network().wasUidSeen(huge));
        });
    }

    @Test
    void replaceModelNeverGivesADeletedUidToANewElement() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String deleted = uid(tab, intro(tab).getPlaceByName("P5"));
            ok(tab, "editNet", edit("{\"op\": \"delete\", \"target\": \"P5\"}"));
            String xml = withExtraPlace(modelXml(tab), "P1", "Reborn", deleted);
            String answer = ok(tab, "replaceModel", "{\"xml\": " + quoted(xml) + "}").text();
            assertTrue(answer.contains("whose uid was not theirs: " + deleted + " (Reborn)"), answer);
            assertNotEquals(deleted, uid(tab, intro(tab).getPlaceByName("Reborn")));
        });
    }

    @Test
    void aDuplicatedUidStaysWithItsElement() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String start = uid(tab, intro(tab).getPlaceByName("Start"));
            // the copy comes first in the document, where the loader would let it take the uid
            String xml = withExtraPlace(modelXml(tab), "Start", "Twin", start);
            String answer = ok(tab, "replaceModel", "{\"xml\": " + quoted(xml) + "}").text();
            assertTrue(answer.contains("whose uid was not theirs: " + start + " (Twin)"), answer);
            assertEquals(start, uid(tab, intro(tab).getPlaceByName("Start")));
            assertNotEquals(start, uid(tab, intro(tab).getPlaceByName("Twin")));

            // the same in replaceComponent
            String component = ok(tab, "getComponent", "{\"component\": \"IntroExample\", \"format\": \"xml\"}").text();
            component = component.substring(component.indexOf('\n') + 1);
            Document doc = parse(component);
            Element original = placeElement(doc, "Start");
            Element copy = (Element) original.cloneNode(true);
            copy.setAttribute("name", "Twin2");
            copy.setAttribute("id", "Twin2");
            original.getParentNode().insertBefore(copy, original);
            String xml2 = write(doc).replaceFirst("<\\?xml[^>]*>", "");
            answer = ok(tab, "replaceComponent", "{\"component\": \"IntroExample\", \"xml\": " + quoted(xml2) + "}").text();
            assertTrue(answer.contains(start + " (Twin2)"), answer);
            assertEquals(start, uid(tab, intro(tab).getPlaceByName("Start")));
        });
    }

    @Test
    void theReplaceToolsTellTheAgentToKeepUidsAndNeverInventThem() {
        var registry = ToolCatalog.build(TestTabs.workspace(null));
        for (String name : List.of("replaceModel", "replaceComponent")) {
            String description = registry.get(name).description();
            assertTrue(description.contains("leave uid out on new elements; never invent one"), description);
        }
    }

    // ---------------------------------------------------------------- M1: a command that fails halfway

    @Test
    void tokensOnAColoredPlaceAreRefusedAndAHalfDoneCommandIsUndone() throws Exception {
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "TAPN1").model();
            TimedPlace p1 = net.getPlaceByName("P1");
            String text = refused(tab, "editNet", edit("{\"op\": \"update\", \"target\": \"P1\", \"tokens\": 2}")).text();
            assertTrue(text.contains("color type packetType") && text.contains("marking"), text);

            // A command whose redo throws after changing the count: the abort undoes it
            int tokens = p1.numberOfTokens();
            String before = TestTabs.snapshot(tab);
            TimedPlaceComponent object = TabEditing.place(template(tab, "TAPN1"), "P1");
            ToolResult result = EditTransaction.run(tab, tx -> tx.execute(new TimedPlaceMarkingEditCommand(object, 2)));
            assertTrue(result.isError(), result.text());
            assertEquals(tokens, p1.numberOfTokens());
            assertEquals(before, TestTabs.snapshot(tab));
            assertFalse(tab.guiModelManager.inTransaction());
        });
    }

    // ---------------------------------------------------------------- M2: report lines of removed elements

    @Test
    void addingAndDeletingInOneCallIsReportedNotAnInternalError() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String text = ok(tab, "editNet", edit("{\"op\": \"addPlace\", \"name\": \"X\", \"as\": \"x\"}",
                "{\"op\": \"delete\", \"target\": \"x\"}")).text();
            assertTrue(text.contains("Added place p") && text.contains(" X (deleted again later in this call)."), text);
            assertNull(intro(tab).getPlaceByName("X"));

            text = ok(tab, "editNet", edit("{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"P3\", \"to\": \"T1\"}",
                "{\"op\": \"delete\", \"target\": \"P3\"}")).text();
            assertTrue(text.contains("Added input arc a") && text.contains("(P3 -> T1) (deleted again later in this call)."), text);
            assertTrue(text.contains("Deleted place"), text);
        });
    }

    // ---------------------------------------------------------------- M3 and L7: transactions always end

    @Test
    void abortEndsTheTransactionEvenWhenAnUndoFails() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            var manager = tab.guiModelManager;
            boolean[] undone = {false};
            manager.startTransaction();
            manager.addToTransaction(new Command() {
                public void redo() { }
                public void undo() { undone[0] = true; }
            });
            manager.addToTransaction(new Command() {
                public void redo() { }
                public void undo() { throw new IllegalStateException("broken undo"); }
            });
            assertThrows(IllegalStateException.class, manager::abort);
            assertTrue(undone[0], "the other edits are undone too");
            assertFalse(manager.inTransaction());
            ok(tab, "editNet", edit("{\"op\": \"addPlace\", \"name\": \"Later\"}"));
        });
    }

    @Test
    void anErrorInTheBodyStillAbortsTheEdit() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String before = TestTabs.snapshot(tab);
            assertThrows(StackOverflowError.class, () -> EditTransaction.run(tab, tx -> {
                TimedPlaceComponent p = tab.guiModelManager.addNewTimedPlace(template(tab, "IntroExample").guiModel(), new java.awt.Point(500, 500)).result;
                assertNotNull(p);
                throw new StackOverflowError();
            }));
            assertEquals(before, TestTabs.snapshot(tab));
            assertFalse(tab.guiModelManager.inTransaction());
        });
    }

    @Test
    void anUnfinishedTransactionIsReportedClearly() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            tab.guiModelManager.startTransaction();
            try {
                var e = assertThrows(net.tapaal.mcp.tools.ToolException.class,
                    () -> call(tab, "editNet", edit("{\"op\": \"addPlace\", \"name\": \"Y\"}")));
                assertTrue(e.getMessage().startsWith("TAPAAL has an unfinished edit of this net (a paste?)"), e.getMessage());
            } finally {
                tab.guiModelManager.commit();
            }
        });
    }

    // ---------------------------------------------------------------- L1: a failure after the commit

    @Test
    void aFailureWhileAnsweringStillReportsTheCommittedEdit() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            int steps = tab.getUndoManager().undoableCount();
            TimedPlace p5 = intro(tab).getPlaceByName("P5");
            var invariant = p5.invariant();
            Field field = TimedPlace.class.getDeclaredField("invariant");
            field.setAccessible(true);
            ToolResult result = EditTransaction.run(tab, tx -> {
                tx.execute(new TimedPlaceMarkingEditCommand(TabEditing.place(template(tab, "IntroExample"), "P1"), 1));
                tx.changed("Added a token.");
                // what runs after the commit (rebuilding the constraints) fails on a place without an invariant
                try {
                    field.set(p5, null);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
            field.set(p5, invariant);
            assertFalse(result.isError(), result.text());
            assertEquals("Net: intro-example.tapn\nAdded a token.\nDone.\n", result.text());
            assertEquals(steps + 1, tab.getUndoManager().undoableCount());
            assertEquals(1, intro(tab).getPlaceByName("P1").numberOfTokens());
        });
    }

    // ---------------------------------------------------------------- M5: replaceComponent keeps the zoom

    @Test
    void replaceComponentKeepsTheZoomOfTheComponents() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            template(tab, "Receiver").zoomer().setZoom(150);
            String component = ok(tab, "getComponent", "{\"component\": \"Sender\", \"format\": \"xml\"}").text();
            component = component.substring(component.indexOf('\n') + 1);
            ok(tab, "replaceComponent", "{\"component\": \"Sender\", \"xml\": " + quoted(component) + "}");
            assertEquals(150, template(tab, "Receiver").zoomer().getPercent());
        });
    }

    // ---------------------------------------------------------------- M6: limits

    @Test
    void tokensAndCoordinatesAreBounded() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        @SuppressWarnings("unchecked")
        var schema = (Map<String, Object>) Json.parse(ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").inputSchemaJson());
        for (String op : List.of("{\"op\": \"addPlace\", \"tokens\": 50000000}", "{\"op\": \"addPlace\", \"x\": 200000, \"y\": 1}")) {
            assertFalse(JsonSchema.validateArguments(schema, Json.parse(edit(op))).isEmpty(), op);
        }
        TestTabs.runOnEdt(() -> {
            String text = refused(tab, "editNet", edit("{\"op\": \"update\", \"target\": \"P1\", \"tokens\": 50000000}")).text();
            assertTrue(text.contains("`tokens` must be between 0 and 10000"), text);
            text = refused(tab, "editNet", edit("{\"op\": \"update\", \"target\": \"P1\", \"x\": 200000}")).text();
            assertTrue(text.contains("`x` must be between 0 and 100000"), text);
        });
        PetriNetTab colored = TestTabs.load("cpn-packet.tapn");
        TestTabs.runOnEdt(() -> {
            String text = refused(colored, "editNet", edit("{\"op\": \"update\", \"target\": \"P1\", \"marking\": \"20000'ssh\"}")).text();
            assertTrue(text.contains("more than 10000 tokens"), text);
        });
    }

    // ---------------------------------------------------------------- L2: weights

    @Test
    void aBadWeightGetsAClearMessage() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            for (String weight : List.of("3.5", "-2", "nope")) {
                String text = refused(tab, "editNet", edit("{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"T1\", \"to\": \"P5\", \"weight\": "
                    + quoted(weight) + "}")).text();
                assertTrue(text.contains("weight must be an integer >= 1 or a constant name, not `" + weight + "`; the constants are none."), text);
            }
        });
    }

    // ---------------------------------------------------------------- L3: the grid setting

    @Test
    void movesKeepTheUsersGridSetting() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        boolean grid = Grid.isEnabled();
        try {
            TestTabs.runOnEdt(() -> {
                Grid.disableGrid();
                ok(tab, "editNet", edit("{\"op\": \"update\", \"target\": \"P1\", \"x\": 405, \"y\": 405}"));
                assertFalse(Grid.isEnabled());
                tab.getUndoManager().undo();
                assertFalse(Grid.isEnabled());
                tab.getUndoManager().redo();
                assertFalse(Grid.isEnabled());
                ok(tab, "improveLayout", "{}");
                assertFalse(Grid.isEnabled());
            });
        } finally {
            if (grid) Grid.enableGrid();
            else Grid.disableGrid();
        }
    }

    // ---------------------------------------------------------------- L4: the shown component after a failure

    @Test
    void aFailedCallShowsTheComponentShownBefore() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            tab.selectTemplate(template(tab, "Receiver"));
            tab.getTemplateExplorer().openSelectedTemplate();
            Template shown = tab.currentTemplate();
            assertEquals("Receiver", shown.model().name());
            refused(tab, "editNet", edit("{\"op\": \"addComponent\", \"name\": \"Extra\"}", "{\"op\": \"delete\", \"target\": \"Sender\"}",
                "{\"op\": \"delete\", \"target\": \"NoSuchThing\"}"));
            assertSame(shown.model(), tab.currentTemplate().model());
        });
    }

    // ---------------------------------------------------------------- L5: observations

    @Test
    void deletingAPlaceAnObservationUsesIsRefusedUnlessAsked() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery query = tab.queries().iterator().next();
            query.setSmcSettings(SMCSettings.Default());
            Observation obs = new Observation("watchP2", new ObsPlace("IntroExample", "P2", tab.network()));
            query.getSmcSettings().getObservations().add(obs);
            String q = Ids.of(tab.network(), query);

            String text = refused(tab, "editNet", edit("{\"op\": \"delete\", \"target\": \"P2\"}")).text();
            assertTrue(text.contains("is used by observation `watchP2` of query " + q), text);

            text = ok(tab, "editNet", edit("{\"op\": \"delete\", \"target\": \"P2\", \"alsoDeleteQueries\": true}")).text();
            assertTrue(text.contains("Also removed observation `watchP2` of query " + q), text);
            assertTrue(query.getSmcSettings().getObservations().isEmpty());
            tab.getUndoManager().undo();
            assertEquals(List.of(obs), query.getSmcSettings().getObservations());
        });
    }

    // ---------------------------------------------------------------- test gaps

    @Test
    void componentsCanBeAddedRenamedAndDeleted() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            assertOneUndoableStep(tab, () -> ok(tab, "editNet", edit("{\"op\": \"addComponent\", \"name\": \"Extra\"}",
                "{\"op\": \"addPlace\", \"component\": \"Extra\", \"name\": \"Inside\"}")));
            assertOneUndoableStep(tab, () -> ok(tab, "editNet", edit("{\"op\": \"update\", \"target\": \"Extra\", \"name\": \"Renamed\"}")));
            assertEquals("Renamed", template(tab, "Renamed").model().name());
            assertOneUndoableStep(tab, () -> ok(tab, "editNet", edit("{\"op\": \"delete\", \"target\": \"Renamed\"}")));
            assertEquals(1, tab.network().allTemplates().size());
        });
    }

    @Test
    void aTransportArcsIntervalAndWeightCanBeUpdated() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TransportArc arc = intro(tab).transportArcs().iterator().next();
            String id = uid(tab, arc);
            assertOneUndoableStep(tab, () -> ok(tab, "editNet", edit("{\"op\": \"update\", \"target\": \"" + id + "\", \"interval\": \"[1,5]\", \"weight\": 2}")));
            TransportArc updated = intro(tab).transportArcs().iterator().next();
            assertEquals("[1,5]", updated.interval().toString());
            assertEquals("2", updated.getWeight().nameForSaving(true));
        });
    }

    @Test
    void aFailureAfterSharingRestoresModelUidsAndMerges() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", edit("{\"op\": \"share\", \"target\": \"Start\", \"sharedName\": \"S\"}",
                "{\"op\": \"addComponent\", \"name\": \"Other\"}", "{\"op\": \"addPlace\", \"component\": \"Other\", \"name\": \"Q\"}"));
            TimedArcPetriNet other = template(tab, "Other").model();
            TimedPlace q = other.getPlaceByName("Q");
            String qUid = uid(tab, q);

            // Q joins shared place S (its uid is merged into S's), then the call fails
            refused(tab, "editNet", edit("{\"op\": \"share\", \"target\": \"Other.Q\", \"sharedName\": \"S\"}",
                "{\"op\": \"delete\", \"target\": \"NoSuchThing\"}"));
            assertSame(q, other.getPlaceByName("Q"));
            assertEquals(qUid, uid(tab, q));
            assertNull(tab.network().mergedInto(qUid));

            // a new shared place, unshared again, then a failure
            refused(tab, "editNet", edit("{\"op\": \"share\", \"target\": \"Other.Q\", \"sharedName\": \"Fresh\"}",
                "{\"op\": \"unshare\", \"target\": \"Fresh\"}", "{\"op\": \"delete\", \"target\": \"NoSuchThing\"}"));
            assertSame(q, other.getPlaceByName("Q"));
            assertEquals(qUid, uid(tab, q));
            assertNull(tab.network().getSharedPlaceByName("Fresh"));
            assertNull(tab.network().mergedInto(qUid));
        });
    }
}
