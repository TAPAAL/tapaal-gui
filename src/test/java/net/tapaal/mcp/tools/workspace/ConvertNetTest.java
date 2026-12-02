package net.tapaal.mcp.tools.workspace;

import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** convertNet on real tabs, headless: the converted copy opens in a new tab and the original stays as it was. */
class ConvertNetTest {
    private final WorkspaceToolsTest.TabsWorkspace ws = new WorkspaceToolsTest.TabsWorkspace();
    private final ToolRegistry registry = ToolCatalog.build(ws);

    private String call(String tool, Map<String, Object> args) throws Exception {
        return TestTabs.onEdt(() -> {
            registry.beforeCall().run();
            try {
                return registry.get(tool).handler().call(args).text();
            } finally {
                registry.afterCall().run();
            }
        });
    }

    private String refusal(String tool, Map<String, Object> args) {
        return assertThrows(ToolException.class, () -> call(tool, args)).getMessage();
    }

    /** Opens the example, converts it and checks that the original tab did not change; returns the answer. */
    private String convert(String example, Map<String, Object> flags) throws Exception {
        call("openNet", Map.of("example", example));
        PetriNetTab original = ws.tab();
        String before = TestTabs.onEdt(() -> TestTabs.snapshot(original));
        TAPNLens lensBefore = original.lens;
        String answer = call("convertNet", flags);
        assertEquals(2, ws.tabs.size(), answer);
        assertEquals(1, ws.selected, "the new tab is selected");
        assertNotSame(original, ws.tab());
        assertSame(original, ws.tabs.get(0));
        assertEquals(before, TestTabs.onEdt(() -> TestTabs.snapshot(original)), "the original net is unchanged");
        assertSame(lensBefore, original.lens);
        assertFalse(original.getNetChanged());
        assertTrue(ws.tab().getNetChanged(), "the copy is unsaved");
        assertTrue(answer.contains("Open tabs: " + example + ", " + ws.tab().getTabTitle() + " (selected)"), answer);
        assertTrue(answer.contains("is unchanged. The new tab is not saved."), answer);
        return answer;
    }

    @Test
    void convertNetIsAWorkspaceToolOnTheEdt() {
        assertEquals("workspace", registry.get("convertNet").group());
        assertEquals(ThreadMark.EDT, registry.get("convertNet").mark());
        assertTrue(ToolCatalog.instructions().contains("convertNet"));
    }

    @Test
    void untimedRemovesTheTimeInformationInANewTab() throws Exception {
        String answer = convert("intro-example.tapn", Map.of("timed", false));
        assertTrue(answer.startsWith("Net: intro-example-untimed.tapn\nConverted intro-example.tapn to untimed, not a game, not colored, "
            + "not stochastic in this new tab and selected it; the tab intro-example.tapn is unchanged."), answer);
        assertTrue(answer.contains("Made the net untimed; removed ") && answer.contains("place invariant") && answer.contains("arc interval"), answer);
        assertFalse(ws.tab().lens.isTimed());
        assertTrue(answer.contains("Type: "), answer);
        assertTrue(answer.endsWith("No problems.\n") || answer.contains("Problems ("), answer);

        // the agent may close its own untouched copy, which takes the conversion back
        PetriNetTab copy = ws.tab();
        String closed = call("closeTab", Map.of());
        assertTrue(closed.contains("Closed this tab; nothing was saved"), closed);
        assertFalse(ws.allTabs().contains(copy));
    }

    @Test
    void aChangedCopyCannotBeClosedByTheAgent() throws Exception {
        convert("intro-example.tapn", Map.of("timed", false));
        PetriNetTab copy = ws.tab();
        call("editNet", Map.of("operations", List.of(Map.of("op", "addPlace", "name", "Extra"))));
        assertTrue(refusal("closeTab", Map.of()).contains("TAPAAL has unsaved changes in intro-example-untimed.tapn"));
        assertTrue(ws.allTabs().contains(copy));
        assertTrue(copy.getNetChanged());
    }

    @Test
    void aCopyChangedWithoutAnUndoStepCannotBeClosedByTheAgent() throws Exception {
        convert("intro-example.tapn", Map.of("timed", false));
        PetriNetTab copy = ws.tab();
        // as editing a query or resizing a note does: the net is marked changed, with no undo step
        TestTabs.runOnEdt(() -> copy.setNetChanged(true));
        assertEquals(0, copy.getUndoManager().undoableCount());
        assertTrue(refusal("closeTab", Map.of()).contains("TAPAAL has unsaved changes in intro-example-untimed.tapn"));
        assertTrue(ws.allTabs().contains(copy));
    }

    @Test
    void convertNetAndMergeComponentsLeaveEveryOpenTabUnchanged() throws Exception {
        call("openNet", Map.of("example", "intro-example.tapn"));
        call("openNet", Map.of("example", "alternating-bit-protocol-components.tapn"));
        call("openNet", Map.of("example", "cpn-packet.tapn"));
        List<PetriNetTab> open = List.copyOf(ws.tabs);
        List<String> before = saved(open);

        call("selectTab", Map.of("tab", "intro-example"));
        call("convertNet", Map.of("timed", false));
        call("selectTab", Map.of("tab", "alternating-bit-protocol-components"));
        call("mergeComponents", Map.of());
        assertEquals(open.size() + 2, ws.tabs.size(), "two new tabs");
        assertEquals(before, saved(open), "the tabs that were open are exactly as they were");
        for (PetriNetTab tab : open) assertFalse(tab.getNetChanged(), tab.getTabTitle());
    }

    /** Each tab's net, drawing and queries as TAPAAL saves them, with the element counts. */
    private static List<String> saved(List<PetriNetTab> tabs) throws Exception {
        return TestTabs.onEdt(() -> {
            List<String> out = new java.util.ArrayList<>();
            for (PetriNetTab tab : tabs) out.add(TestTabs.snapshot(tab) + net.tapaal.mcp.model.NetDocument.fromTab(tab).toXml());
            return out;
        });
    }

    @Test
    void timedAddsTime() throws Exception {
        String answer = convert("home-construction.tapn", Map.of("timed", true));
        assertTrue(answer.startsWith("Net: home-construction-timed.tapn\n"), answer);
        assertTrue(answer.contains("Made the net timed;"), answer);
        assertTrue(ws.tab().lens.isTimed());
    }

    @Test
    void gameOnAndOff() throws Exception {
        String off = convert("game-harddisk.tapn", Map.of("game", false));
        assertTrue(off.startsWith("Net: game-harddisk-nongame.tapn\n"), off);
        assertTrue(off.contains("Removed the game semantics; ") && off.contains("now controllable"), off);
        assertFalse(ws.tab().lens.isGame());
        assertFalse(ws.tab().network().hasUncontrollableTransitions());

        ws.tabs.clear();
        ws.selected = -1;
        String on = convert("intro-example.tapn", Map.of("game", true));
        assertTrue(on.startsWith("Net: intro-example-game.tapn\n") && on.contains("Made the net a game;"), on);
        assertTrue(ws.tab().lens.isGame());
    }

    @Test
    void colorsOnAndOff() throws Exception {
        String off = convert("referendum-timed-colored.tapn", Map.of("colored", false));
        assertTrue(off.startsWith("Net: referendum-timed-colored-noncolored.tapn\n"), off);
        assertTrue(off.contains("Removed the colors; removed ") && off.contains("color type"), off);
        assertFalse(ws.tab().lens.isColored());

        ws.tabs.clear();
        ws.selected = -1;
        String on = convert("intro-example.tapn", Map.of("colored", true));
        assertTrue(on.startsWith("Net: intro-example-colored.tapn\n") && on.contains("Made the net colored;"), on);
        assertTrue(ws.tab().lens.isColored());
    }

    @Test
    void stochasticConvertsTheQueries() throws Exception {
        String on = convert("intro-example.tapn", Map.of("stochastic", true));
        assertTrue(on.startsWith("Net: intro-example-stochastic.tapn\n") && on.contains("Made the net stochastic;"), on);
        assertTrue(ws.tab().lens.isStochastic());
        for (TAPNQuery q : ws.tab().queries()) assertEquals(TAPNQuery.QueryCategory.SMC, q.getCategory(), q.getName());
        for (TAPNQuery q : ws.tabs.get(0).queries()) assertFalse(q.getCategory() == TAPNQuery.QueryCategory.SMC, "the original's queries stay");

        ws.tabs.clear();
        ws.selected = -1;
        String off = convert("stochastic-consumer-producer.tapn", Map.of("stochastic", false));
        assertTrue(off.startsWith("Net: stochastic-consumer-producer-nonstochastic.tapn\n") && off.contains("Removed the stochastic semantics;"), off);
        assertFalse(ws.tab().lens.isStochastic());
        for (TAPNQuery q : ws.tab().queries()) assertFalse(q.getCategory() == TAPNQuery.QueryCategory.SMC, q.getName());
    }

    @Test
    void severalSwitchesGiveOneNewTab() throws Exception {
        String answer = convert("stochastic-consumer-producer.tapn", Map.of("timed", false, "stochastic", false));
        assertTrue(answer.startsWith("Net: stochastic-consumer-producer-nonstochastic-untimed.tapn\n"), answer);
        assertTrue(answer.contains("Removed the stochastic semantics;") && answer.contains("Made the net untimed;"), answer);
        assertFalse(ws.tab().lens.isTimed());
        assertFalse(ws.tab().lens.isStochastic());
    }

    @Test
    void impossibleOrEmptyConversionsAreRefused() throws Exception {
        call("openNet", Map.of("example", "stochastic-consumer-producer"));
        assertTrue(refusal("convertNet", Map.of("stochastic", true)).startsWith("Net: stochastic-consumer-producer.tapn\nNothing to convert: "
            + "the net already is timed, not a game, not colored, stochastic."));
        assertTrue(refusal("convertNet", Map.of()).contains("Nothing to convert"));
        assertTrue(refusal("convertNet", Map.of("timed", false)).contains("A stochastic net must be timed; TAPAAL has no untimed stochastic nets. "
            + "To make the net untimed, give stochastic: false too."));
        assertTrue(refusal("convertNet", Map.of("game", true)).contains("A stochastic net cannot be a game"));
        call("openNet", Map.of("example", "intro-example"));
        assertTrue(refusal("convertNet", Map.of("game", true, "stochastic", true)).contains("A stochastic net cannot be a game; TAPAAL has no stochastic games."));
        assertEquals(2, ws.tabs.size());
    }
}
