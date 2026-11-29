package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ChangeTracker;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** editNet's tokens as a list of token ages, in timed nets without colors, headless. */
class TokenAgesTest {

    @SuppressWarnings("unchecked")
    private static ToolResult edit(PetriNetTab tab, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertEquals(List.of(), JsonSchema.validateArguments(schema, args));
        return tool.handler().call(args);
    }

    private static String ok(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolResult result = edit(tab, argumentsJson);
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    /** Asserts the edit is refused and changes neither the ages nor the undo history; returns the error text. */
    private static String refused(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = TestTabs.snapshot(tab) + allAges(tab);
        int steps = undo.undoableCount();
        ToolResult result = edit(tab, argumentsJson);
        assertTrue(result.isError(), result.text());
        assertEquals(before, TestTabs.snapshot(tab) + allAges(tab));
        assertEquals(steps, undo.undoableCount());
        return result.text();
    }

    private static TimedPlace place(PetriNetTab tab, String name) {
        return template(tab, "IntroExample").model().getPlaceByName(name);
    }

    /** The ages of a place's tokens, sorted: "[0, 1.5, 3]". */
    private static String ages(TimedPlace place) {
        List<BigDecimal> ages = new ArrayList<>();
        for (TimedToken t : place.tokens()) ages.add(t.age().signum() == 0 ? BigDecimal.ZERO : t.age().stripTrailingZeros());
        ages.sort(null);
        List<String> text = new ArrayList<>();
        for (BigDecimal a : ages) text.add(a.toPlainString());
        return "[" + String.join(", ", text) + "]";
    }

    private static String allAges(PetriNetTab tab) {
        StringBuilder out = new StringBuilder();
        for (Template t : tab.allTemplates()) for (TimedPlace p : t.model().places()) out.append(p.name()).append(ages(p));
        return out.toString();
    }

    @Test
    void addPlaceWithAgesIsOneUndoStepAndShowsTheAges() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            int steps = undo.undoableCount();
            String text = ok(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Aged\", \"tokens\": [0, 2, 3, 2], \"invariant\": \"<= 4\"}]}");
            TimedPlace aged = place(tab, "Aged");
            assertEquals("[0, 2, 2, 3]", ages(aged));
            assertEquals(4, aged.numberOfTokens());
            assertEquals(steps + 1, undo.undoableCount());
            assertTrue(text.contains(" Aged") && text.contains(", tokens 4 (1 age 0, 2 age 2, 1 age 3), invariant <= 4"), text);
            String model = ToolCatalog.build(TestTabs.workspace(tab)).get("getModel").handler().call(Map.of()).text();
            assertTrue(model.contains("tokens 4 (1 age 0, 2 age 2, 1 age 3)"), model);

            undo.undo();
            assertEquals(null, place(tab, "Aged"));
            undo.redo();
            assertEquals("[0, 2, 2, 3]", ages(place(tab, "Aged")));
        });
    }

    @Test
    void updateSetsAgesAsOneUndoStepAndANumberResetsThem() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undo = tab.getUndoManager();
            TimedPlace start = place(tab, "Start");
            String uid = Ids.of(tab.network(), start);
            int steps = undo.undoableCount();
            String text = ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Start\", \"tokens\": [0, 1, 2]}]}");
            assertTrue(text.contains("Updated place " + uid + " Start") && text.contains("tokens 1 -> 3 (1 age 0, 1 age 1, 1 age 2)"), text);
            assertEquals("[0, 1, 2]", ages(start));
            assertEquals(steps + 1, undo.undoableCount());

            undo.undo();
            assertEquals("[0]", ages(start));
            assertEquals(1, start.numberOfTokens());
            undo.redo();
            assertEquals("[0, 1, 2]", ages(start));

            // the same ages in another order change nothing
            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Start\", \"tokens\": [2, 0, 1]}]}");
            assertEquals(steps + 1, undo.undoableCount());

            // a number gives that many tokens of age 0, as the place editor does
            String reset = ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Start\", \"tokens\": 3}]}");
            assertTrue(reset.contains("tokens 3 (1 age 0, 1 age 1, 1 age 2) -> 3"), reset);
            assertEquals("[0, 0, 0]", ages(start));
            undo.undo();
            assertEquals("[0, 1, 2]", ages(start));

            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"Start\", \"tokens\": []}]}");
            assertEquals(0, start.numberOfTokens());
        });
    }

    @Test
    void agesThatBreakTheInvariantAreRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String uid = Ids.of(tab.network(), place(tab, "P2"));
            String text = refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P2\", \"tokens\": [1, 6]}]}");
            assertTrue(text.contains("a token of place " + uid + " P2 would have age 6, which breaks its invariant <= 5; give ages "
                + "that keep to it, or another invariant in the same operation."), text);
            // a wider invariant in the same operation makes them fine; a narrower one alone is refused
            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P2\", \"tokens\": [1, 6], \"invariant\": \"<= 6\"}]}");
            assertEquals("[1, 6]", ages(place(tab, "P2")));
            assertTrue(refused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P2\", \"invariant\": \"< 6\"}]}")
                .contains("would have age 6, which breaks its invariant < 6"));
            assertTrue(refused(tab, "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"X\", \"tokens\": [3], \"invariant\": \"< 3\"}]}")
                .contains("would have age 3, which breaks its invariant < 3"));
            // ages are whole numbers, as in TAPAAL's place editor (the schema says so; the handler checks again)
            Tool editNet = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
            @SuppressWarnings("unchecked")
            var fractional = (Map<String, Object>) Json.parse("{\"operations\": [{\"op\": \"update\", \"target\": \"P2\", \"tokens\": [1.5]}]}");
            @SuppressWarnings("unchecked")
            var editSchema = (Map<String, Object>) Json.parse(editNet.inputSchemaJson());
            assertTrue(JsonSchema.validateArguments(editSchema, fractional).toString().contains("must be an integer; got 1.5"));
            ToolResult direct = editNet.handler().call(fractional);
            assertTrue(direct.isError() && direct.text().contains("token ages in the initial marking are whole numbers, as in "
                + "TAPAAL's place editor; 1.5 is not one."), direct.text());
            // the schema keeps ages at 0 or more
            Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
            @SuppressWarnings("unchecked")
            var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
            @SuppressWarnings("unchecked")
            var negative = (Map<String, Object>) Json.parse("{\"operations\": [{\"op\": \"update\", \"target\": \"P1\", \"tokens\": [-1]}]}");
            assertTrue(JsonSchema.validateArguments(schema, negative).toString().contains("must be at least 0; got -1"));
        });
    }

    @Test
    void agesAreRefusedInUntimedAndColoredNets() throws Exception {
        PetriNetTab untimed = TestTabs.load("two-phase-locking.tapn");
        PetriNetTab colored = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            assertTrue(refused(untimed, "{\"operations\": [{\"op\": \"addPlace\", \"tokens\": [1]}]}")
                .contains("the net is untimed, so it has no token ages; give tokens as a number."));
            assertTrue(refused(colored, "{\"operations\": [{\"op\": \"addPlace\", \"tokens\": [1]}]}")
                .contains("tokens as a list of ages is for timed nets without colors"));
        });
    }

    @Test
    void agesSurviveSavingAndLoading() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String xml = TestTabs.onEdt(() -> {
            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P2\", \"tokens\": [0, 1, 4]}]}");
            List<Template> templates = new ArrayList<>();
            tab.allTemplates().forEach(templates::add);
            var writer = new TimedArcPetriNetNetworkWriter(tab.network(), templates, tab.queries(), tab.network().constants(), tab.lens);
            return writer.savePNML().toString(java.nio.charset.StandardCharsets.UTF_8);
        });
        LoadedModel loaded = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        TimedPlace p2 = null;
        for (Template t : loaded.templates()) if (t.model().getPlaceByName("P2") != null) p2 = t.model().getPlaceByName("P2");
        assertEquals("[0, 1, 4]", ages(p2));
    }

    @Test
    void theUsersChangeOfAnAgeIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        TestTabs.runOnEdt(() -> {
            ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P1\", \"tokens\": [0, 1]}]}");
            registry.beforeCall().run();
            registry.get("getContext").handler().call(Map.of());
            registry.afterCall().run();

            // the user changes an age in the place editor
            TimedPlace p1 = place(tab, "P1");
            List<TimedToken> tokens = List.of(new TimedToken(p1, BigDecimal.ZERO, p1.tokens().get(0).getColor()),
                new TimedToken(p1, new BigDecimal("2.5"), p1.tokens().get(0).getColor()));
            p1.updateTokens(tokens, p1.getTokensAsExpression());

            registry.beforeCall().run();
            String context = registry.get("getContext").handler().call(Map.of()).text();
            registry.afterCall().run();
            assertTrue(context.contains(ChangeTracker.CHANGES), context);
            assertTrue(context.contains("changed place " + Ids.of(tab.network(), p1) + " P1: tokens 2 (1 age 0, 1 age 1) → 2 (1 age 0, 1 age 2.5)"), context);
        });
    }
}
