package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** editNet on real tabs of the example nets, headless. */
class EditNetTest {

    @AfterEach
    void resetVerificationCheck() {
        EditTransaction.setVerificationRunningCheck(null);
    }

    /** Calls editNet on {@code tab} with the JSON arguments, validated against the tool's schema as the server does. Call on the EDT. */
    @SuppressWarnings("unchecked")
    private static ToolResult edit(PetriNetTab tab, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertEquals(java.util.List.of(), JsonSchema.validateArguments(schema, args));
        return tool.handler().call(args);
    }

    private static ToolResult ok(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolResult result = edit(tab, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result;
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    private static TimedPlace place(PetriNetTab tab, String component, String name) {
        return template(tab, component).model().getPlaceByName(name);
    }

    private static TimedTransition transition(PetriNetTab tab, String component, String name) {
        return template(tab, component).model().getTransitionByName(name);
    }

    /** Asserts the edit fails, leaves model and undo history as they were, and returns the error text. */
    private static String assertRefused(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = TestTabs.snapshot(tab);
        int steps = undo.undoableCount();
        int redos = undo.redoableCount();
        ToolResult result = edit(tab, argumentsJson);
        assertTrue(result.isError(), result.text());
        String header = "Net: " + tab.getTabTitle() + "\n";
        assertTrue(result.text().startsWith(header + "Nothing was changed: "), result.text());
        assertEquals(before, TestTabs.snapshot(tab));
        assertEquals(steps, undo.undoableCount());
        assertEquals(redos, undo.redoableCount());
        return result.text().substring(header.length());
    }

    @Test
    void aBatchIsOneUndoStepAndRedoRepeatsIt() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            AtomicReference<ToolResult> result = new AtomicReference<>();
            assertOneUndoableStep(tab, () -> result.set(ok(tab, "{\"operations\": ["
                + "{\"op\": \"addPlace\", \"name\": \"Buffer\", \"tokens\": 2, \"invariant\": \"<= 5\"},"
                + "{\"op\": \"addTransition\", \"name\": \"Move\", \"as\": \"m\"},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Buffer\", \"to\": \"m\", \"interval\": \"[1,3]\", \"weight\": 2},"
                + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"m\", \"to\": \"Target\"},"
                + "{\"op\": \"update\", \"target\": \"P1\", \"tokens\": 3, \"name\": \"Ready\"},"
                + "{\"op\": \"delete\", \"target\": \"T4\"}]}")));
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            assertEquals(2, net.getPlaceByName("Buffer").numberOfTokens());
            assertEquals("<= 5", net.getPlaceByName("Buffer").invariant().toString());
            assertEquals(3, net.getPlaceByName("Ready").numberOfTokens());
            assertNull(net.getTransitionByName("T4"));
            assertTrue(net.hasArcFromPlaceToTransition(net.getPlaceByName("Buffer"), net.getTransitionByName("Move")));

            String text = result.get().text();
            assertTrue(text.contains("Added: Buffer → " + uid(tab, net.getPlaceByName("Buffer")) + ", m → " + uid(tab, net.getTransitionByName("Move"))), text);
            assertTrue(text.contains("Deleted transition "), text);
            assertTrue(text.contains(" and its 3 arcs."), text);
            assertTrue(text.contains("[1,3] weight 2."), text);
        });
    }

    @Test
    void theAnswerLooksLikeThis() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            // right of the shipped drawing, where the new elements overlap nothing (no layout warnings)
            int next = tab.network().nextUid();
            String p1 = uid(tab, place(tab, "IntroExample", "P1"));
            String text = ok(tab, "{\"operations\": ["
                + "{\"op\": \"addPlace\", \"name\": \"Buffer\", \"tokens\": 1, \"x\": 1500, \"y\": 300},"
                + "{\"op\": \"addTransition\", \"name\": \"Move\", \"as\": \"m\", \"near\": \"Buffer\"},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Buffer\", \"to\": \"m\", \"interval\": \"[1,3]\"},"
                + "{\"op\": \"update\", \"target\": \"P1\", \"tokens\": 2}]}").text();
            assertEquals("Net: " + tab.getTabTitle() + "\n"
                + "Added place p" + next + " Buffer at (1500, 300), 1 token.\n"
                + "Added transition t" + (next + 1) + " Move at (1590, 300).\n"
                + "Added input arc a" + (next + 2) + " (Buffer -> Move) [1,3].\n"
                + "Updated place " + p1 + " P1: tokens 0 -> 2.\n"
                + "Added: Buffer → p" + next + ", m → t" + (next + 1) + "\n"
                + "No problems.\n", text.replaceFirst("(?:\\d+ more layout problems? in [^\\n]*\\n)+$", ""));
            // then how many layout problems the shipped drawing has (labels across arcs; their number depends on the fonts)
            assertTrue(text.endsWith(" more layout problems in this component (getComponent format layout lists them)\n"), text);
        });
    }

    @Test
    void aFailingOperationChangesNothingAndIsNamed() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String text = assertRefused(tab, "{\"operations\": ["
                + "{\"op\": \"addPlace\", \"component\": \"Sender\", \"name\": \"Buf2\", \"tokens\": 1},"
                + "{\"op\": \"update\", \"target\": \"Sender.Sender_A\", \"tokens\": 4},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Sender.Buf\", \"to\": \"Sender.Send_0\"},"
                + "{\"op\": \"delete\", \"target\": \"Receiver.Receive_0\"}]}");
            assertTrue(text.startsWith("Nothing was changed: Operation 3 (addArc): there is no place `Buf` in component `Sender`. The places are "), text);

            // fields that do not belong to the operation or the element are named
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addPlace\", \"urgent\": true}]}")
                .contains("Operation 1 (addPlace): `urgent` is not a field of addPlace; its fields are component, name, as, tokens, invariant, near, x, y."));
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Sender.Send_0\", \"tokens\": 1}]}")
                .contains("Operation 1 (update): a transition has no field `tokens` to update; its fields are name, urgent, x, y, angle, showName, nameOffsetX, nameOffsetY."));
            // elements of different components
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Sender.Sender_A\", \"to\": \"Receiver.Receive_0\"}]}")
                .contains("an arc connects elements of the same component"));
            // an unknown component lists the components
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addPlace\", \"component\": \"Nope\"}]}")
                .contains("Operation 1 (addPlace): there is no component `Nope`. The components are "));
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Sender.Sender_A\", \"to\": \"Sender.Send_0\"}]}")
                .contains("there is already an arc from Sender_A to Send_0"));
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addPlace\", \"invariant\": \"<= k\"}]}")
                .contains("invariant `<= k` uses `k`, which is not a constant. The constants are none."));
        });
    }

    @Test
    void asNamesResolveAndAreReportedWithIds() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String text = ok(tab, "{\"operations\": ["
                + "{\"op\": \"addComponent\", \"name\": \"Extra\", \"as\": \"x\"},"
                + "{\"op\": \"addPlace\", \"component\": \"x\", \"as\": \"in\"},"
                + "{\"op\": \"addPlace\", \"component\": \"x\", \"as\": \"out\"},"
                + "{\"op\": \"addTransition\", \"component\": \"x\", \"as\": \"go\", \"urgent\": true},"
                + "{\"op\": \"addArc\", \"kind\": \"transport\", \"from\": \"in\", \"via\": \"go\", \"to\": \"out\", \"as\": \"tr\"}]}").text();
            TimedArcPetriNet extra = template(tab, "Extra").model();
            assertEquals(2, extra.places().size());
            TimedTransition go = extra.transitions().get(0);
            assertTrue(go.isUrgent());
            String transport = uid(tab, extra.transportArcs().iterator().next());
            assertTrue(text.contains("Added: x → " + uid(tab, extra) + ", in → " + uid(tab, extra.places().get(0)) + ", out → "
                + uid(tab, extra.places().get(1)) + ", go → " + uid(tab, go) + ", tr → " + transport + "\n"), text);

            // an "as" name that is already the name of another element is refused
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addPlace\", \"component\": \"Sender\", \"as\": \"Send_0\"}]}")
                .contains("\"as\" name `Send_0` is already the name of transition"));
        });
    }

    @Test
    void uidsStayAfterDeletingOtherElementsAndADeletedUidSaysSo() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedPlace p2 = place(tab, "IntroExample", "P2");
            String p2Uid = uid(tab, p2);
            String p1Uid = uid(tab, place(tab, "IntroExample", "P1"));
            String t1Uid = uid(tab, transition(tab, "IntroExample", "T1"));
            ok(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"" + p1Uid + "\"}, {\"op\": \"delete\", \"target\": \"" + t1Uid + "\"}]}");
            assertEquals(p2Uid, uid(tab, p2));
            assertEquals(p2, place(tab, "IntroExample", "P2"));

            String text = assertRefused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + p1Uid + "\", \"tokens\": 1}]}");
            assertEquals("Nothing was changed: Operation 1 (update): `" + p1Uid + "` was deleted; it is no longer in the net.", text);
        });
    }

    @Test
    void deletesInAComponentThatIsNotShown() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template shown = tab.currentTemplate();
            Template other = template(tab, shown != null && shown.model().name().equals("Receiver") ? "Sender" : "Receiver");
            String placeName = other.model().name().equals("Receiver") ? "Receiver_B" : "Sender_B";
            TimedPlace target = other.model().getPlaceByName(placeName);
            String targetUid = uid(tab, target);
            int drawn = count(other.guiModel().getPetriNetObjects());
            AtomicReference<String> text = new AtomicReference<>();
            assertOneUndoableStep(tab, () -> text.set(ok(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"" + targetUid + "\", \"alsoDeleteQueries\": true}]}").text()));
            assertNull(other.model().getPlaceByName(placeName));
            assertTrue(count(other.guiModel().getPetriNetObjects()) < drawn - 1);
            assertTrue(text.get().contains("Deleted place " + targetUid + " " + placeName + " in " + other.model().name() + " and its "), text.get());
        });
    }

    private static int count(Iterable<?> items) {
        int n = 0;
        for (Object ignored : items) n++;
        return n;
    }

    @Test
    void addsAndDeletesTransportArcs() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-transport.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "Protocol").model();
            int transports = count(net.transportArcs());
            assertOneUndoableStep(tab, () -> ok(tab, "{\"operations\": ["
                + "{\"op\": \"addPlace\", \"name\": \"From\", \"tokens\": 1}, {\"op\": \"addPlace\", \"name\": \"To\", \"invariant\": \"<= 4\"},"
                + "{\"op\": \"addTransition\", \"name\": \"Carry\"},"
                + "{\"op\": \"addArc\", \"kind\": \"transport\", \"from\": \"From\", \"via\": \"Carry\", \"to\": \"To\", \"interval\": \"[1,4]\"}]}"));
            assertEquals(transports + 1, count(net.transportArcs()));

            var existing = net.transportArcs().iterator().next();
            String arcUid = uid(tab, existing);
            AtomicReference<String> text = new AtomicReference<>();
            assertOneUndoableStep(tab, () -> text.set(ok(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"" + arcUid + "\"}]}").text()));
            assertEquals(transports, count(net.transportArcs()));
            assertTrue(text.get().contains("Deleted transport arc " + arcUid + " ("), text.get());

            // deleting the transition takes the transport arc along
            assertOneUndoableStep(tab, () -> text.set(ok(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"Carry\"}]}").text()));
            assertTrue(text.get().contains(" and its arc."), text.get());
        });
    }

    @Test
    void sharingAndUnsharingKeepUids() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet sender = template(tab, "Sender").model();
            TimedPlace senderA = sender.getPlaceByName("Sender_A");
            String uid = uid(tab, senderA);

            // a new shared place takes over the place's uid; undo and redo keep it
            AtomicReference<String> text = new AtomicReference<>();
            assertOneUndoableStep(tab, () -> text.set(ok(tab, "{\"operations\": [{\"op\": \"share\", \"target\": \"" + uid + "\"}]}").text()));
            TimedPlace shared = sender.getPlaceByName("Sender_A");
            assertTrue(shared instanceof SharedPlace);
            assertEquals(uid, uid(tab, shared));
            assertEquals(1, shared.numberOfTokens());
            assertTrue(text.get().contains("Made place " + uid + " Sender_A in Sender shared: shared place " + uid + " Sender_A."), text.get());
            tab.getUndoManager().undo();
            assertEquals(uid, uid(tab, sender.getPlaceByName("Sender_A")));
            assertFalse(sender.getPlaceByName("Sender_A").isShared());
            tab.getUndoManager().redo();
            assertEquals(uid, uid(tab, sender.getPlaceByName("Sender_A")));

            // unsharing the shared place used only in Sender gives the local place the same uid, and keeps its tokens
            assertOneUndoableStep(tab, () -> ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"" + uid + "\"}]}"));
            TimedPlace local = sender.getPlaceByName("Sender_A");
            assertTrue(local instanceof LocalTimedPlace);
            assertEquals(uid, uid(tab, local));
            assertEquals(1, local.numberOfTokens());
            assertNull(tab.network().getSharedPlaceByName("Sender_A"));
            // the query that named the shared place names the local place again
            assertTrue(tab.queries().iterator().next().getProperty().toString().contains("Sender.Sender_A >= 1"));

            // joining an existing shared place retires the place's uid; undo brings it back
            TimedArcPetriNet receiver = template(tab, "Receiver").model();
            TimedPlace receiverA = receiver.getPlaceByName("Receiver_A");
            String receiverUid = uid(tab, receiverA);
            String mediumA = uid(tab, tab.network().getSharedPlaceByName("MediumA"));
            ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Receiver.MediumA\"}, "
                + "{\"op\": \"share\", \"target\": \"" + receiverUid + "\", \"sharedName\": \"MediumA\"}]}");
            String error = assertRefused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + receiverUid + "\", \"tokens\": 1}]}");
            assertTrue(error.contains("`" + receiverUid + "` was merged into shared place " + mediumA + " MediumA; use " + mediumA + "."), error);
            assertNotEquals(mediumA, uid(tab, receiver.places().stream().filter(p -> !p.isShared() && p.name().startsWith("P")).findFirst().orElseThrow()));
            tab.getUndoManager().undo();
            assertEquals(receiverUid, uid(tab, receiver.getPlaceByName("Receiver_A")));
            assertEquals(mediumA, uid(tab, receiver.getPlaceByName("MediumA")));
            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + receiverUid + "\", \"tokens\": 2}]}");
        });
    }

    @Test
    void sharingAndUnsharingTransitions() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            TimedTransition send = transition(tab, "Sender", "Send_0");
            String uid = uid(tab, send);
            AtomicReference<String> text = new AtomicReference<>();
            assertOneUndoableStep(tab, () -> text.set(ok(tab, "{\"operations\": [{\"op\": \"share\", \"target\": \"" + uid + "\", \"sharedName\": \"Go\"}]}").text()));
            assertTrue(send.isShared());
            assertEquals("Go", send.name());
            assertEquals(uid, uid(tab, send));
            String shared = uid(tab, send.sharedTransition());
            assertTrue(text.get().contains("Made transition " + uid + " Send_0 in Sender shared: shared transition " + shared + " Go."), text.get());

            // Receiver joins by sharing a transition under the same name
            ok(tab, "{\"operations\": [{\"op\": \"share\", \"target\": \"Receiver.Receive_0\", \"sharedName\": \"Go\"}]}");
            assertTrue(transition(tab, "Receiver", "Go").isShared());

            // unsharing in one component keeps the other
            assertOneUndoableStep(tab, () -> text.set(ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Receiver.Go\", \"name\": \"Receive_0\"}]}").text()));
            assertFalse(transition(tab, "Receiver", "Receive_0").isShared());
            assertTrue(send.isShared());
            assertTrue(text.get().contains("stays in the other components"), text.get());

            // unsharing the last use removes the shared transition and keeps the name
            assertOneUndoableStep(tab, () -> ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"" + shared + "\"}]}"));
            assertFalse(send.isShared());
            assertEquals("Go", send.name());
            assertNull(tab.network().getSharedTransitionByName("Go"));
            assertEquals(uid, uid(tab, send));
        });
    }

    /** A query whose property is EF of the transition {@code component.name} ("" for a shared transition), added through the query pane. */
    private static net.tapaal.gui.petrinet.verification.TAPNQuery addTransitionQuery(PetriNetTab tab, String queryName, String component, String name) {
        var query = tab.queries().iterator().next().copy();
        query.setName(queryName);
        query.setProperty(new dk.aau.cs.TCTL.TCTLEFNode(new dk.aau.cs.TCTL.TCTLTransitionNode(component, name)));
        tab.getQueryPane().addQuery(query);
        return query;
    }

    private static String property(PetriNetTab tab, String queryName) {
        for (var q : tab.queries()) if (q.getName().equals(queryName)) return q.getProperty().toString();
        throw new AssertionError("no query " + queryName);
    }

    @Test
    void renamingALocalPlaceLeavesTheSameNamedPlaceOfAnotherComponentInQueries() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": [{\"op\": \"addPlace\", \"component\": \"Sender\", \"name\": \"Twin\"}, "
                + "{\"op\": \"addPlace\", \"component\": \"Receiver\", \"name\": \"Twin\"}, "
                + "{\"op\": \"addPlace\", \"component\": \"Receiver\", \"name\": \"Solo\"}]}");
            ToolResult added = EditQueriesTest.call(tab, "editQueries", "{\"operations\": ["
                + "{\"op\": \"add\", \"name\": \"SenderTwin\", \"text\": \"EF Sender.Twin >= 1\"}, "
                + "{\"op\": \"add\", \"name\": \"ReceiverTwin\", \"text\": \"EF Receiver.Twin >= 1\"}, "
                + "{\"op\": \"add\", \"name\": \"ReceiverSolo\", \"text\": \"EF Receiver.Solo >= 1\"}]}");
            assertFalse(added.isError(), added.text());
            String senderTwin = property(tab, "SenderTwin");
            String receiverTwin = property(tab, "ReceiverTwin");
            String receiverSolo = property(tab, "ReceiverSolo");

            // only Sender's place is renamed, so only the query naming it changes
            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Sender.Twin\", \"name\": \"Solo\"}]}");
            assertEquals(senderTwin.replace("Sender.Twin", "Sender.Solo"), property(tab, "SenderTwin"));
            assertEquals(receiverTwin, property(tab, "ReceiverTwin"));
            assertEquals(receiverSolo, property(tab, "ReceiverSolo"));

            // undo renames Sender's Solo back, not Receiver's Solo
            tab.getUndoManager().undo();
            assertEquals(senderTwin, property(tab, "SenderTwin"));
            assertEquals(receiverTwin, property(tab, "ReceiverTwin"));
            assertEquals(receiverSolo, property(tab, "ReceiverSolo"));
        });
    }

    @Test
    void renamingALocalTransitionLeavesTheSameNamedTransitionOfAnotherComponentInQueries() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": [{\"op\": \"addTransition\", \"component\": \"Receiver\", \"name\": \"Send_0\"}]}");
            addTransitionQuery(tab, "SenderSend", "Sender", "Send_0");
            addTransitionQuery(tab, "ReceiverSend", "Receiver", "Send_0");
            String sender = property(tab, "SenderSend");
            String receiver = property(tab, "ReceiverSend");

            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Sender.Send_0\", \"name\": \"Start\"}]}");
            assertEquals(sender.replace("Send_0", "Start"), property(tab, "SenderSend"));
            assertEquals(receiver, property(tab, "ReceiverSend"));
            tab.getUndoManager().undo();
            assertEquals(sender, property(tab, "SenderSend"));
            assertEquals(receiver, property(tab, "ReceiverSend"));
        });
    }

    @Test
    void unsharingATransitionKeepsQueriesThatNameTheSharedTransition() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": [{\"op\": \"share\", \"target\": \"Sender.Send_0\", \"sharedName\": \"Go\"}, "
                + "{\"op\": \"share\", \"target\": \"Receiver.Receive_0\", \"sharedName\": \"Go\"}]}");
            addTransitionQuery(tab, "SharedGo", "", "Go");
            String before = property(tab, "SharedGo");
            assertTrue(before.contains("Go") && !before.contains("."), before);

            // unsharing in Receiver (no name given): the shared transition stays in Sender, so the query still names it
            assertOneUndoableStep(tab, () -> ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Receiver.Go\"}]}"));
            assertNull(transition(tab, "Receiver", "Go"));
            assertNotNull(tab.network().getSharedTransitionByName("Go"));
            assertEquals(before, property(tab, "SharedGo"));
            tab.getUndoManager().undo();
            assertEquals(before, property(tab, "SharedGo"));
            tab.getUndoManager().redo();
            assertEquals(before, property(tab, "SharedGo"));

            // unsharing the last use: the shared transition is gone, so the query names the local transition in Sender
            assertOneUndoableStep(tab, () -> ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Sender.Go\"}]}"));
            assertNull(tab.network().getSharedTransitionByName("Go"));
            assertEquals("Go", transition(tab, "Sender", "Go").name());
            assertEquals(before.replace("Go", "Sender.Go"), property(tab, "SharedGo"));
            tab.getUndoManager().undo();
            assertNotNull(tab.network().getSharedTransitionByName("Go"));
            assertEquals(before, property(tab, "SharedGo"));
            tab.getUndoManager().redo();
            assertEquals(before.replace("Go", "Sender.Go"), property(tab, "SharedGo"));
        });
    }

    @Test
    void unsharingTheLastUseUnderANewNameMakesQueriesNameTheLocalTransition() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": [{\"op\": \"share\", \"target\": \"Sender.Send_0\", \"sharedName\": \"Go\"}]}");
            addTransitionQuery(tab, "SharedGo", "", "Go");
            String before = property(tab, "SharedGo");
            ok(tab, "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Sender.Go\", \"name\": \"Start\"}]}");
            assertEquals(before.replace("Go", "Sender.Start"), property(tab, "SharedGo"));
            tab.getUndoManager().undo();
            assertEquals(before, property(tab, "SharedGo"));
        });
    }

    @Test
    void deletingAnElementAQueryUsesIsRefusedUnlessAsked() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedPlace target = place(tab, "IntroExample", "Target");
            String uid = uid(tab, target);
            var query = tab.queries().iterator().next();
            String q = Ids.of(tab.network(), query);
            String text = assertRefused(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"Target\"}]}");
            assertEquals("Nothing was changed: Operation 1 (delete): place " + uid + " Target is used by query " + q
                + " \"Target Reachable\"; change the query first, or pass alsoDeleteQueries: true.", text);

            AtomicReference<String> answer = new AtomicReference<>();
            assertOneUndoableStep(tab, () -> answer.set(ok(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"Target\", \"alsoDeleteQueries\": true}]}").text()));
            assertFalse(tab.queries().iterator().hasNext());
            assertTrue(answer.get().contains("Deleted place " + uid + " Target and its arc. Also deleted query " + q + " \"Target Reachable\"."), answer.get());
        });
    }

    @Test
    void refusedInSimulationModeAndWhileVerifying() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String args = "{\"operations\": [{\"op\": \"addPlace\"}]}";
            EditTransaction.setVerificationRunningCheck(t -> t == tab);
            ToolException verifying = assertThrows(ToolException.class, () -> edit(tab, args));
            assertEquals("Net: " + tab.getTabTitle() + "\n" + EditTransaction.VERIFYING, verifying.getMessage());
            EditTransaction.setVerificationRunningCheck(null);

            var mode = PetriNetTab.class.getDeclaredField("animationmode");
            mode.setAccessible(true);
            mode.setBoolean(tab, true);
            try {
                ToolException simulating = assertThrows(ToolException.class, () -> edit(tab, args));
                assertEquals("Net: " + tab.getTabTitle() + "\n" + EditTransaction.IN_SIMULATION_BY_USER, simulating.getMessage());
            } finally {
                mode.setBoolean(tab, false);
            }
            ok(tab, args);
        });
    }

    @Test
    void problemsCreatedByTheEditAreReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String text = ok(tab, "{\"operations\": ["
                + "{\"op\": \"addPlace\", \"as\": \"a\"}, {\"op\": \"addTransition\", \"as\": \"u\", \"urgent\": true},"
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"a\", \"to\": \"u\", \"as\": \"in\"},"
                + "{\"op\": \"update\", \"target\": \"in\", \"interval\": \"[1,2]\"}]}").text();
            assertTrue(text.contains("Problems (1):\n  error t"), text);
            assertTrue(text.contains("Incoming arcs to urgent transitions must have the interval [0,inf)."), text);

            // making a transition with a timed preset urgent is refused, as in the editor
            String refused = assertRefused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"T0\", \"urgent\": true}]}");
            assertTrue(refused.contains("cannot be urgent: its incoming arcs must all have the interval [0,inf)."), refused);
        });
    }

    @Test
    void newElementsArePlacedNextToWhatTheyConnectToWithoutOverlapping() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": ["
                + "{\"op\": \"addTransition\", \"name\": \"A\"}, {\"op\": \"addTransition\", \"name\": \"B\"},"
                + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"A\", \"to\": \"Target\"},"
                + "{\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"B\", \"to\": \"Target\"},"
                + "{\"op\": \"addPlace\", \"name\": \"Lonely\"}]}");
            Template intro = template(tab, "IntroExample");
            PlaceTransitionObject a = TabEditing.transition(intro, "A");
            PlaceTransitionObject b = TabEditing.transition(intro, "B");
            PlaceTransitionObject targetObject = TabEditing.place(intro, "Target");
            // both feed Target, so they sit left of it, not on top of each other or of anything else
            assertTrue(a.getOriginalX() < targetObject.getOriginalX(), a.getOriginalX() + " " + targetObject.getOriginalX());
            assertTrue(Math.abs(a.getOriginalY() - targetObject.getOriginalY()) <= EditNet.STEP);
            for (PetriNetObject o : intro.guiModel().getPlaceTransitionObjects()) {
                for (PetriNetObject other : intro.guiModel().getPlaceTransitionObjects()) {
                    if (o != other) {
                        assertFalse(Math.abs(o.getOriginalX() - other.getOriginalX()) < 30 && Math.abs(o.getOriginalY() - other.getOriginalY()) < 30,
                            o.getName() + " overlaps " + other.getName());
                    }
                }
            }
        });
    }
}
