package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.tapaal.mcp.edit.EditQueriesTest.assertRefused;
import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static net.tapaal.mcp.edit.EditQueriesTest.query;
import static org.junit.jupiter.api.Assertions.*;

/** discreteInclusion and inclusionPlaces in getQueryOptions/setQueryOptions, with the rules of TAPAAL's query dialog. */
class DiscreteInclusionTest {
    private static final String NET = "alternating-bit-protocol-components.tapn";
    private static final String QUERY = "Violation of Behaviour";

    private static String options(PetriNetTab tab) throws Exception {
        ToolResult result = call(tab, "getQueryOptions", "{\"query\": \"" + QUERY + "\"}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String set(PetriNetTab tab, String optionsJson) throws Exception {
        ToolResult result = call(tab, "setQueryOptions", "{\"query\": \"" + QUERY + "\", \"options\": " + optionsJson + "}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String refused(PetriNetTab tab, String optionsJson) throws Exception {
        return assertRefused(tab, "setQueryOptions", "{\"query\": \"" + QUERY + "\", \"options\": " + optionsJson + "}");
    }

    private static String line(String answer, String key) {
        Matcher m = Pattern.compile("(?m)^" + Pattern.quote(key) + ": .*$").matcher(answer);
        assertTrue(m.find(), key + " missing in " + answer);
        return m.group();
    }

    private static String uid(PetriNetTab tab, TimedPlace place) {
        return IdSource.forNetwork(tab.network()).of(place);
    }

    private static TimedPlace place(PetriNetTab tab, String component, String name) {
        return tab.network().getTAPNByName(component).getPlaceByName(name);
    }

    @Test
    void shownOnlyForVerifytapnAndChosenOnlyWithDiscreteInclusionOn() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            String answer = options(tab);
            assertEquals("discreteInclusion: off (on | off)", line(answer, "discreteInclusion"));
            assertEquals("inclusionPlaces: none (fixed: discreteInclusion is off; TAPAAL's query dialog chooses inclusion places only with it on)",
                line(answer, "inclusionPlaces"));

            String on = set(tab, "{\"discreteInclusion\": true, \"inclusionPlaces\": \"all\"}");
            assertTrue(on.contains("discreteInclusion off → on; inclusionPlaces none → all"), on);
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: all (all (every place, TAPAAL's \"Use all places for inclusion checking\"), none, or an array of places"), options(tab));

            set(tab, "{\"engine\": \"verifydtapn\"}");
            String other = options(tab);
            assertFalse(other.contains("discreteInclusion:") || other.contains("inclusionPlaces:"), other);
            assertFalse(query(tab, QUERY).discreteInclusion()); // the dialog saves it only for verifytapn
            String notHere = refused(tab, "{\"inclusionPlaces\": \"all\"}");
            assertTrue(notHere.contains("`inclusionPlaces` does not apply to query"), notHere);
        });
    }

    @Test
    void placesAreTheDialogsChoicesInItsOrderAsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            TAPNQuery q = query(tab, QUERY);
            SetQueriesCommand.Options before = SetQueriesCommand.Options.of(q);
            int steps = undo.undoableCount();
            TimedPlace receiverA = place(tab, "Receiver", "Receiver_A");
            TimedPlace senderB = place(tab, "Sender", "Sender_B");
            TimedPlace mediumC = tab.network().getSharedPlaceByName("MediumC");

            String answer = set(tab, "{\"discreteInclusion\": \"on\", \"inclusionPlaces\": [\"Receiver.Receiver_A\", \""
                + uid(tab, senderB) + "\", \"MediumC\", \"Sender.MediumC\"]}");
            String list = "[" + uid(tab, mediumC) + " MediumC, " + uid(tab, senderB) + " Sender.Sender_B, " + uid(tab, receiverA) + " Receiver.Receiver_A]";
            assertTrue(answer.contains("inclusionPlaces none → " + list), answer);
            assertEquals(steps + 1, undo.undoableCount());
            assertTrue(q.discreteInclusion());
            assertEquals(InclusionPlaces.InclusionPlacesOption.UserSpecified, q.inclusionPlaces().inclusionOption());
            assertEquals(List.of(mediumC, senderB, receiverA), q.inclusionPlaces().inclusionPlaces());
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: " + list + " (all"), options(tab));
            SetQueriesCommand.Options after = SetQueriesCommand.Options.of(q);

            undo.undo();
            assertEquals(before, SetQueriesCommand.Options.of(q));
            assertFalse(q.discreteInclusion());
            undo.redo();
            assertEquals(after, SetQueriesCommand.Options.of(q));

            String same = set(tab, "{\"inclusionPlaces\": [\"Sender.Sender_B\", \"Receiver_A\", \"MediumC\"]}");
            assertTrue(same.contains("already had these options"), same);
            String none = set(tab, "{\"inclusionPlaces\": []}");
            assertTrue(none.contains("inclusionPlaces " + list + " → none"), none);
        });
    }

    @Test
    void unknownPlacesPlacesOfInactiveComponentsAndOtherValuesAreRefused() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            ToolResult added = call(tab, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"component\": \"MediumNonLossy\", \"name\": \"Buffer\"}]}");
            assertFalse(added.isError(), added.text());
            String fixed = refused(tab, "{\"inclusionPlaces\": [\"MediumA\"]}");
            assertTrue(fixed.contains("`inclusionPlaces` is none and cannot be changed now: discreteInclusion is off"), fixed);

            set(tab, "{\"discreteInclusion\": true}");
            String unknown = refused(tab, "{\"inclusionPlaces\": [\"Nowhere\"]}");
            assertTrue(unknown.contains("inclusionPlaces: There is no place `Nowhere`"), unknown);
            TimedPlace buffer = place(tab, "MediumNonLossy", "Buffer");
            String inactive = set(tab, "{\"inclusionPlaces\": [\"MediumNonLossy.Buffer\", \"Sender.Sender_B\"]}");
            assertTrue(inactive.contains("Note: left out of inclusionPlaces, as TAPAAL's query dialog does, the places of inactive components: "
                + uid(tab, buffer) + " MediumNonLossy.Buffer."), inactive);
            assertEquals(List.of(place(tab, "Sender", "Sender_B")), query(tab, QUERY).inclusionPlaces().inclusionPlaces());
            String text = refused(tab, "{\"inclusionPlaces\": \"Sender.Sender_A\"}");
            assertTrue(text.contains("`inclusionPlaces` takes \"all\", \"none\" or an array of places"), text);
            String number = refused(tab, "{\"inclusionPlaces\": [3]}");
            assertTrue(number.contains("`inclusionPlaces` lists places by id or name"), number);
        });
    }

    @Test
    void savedAndLoadedLikeTheDialogsChoice() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            set(tab, "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"Receiver.Receiver_B\", \"MediumD\", \"Sender.Sender_A\"]}");
            String xml = NetDocument.fromTab(tab).toXml();
            assertTrue(xml.contains("inclusionPlaces=\"MediumD,Sender.Sender_A,Receiver.Receiver_B\""), xml);
            assertTrue(xml.contains("discreteInclusion=\"true\""), xml);
            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            TAPNQuery reloaded = loaded.queries().stream().filter(q -> q.getName().equals(QUERY)).findFirst().orElseThrow();
            assertTrue(reloaded.discreteInclusion());
            assertEquals(List.of("MediumD", "Sender.Sender_A", "Receiver.Receiver_B"),
                reloaded.inclusionPlaces().inclusionPlaces().stream().map(TimedPlace::toString).toList());

            set(tab, "{\"inclusionPlaces\": \"all\"}");
            String all = NetDocument.fromTab(tab).toXml();
            assertTrue(all.contains("inclusionPlaces=\"*ALL*\""), all);
            LoadedModel loadedAll = new TapnXmlLoader().load(new ByteArrayInputStream(all.getBytes(StandardCharsets.UTF_8)));
            TAPNQuery reloadedAll = loadedAll.queries().stream().filter(q -> q.getName().equals(QUERY)).findFirst().orElseThrow();
            assertEquals(InclusionPlaces.InclusionPlacesOption.AllPlaces, reloadedAll.inclusionPlaces().inclusionOption());
        });
    }

    @Test
    void deletingAnInclusionPlaceAfterwardsIsUndoneIntoTheSetPlaces() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            TAPNQuery q = query(tab, QUERY);
            set(tab, "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"Sender.Sender_B\", \"Sender.Sender_D\"]}");
            ToolResult removed = call(tab, "editNet", "{\"operations\": [{\"op\": \"delete\", \"target\": \"Sender.Sender_B\"}]}");
            assertFalse(removed.isError(), removed.text());
            assertEquals(List.of("Sender.Sender_D"), q.inclusionPlaces().inclusionPlaces().stream().map(TimedPlace::toString).toList());
            undo.undo(); // TAPAAL's DeleteTimedPlaceCommand puts the place back at the end of the list
            assertEquals(List.of("Sender.Sender_D", "Sender.Sender_B"), q.inclusionPlaces().inclusionPlaces().stream().map(TimedPlace::toString).toList());
            undo.undo();
            assertEquals(InclusionPlaces.InclusionPlacesOption.UserSpecified, q.inclusionPlaces().inclusionOption());
            assertTrue(q.inclusionPlaces().inclusionPlaces().isEmpty());
            assertFalse(q.discreteInclusion());
        });
    }

    private static void edit(PetriNetTab tab, String operationJson) throws Exception {
        ToolResult result = call(tab, "editNet", "{\"operations\": [" + operationJson + "]}");
        assertFalse(result.isError(), result.text());
    }

    @Test
    void theOrderOfTheKeysDoesNotMatter() throws Exception {
        for (String options : List.of(
            "{\"inclusionPlaces\": [\"Sender.Sender_B\"], \"discreteInclusion\": true, \"engine\": \"verifytapn\"}",
            "{\"engine\": \"verifytapn\", \"discreteInclusion\": true, \"inclusionPlaces\": [\"Sender.Sender_B\"]}",
            "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"Sender.Sender_B\"], \"engine\": \"verifytapn\"}")) {
            PetriNetTab tab = TestTabs.load(NET);
            TestTabs.runOnEdt(() -> {
                set(tab, "{\"engine\": \"verifydtapn\"}");
                set(tab, options);
                TAPNQuery q = query(tab, QUERY);
                assertTrue(q.discreteInclusion(), options);
                assertEquals(List.of(place(tab, "Sender", "Sender_B")), q.inclusionPlaces().inclusionPlaces(), options);
            });
        }
    }

    @Test
    void aSharedOrUnsharedInclusionPlaceIsShownAsNoLongerInTheNet() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            TAPNQuery q = query(tab, QUERY);
            TimedPlace senderB = place(tab, "Sender", "Sender_B");
            TimedPlace senderD = place(tab, "Sender", "Sender_D");
            set(tab, "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"Sender.Sender_B\", \"Sender.Sender_D\"]}");
            String listed = "[" + uid(tab, senderB) + " Sender.Sender_B, " + uid(tab, senderD) + " Sender.Sender_D]";
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: " + listed), options(tab));

            // sharing the place leaves the local place in TAPAAL's list
            edit(tab, "{\"op\": \"share\", \"target\": \"Sender.Sender_B\", \"sharedName\": \"Buffer\"}");
            // EditNet renames the place to the shared name before sharing it
            String stale = "[former local place Buffer (no longer in the net), " + uid(tab, senderD) + " Sender.Sender_D]";
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: " + stale), options(tab));
            String other = set(tab, "{\"symmetry\": \"off\"}");
            assertTrue(other.contains("symmetry on → off"), other);
            assertEquals(2, q.inclusionPlaces().inclusionPlaces().size()); // other options keep the list as it is
            undo.undo();
            undo.undo(); // the share
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: " + listed), options(tab));

            // a shared place deleted by unsharing its only use stays in the list too
            edit(tab, "{\"op\": \"share\", \"target\": \"Sender.Sender_B\", \"sharedName\": \"Buffer\"}");
            set(tab, "{\"inclusionPlaces\": [\"Buffer\"]}");
            TimedPlace buffer = tab.network().getSharedPlaceByName("Buffer");
            String bufferId = uid(tab, buffer);
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: [" + bufferId + " Buffer]"), options(tab));
            edit(tab, "{\"op\": \"unshare\", \"target\": \"Sender.Buffer\"}");
            assertNull(tab.network().getSharedPlaceByName("Buffer"));
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: [Buffer (no longer in the net)]"), options(tab));
            String all = set(tab, "{\"inclusionPlaces\": \"all\"}");
            assertTrue(all.contains("inclusionPlaces [Buffer (no longer in the net)] → all"), all);
            undo.undo();
            undo.undo(); // the unshare
            assertTrue(line(options(tab), "inclusionPlaces").startsWith("inclusionPlaces: [" + bufferId + " Buffer]"), options(tab));
        });
    }

    @Test
    void aCopiedQueryHasItsOwnInclusionPlacesSoUndoingADeletionAddsThePlaceOnce() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            TAPNQuery q = query(tab, QUERY);
            set(tab, "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"Sender.Sender_B\", \"Sender.Sender_D\"]}");
            TAPNQuery copy = q.copy();
            assertNotSame(q.inclusionPlaces(), copy.inclusionPlaces());
            assertNotSame(q.inclusionPlaces().inclusionPlaces(), copy.inclusionPlaces().inclusionPlaces());
            assertEquals(q.inclusionPlaces().inclusionPlaces(), copy.inclusionPlaces().inclusionPlaces());
            assertEquals(q.inclusionPlaces().inclusionOption(), copy.inclusionPlaces().inclusionOption());
            copy.setName("Copy");
            tab.addQuery(copy);
            ToolResult removed = call(tab, "editNet", "{\"operations\": [{\"op\": \"delete\", \"target\": \"Sender.Sender_B\"}]}");
            assertFalse(removed.isError(), removed.text());
            tab.getUndoManager().undo();
            for (TAPNQuery each : List.of(q, copy)) {
                assertEquals(List.of("Sender.Sender_D", "Sender.Sender_B"),
                    each.inclusionPlaces().inclusionPlaces().stream().map(TimedPlace::toString).toList(), each.getName());
            }
        });
    }

    @Test
    void placesOfAComponentMadeInactiveAreDroppedWhenTheListIsSentBack() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            set(tab, "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"Receiver.Receiver_B\", \"Sender.Sender_B\"]}");
            TimedPlace receiverB = place(tab, "Receiver", "Receiver_B");
            ToolResult off = call(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Receiver\", \"active\": false}]}");
            assertFalse(off.isError(), off.text());
            assertTrue(line(options(tab), "inclusionPlaces").contains(uid(tab, receiverB) + " Receiver.Receiver_B"), options(tab)); // still listed
            String answer = set(tab, "{\"inclusionPlaces\": [\"Receiver.Receiver_B\", \"Sender.Sender_B\", \"Sender.Sender_D\"]}");
            assertTrue(answer.contains("Note: left out of inclusionPlaces, as TAPAAL's query dialog does, the places of inactive components: "
                + uid(tab, receiverB) + " Receiver.Receiver_B."), answer);
            assertEquals(List.of(place(tab, "Sender", "Sender_B"), place(tab, "Sender", "Sender_D")),
                query(tab, QUERY).inclusionPlaces().inclusionPlaces());
        });
    }
}
