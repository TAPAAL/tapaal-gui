package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.tapn.IntBound;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.EditQueriesTest.call;
import static org.junit.jupiter.api.Assertions.*;

/** editNet's per-color invariants (places) and intervals (arcs) on timed colored nets, headless. */
class ColorTimeConstraintsTest {
    private static final String NET = "referendum-timed-colored.tapn";

    /** The places' and arcs' color invariants and intervals, plus TestTabs.snapshot. */
    private static String state(TimedArcPetriNetNetwork network) {
        List<String> lines = new ArrayList<>();
        for (TimedArcPetriNet net : network.allTemplates()) {
            for (TimedPlace p : net.places()) {
                List<String> ctis = new ArrayList<>();
                for (ColoredTimeInvariant cti : p.getCtiList()) ctis.add(cti.getInvariantString(true) + " for " + cti.getColor());
                lines.add("place " + p.name() + " " + p.getColorType().getName() + " inv " + p.invariant() + " " + ctis);
            }
            for (TimedInputArc a : net.inputArcs()) lines.add("input " + a.source().name() + " " + a.interval() + " " + intervals(a.getColorTimeIntervals()));
            for (TransportArc a : net.transportArcs()) lines.add("transport " + a.source().name() + " " + intervals(a.getColorTimeIntervals()));
        }
        Collections.sort(lines);
        return String.join("\n", lines);
    }

    private static List<String> intervals(List<ColoredTimeInterval> ctis) {
        List<String> parts = new ArrayList<>();
        for (ColoredTimeInterval cti : ctis) parts.add(cti.getInterval(true) + " for " + cti.getColor());
        return parts;
    }

    private static String full(PetriNetTab tab) {
        return TestTabs.snapshot(tab) + "\n" + state(tab.network());
    }

    private static String oneStep(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = full(tab);
        int steps = undo.undoableCount();
        ToolResult result = call(tab, "editNet", argumentsJson);
        assertFalse(result.isError(), result.text());
        String after = full(tab);
        assertNotEquals(before, after);
        assertEquals(steps + 1, undo.undoableCount());
        undo.undo();
        assertEquals(before, full(tab));
        undo.redo();
        assertEquals(after, full(tab));
        return result.text();
    }

    private static String refused(PetriNetTab tab, String argumentsJson) throws Exception {
        String before = full(tab);
        int steps = tab.getUndoManager().undoableCount();
        ToolResult result = call(tab, "editNet", argumentsJson);
        assertTrue(result.isError(), result.text());
        assertTrue(result.text().contains("Nothing was changed: "), result.text());
        assertEquals(before, full(tab));
        assertEquals(steps, tab.getUndoManager().undoableCount());
        return result.text();
    }

    /** The uid of the input arc from {@code place} or, with {@code output}, the output arc from transition {@code place}. */
    private static String arc(PetriNetTab tab, String from, boolean output) {
        TimedArcPetriNet net = tab.network().allTemplates().get(0);
        if (output) {
            for (var a : net.outputArcs()) if (a.source().name().equals(from)) return Ids.of(tab.network(), a);
        } else {
            for (TimedInputArc a : net.inputArcs()) if (a.source().name().equals(from) && a.destination().name().equals("yes")) return Ids.of(tab.network(), a);
        }
        throw new AssertionError("no arc from " + from);
    }

    private static String summary(PetriNetTab tab) {
        return NetSummary.model(NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()))
            + NetSummary.component(NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()), tab.network().allTemplates().get(0));
    }

    @Test
    void updatingAConstantUpdatesTheColorInvariantsAndIntervalsUsingIt() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            String arc = arc(tab, "voting", false);
            ToolResult set = call(tab, "editNet", "{\"operations\": [{\"op\": \"addConstant\", \"name\": \"k\", \"value\": 5}, "
                + "{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": [{\"color\": \"Voters2\", \"invariant\": \"<= k\"}]}, "
                + "{\"op\": \"update\", \"target\": \"" + arc + "\", \"colorIntervals\": [{\"color\": \"Voters4\", \"interval\": \"[0,k]\"}]}]}");
            assertFalse(set.isError(), set.text());
            String before = state(tab.network());
            assertTrue(before.contains("<= k for Voters2") && before.contains("[0,k] for Voters4"), before);

            // renaming and changing the value: the color-specific bounds follow, as the ordinary ones do
            oneStep(tab, "{\"operations\": [{\"op\": \"updateConstant\", \"name\": \"k\", \"newName\": \"m\", \"value\": 6}]}");
            String after = state(tab.network());
            assertFalse(after.contains("k for") || after.contains(",k]"), after);
            assertTrue(after.contains("<= m for Voters2") && after.contains("[0,m] for Voters4"), after);
            TimedPlace voting = tab.network().allTemplates().get(0).getPlaceByName("voting");
            assertEquals(6, voting.getCtiList().stream().filter(c -> c.getColor().getName().equals("Voters2")).findFirst().orElseThrow().upperBound().value());
            ColoredTimeInterval interval = inputArc(tab, arc).getColorTimeIntervals().stream()
                .filter(c -> c.getColor().getName().equals("Voters4")).findFirst().orElseThrow();
            assertEquals(6, interval.upperBound().value());

            // the editor's label of the place shows the new name too, not the text from before the rename
            assertTrue(label(tab, "voting").contains("<= m") && !label(tab, "voting").contains("<= k"), label(tab, "voting"));

            tab.getUndoManager().undo();
            assertEquals(before, state(tab.network()));
            assertEquals(5, interval.upperBound().value());
            assertTrue(label(tab, "voting").contains("<= k"), label(tab, "voting"));
        });
    }

    private static String label(PetriNetTab tab, String place) {
        for (var template : tab.allTemplates()) {
            var p = template.guiModel().getPlaceByName(place);
            if (p != null) return p.getNameLabel().getText();
        }
        throw new AssertionError("no place " + place);
    }

    private static TimedInputArc inputArc(PetriNetTab tab, String uid) {
        for (TimedInputArc a : tab.network().allTemplates().get(0).inputArcs()) if (Ids.of(tab.network(), a).equals(uid)) return a;
        throw new AssertionError("no input arc " + uid);
    }

    @Test
    void colorInvariantsAndIntervalsAreSetAsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            String answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": "
                + "[{\"color\": \"Voters2\", \"invariant\": \"<= 5\"}, {\"color\": \"Voters3\", \"invariant\": \"< inf\"}]}]}");
            assertTrue(answer.contains("color invariants <= 4 for Voters1 -> <= 5 for Voters2, < inf for Voters3"), answer);
            String component = summary(tab);
            assertTrue(component.contains("inv <= 2, <= 5 for Voters2, < inf for Voters3"), component);

            answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arc(tab, "voting", false) + "\", "
                + "\"colorIntervals\": [{\"color\": \"Voters4\", \"interval\": \"[1,4)\"}]}]}");
            assertTrue(answer.contains("color intervals [0,inf) for Voters1 -> [1,4) for Voters4"), answer);
            assertTrue(summary(tab).contains("[2,2]  [1,4) for Voters4"), summary(tab));

            // clearing the list
            oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": []}]}");
            assertTrue(tab.network().getTAPNByName("Referendum_timed_colored").getPlaceByName("voting").getCtiList().isEmpty());
        });
    }

    @Test
    void tokenAgesAreCheckedAgainstTheNewColorInvariants() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            // age 3 breaks the place's invariant <= 2, but not Voters2's own <= 5 given in the same operation
            oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"marking\": \"1'Voters2@3\", "
                + "\"colorInvariants\": [{\"color\": \"Voters2\", \"invariant\": \"<= 5\"}]}]}");
            String error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": []}]}");
            assertTrue(error.contains("a token of color Voters2 has age 3, which breaks the invariant <= 2"), error);
        });
    }

    @Test
    void productColorsWorkInNewPlacesAndArcs() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            String answer = oneStep(tab, "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"Pair\", \"product\": [\"Voters\", \"Voters\"]}, "
                + "{\"op\": \"addPlace\", \"name\": \"Pairs\", \"type\": \"Pair\", \"colorInvariants\": [{\"color\": \"(Voters1, Voters2)\", \"invariant\": \"<= 7\"}]}, "
                + "{\"op\": \"addTransition\", \"name\": \"Take\"}, "
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Pairs\", \"to\": \"Take\", \"expression\": \"1'(Voters1, Voters3)\", "
                + "\"colorIntervals\": [{\"color\": \"Voters1, Voters3\", \"interval\": \"[0,3]\"}]}]}");
            assertTrue(answer.contains("color invariants <= 7 for (Voters1, Voters2)"), answer);
            assertTrue(answer.contains("color intervals [0,3] for (Voters1, Voters3)"), answer);
            // then layout warnings: the arc's tall label, at the middle of the short arc, lies on Pairs
            assertTrue(answer.replaceFirst("(?s)Layout warnings \\(.*$", "").endsWith("No problems.\n"), answer);
        });
    }

    @Test
    void invalidColorConstraintsAreRefusedWithTheReason() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            String inv = "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": [%s]}]}";
            assertTrue(refused(tab, inv.formatted("{\"color\": \"Purple\", \"invariant\": \"<= 2\"}")).contains("`Purple` is not a color of color type Voters"));
            assertTrue(refused(tab, inv.formatted("{\"color\": \"(Voters1, Voters2)\", \"invariant\": \"<= 2\"}")).contains("is not a color"));
            assertTrue(refused(tab, inv.formatted("{\"color\": \"Voters1\", \"invariant\": \"<= k\"}")).contains("not a constant"));
            assertTrue(refused(tab, inv.formatted("{\"color\": \"Voters1\", \"invariant\": \"=> 2\"}")).contains("not a valid invariant"));
            assertTrue(refused(tab, inv.formatted("{\"color\": \"Voters1\", \"invariant\": \"<= 2\"}, {\"color\": \"Voters1\", \"invariant\": \"<= 3\"}"))
                .contains("names color Voters1 twice"));
            assertTrue(refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"ready\", \"colorInvariants\": "
                + "[{\"color\": \"dot\", \"invariant\": \"<= 2\"}]}]}").contains("has the dot type"));
            // a marking given with the invariants is checked against them
            assertTrue(refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"marking\": \"1'Voters2@3\", "
                + "\"colorInvariants\": [{\"color\": \"Voters2\", \"invariant\": \"<= 1\"}]}]}").contains("breaks the place's invariant"));

            String arc = "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arc(tab, "voting", false) + "\", \"colorIntervals\": [%s]}]}";
            assertTrue(refused(tab, arc.formatted("{\"color\": \"Voters1\", \"interval\": \"[5,2]\"}")).contains("not a valid interval"));
            assertTrue(refused(tab, arc.formatted("{\"color\": \"Voters11\", \"interval\": \"[1,2]\"}")).contains("is not a color"));
            assertTrue(refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arc(tab, "yes", true) + "\", "
                + "\"colorIntervals\": []}]}").contains("has no field `colorIntervals`"));
            // all or none
            String error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": []}, "
                + "{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": [{\"color\": \"Nope\", \"invariant\": \"<= 1\"}]}]}");
            assertTrue(error.contains("Operation 2"), error);
        });
        PetriNetTab untimed = TestTabs.load("referendum-colored.tapn");
        TestTabs.runOnEdt(() -> {
            String error = refused(untimed, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": []}]}");
            assertTrue(error.contains("only for timed colored nets"), error);
        });
    }

    @Test
    void replacingColorInvariantsKeepsTheStarEntryUnlessTheTypeChanges() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            // a '*' entry, as TAPAAL's loader makes from a place's inscription (and shared places have by default)
            TimedPlace voting = tab.network().getTAPNByName("Referendum_timed_colored").getPlaceByName("voting");
            List<ColoredTimeInvariant> ctis = new ArrayList<>(voting.getCtiList());
            ctis.add(new ColoredTimeInvariant(true, new IntBound(3), Color.STAR_COLOR));
            voting.setCtiList(ctis);
            // age 3 breaks the place's <= 2 but not the kept '*' entry's <= 3 (TimedPlace.invariantFor)
            String answer = oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"marking\": \"1'Voters1@3\", "
                + "\"colorInvariants\": [{\"color\": \"Voters2\", \"invariant\": \"<= 5\"}]}]}");
            assertTrue(answer.contains("color invariants <= 4 for Voters1, <= 3 for * -> <= 5 for Voters2, <= 3 for *"), answer);
            assertTrue(voting.getCtiList().stream().anyMatch(c -> Color.STAR_COLOR.equals(c.getColor())), voting.getCtiList().toString());
            String error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": "
                + "[{\"color\": \"Voters1\", \"invariant\": \"<= 1\"}]}]}");
            assertTrue(error.contains("a token of color Voters1 has age 3, which breaks the invariant <= 1"), error);
            error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"marking\": \"1'Voters1@2.5\"}]}");
            assertTrue(error.contains("token ages in the initial marking are whole numbers, as in TAPAAL's place editor; 2.5 is not one."), error);

            // a new type clears the list, '*' entries too, as the place editor does
            oneStep(tab, "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"Pair\", \"product\": [\"Voters\", \"Voters\"]}, "
                + "{\"op\": \"update\", \"target\": \"voting\", \"type\": \"Pair\", "
                + "\"colorInvariants\": [{\"color\": \"(Voters1, Voters2)\", \"invariant\": \"<= 7\"}]}]}");
            assertEquals(1, voting.getCtiList().size(), voting.getCtiList().toString());
            assertFalse(Color.STAR_COLOR.equals(voting.getCtiList().get(0).getColor()));
        });
    }

    @Test
    void noInvariantAtTheDestinationOfATransportArcThroughAnUrgentTransition() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            assertFalse(call(tab, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"From\", \"type\": \"Voters\"}, "
                + "{\"op\": \"addPlace\", \"name\": \"To\", \"type\": \"Voters\"}, {\"op\": \"addTransition\", \"name\": \"Now\", \"urgent\": true}, "
                + "{\"op\": \"addArc\", \"kind\": \"transport\", \"from\": \"From\", \"via\": \"Now\", \"to\": \"To\", "
                + "\"expression\": \"1'Voters1 -> 1'Voters1\"}]}").isError());
            String reason = "transport arcs going through urgent transitions cannot have an invariant at the destination (transition Now";
            String error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"To\", \"colorInvariants\": "
                + "[{\"color\": \"Voters1\", \"invariant\": \"<= 3\"}]}]}");
            assertTrue(error.contains("cannot have the invariant <= 3 for color Voters1: " + reason), error);
            error = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"To\", \"invariant\": \"<= 3\"}]}");
            assertTrue(error.contains("cannot have the invariant <= 3: " + reason), error);
            // "< inf" is no invariant, as the dialogs' inf checkbox; the source place is not concerned
            oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"To\", \"colorInvariants\": "
                + "[{\"color\": \"Voters1\", \"invariant\": \"< inf\"}]}]}");
            oneStep(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"From\", \"invariant\": \"<= 3\", \"colorInvariants\": "
                + "[{\"color\": \"Voters1\", \"invariant\": \"<= 3\"}]}]}");
        });
    }

    /** As refused, but without the schema check, as from a client that does not keep to the schema. */
    @SuppressWarnings("unchecked")
    private static String refusedUnchecked(PetriNetTab tab, String argumentsJson) throws Exception {
        String before = full(tab);
        int steps = tab.getUndoManager().undoableCount();
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        ToolResult result = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler().call(args);
        assertTrue(result.isError(), result.text());
        assertTrue(result.text().contains("Nothing was changed: "), result.text());
        assertEquals(before, full(tab));
        assertEquals(steps, tab.getUndoManager().undoableCount());
        return result.text();
    }

    @Test
    void malformedColorConstraintListsAreRefusedWithTheExpectedShape() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            String inv = "{\"operations\": [{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": %s}]}";
            String listShape = "`colorInvariants` must be a list like [{\"color\": \"red\", \"invariant\": \"<= 4\"}]";
            String entryShape = "each entry of `colorInvariants` needs color and invariant";
            assertTrue(refusedUnchecked(tab, inv.formatted("\"Voters1 <= 4\"")).contains(listShape));
            assertTrue(refusedUnchecked(tab, inv.formatted("{\"color\": \"Voters1\", \"invariant\": \"<= 4\"}")).contains(listShape));
            assertTrue(refusedUnchecked(tab, inv.formatted("[\"Voters1\"]")).contains(entryShape));
            assertTrue(refusedUnchecked(tab, inv.formatted("[{\"color\": \"Voters1\"}]")).contains(entryShape));
            assertTrue(refusedUnchecked(tab, inv.formatted("[{\"invariant\": \"<= 4\"}]")).contains(entryShape));

            String arc = "{\"operations\": [{\"op\": \"update\", \"target\": \"" + arc(tab, "voting", false) + "\", \"colorIntervals\": %s}]}";
            assertTrue(refusedUnchecked(tab, arc.formatted("7")).contains("`colorIntervals` must be a list like [{\"color\": \"red\", \"interval\": \"[0,5]\"}]"));
            assertTrue(refusedUnchecked(tab, arc.formatted("[{\"color\": \"Voters1\", \"invariant\": \"[0,5]\"}]"))
                .contains("each entry of `colorIntervals` needs color and interval"));
        });
    }

    @Test
    void colorConstraintsSurviveSavingAndLoading() throws Exception {
        PetriNetTab tab = TestTabs.load(NET);
        TestTabs.runOnEdt(() -> {
            assertFalse(call(tab, "editNet", "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"Pair\", \"product\": [\"Voters\", \"Voters\"]}, "
                + "{\"op\": \"addPlace\", \"name\": \"Pairs\", \"type\": \"Pair\", \"colorInvariants\": [{\"color\": \"(Voters1, Voters2)\", \"invariant\": \"<= 7\"}]}, "
                + "{\"op\": \"addTransition\", \"name\": \"Take\"}, "
                + "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Pairs\", \"to\": \"Take\", \"expression\": \"1'(Voters1, Voters3)\", "
                + "\"colorIntervals\": [{\"color\": \"(Voters1, Voters3)\", \"interval\": \"(1,3]\"}]}, "
                + "{\"op\": \"update\", \"target\": \"voting\", \"colorInvariants\": [{\"color\": \"Voters2\", \"invariant\": \"< 6\"}]}, "
                + "{\"op\": \"update\", \"target\": \"" + arc(tab, "voting", false) + "\", \"colorIntervals\": [{\"color\": \"Voters4\", \"interval\": \"[1,4)\"}]}]}").isError());
            String xml = NetDocument.fromTab(tab).toXml();
            LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            assertTrue(loaded.getMessages().isEmpty(), loaded.getMessages().toString());
            assertEquals(state(tab.network()), state(loaded.network()));
        });
    }
}
