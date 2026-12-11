package net.tapaal.mcp.tools.workspace;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * mergeComponents on real tabs, headless: the composed net opens in a new tab and the original stays as it was. Every
 * test checks that no dialog was shown and no exception escaped.
 */
class MergeComponentsTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    private final WorkspaceToolsTest.TabsWorkspace ws = new WorkspaceToolsTest.TabsWorkspace();
    private final ToolRegistry registry = ToolCatalog.build(ws);

    @BeforeEach
    void catchUncaught() {
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogs() throws Exception {
        TestTabs.runOnEdt(() -> { }); // let queued EDT work run
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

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

    private static String saved(PetriNetTab tab) throws Exception {
        return TestTabs.onEdt(() -> TestTabs.snapshot(tab) + NetDocument.fromTab(tab).toXml());
    }

    /** Opens the example, merges it and checks that the original tab did not change; returns the answer. */
    private String merge(String example, Map<String, Object> args) throws Exception {
        ws.tabs.clear();
        ws.selected = -1;
        call("openNet", Map.of("example", example));
        PetriNetTab original = ws.tab();
        String before = saved(original);
        String answer = call("mergeComponents", args);
        assertEquals(2, ws.tabs.size(), answer);
        assertEquals(1, ws.selected, "the new tab is selected");
        assertNotSame(original, ws.tab());
        assertSame(original, ws.tabs.get(0));
        assertEquals(before, saved(original), "the original net and its queries are unchanged");
        assertFalse(original.getNetChanged());
        assertTrue(ws.tab().getNetChanged(), "the composed net is unsaved");
        assertTrue(AgentTabs.isUntouched(ws.tab()));
        assertEquals(1, ws.tab().network().allTemplates().size(), "one component");
        assertFalse(ws.tab().queries().iterator().hasNext(), "no queries, as in TAPAAL");
        assertTrue(answer.contains("Open tabs: " + example + ", " + ws.tab().getTabTitle() + " (selected)"), answer);
        return answer;
    }

    @Test
    void mergeComponentsIsAWorkspaceToolOnTheEdt() {
        assertEquals("workspace", registry.get("mergeComponents").group());
        assertEquals(ThreadMark.EDT, registry.get("mergeComponents").mark());
        assertTrue(registry.get("mergeComponents").inputSchemaJson().contains("\"inlineConstants\""));
        assertTrue(ToolCatalog.instructions().contains("mergeComponents"));
    }

    @Test
    void theActiveComponentsAreMergedIntoANewTabWithTheConstantsReplaced() throws Exception {
        String answer = merge("workflow-complaint.tapn", Map.of());
        assertTrue(answer.startsWith("Net: composed-workflow-complaint.tapn\nMerged the 3 active components of workflow-complaint.tapn "
            + "into one component in this new tab and selected it; the tab workflow-complaint.tapn is unchanged. The new tab is "
            + "not saved. The constants were replaced by their values. As in TAPAAL's merge, the composed net has no queries; "
            + "the 4 queries of workflow-complaint.tapn stay there.\n"), answer);
        assertTrue(answer.contains("Components (1):\n  c1 ComposedModel  13 places, 12 transitions, 27 arcs\n"), answer);
        assertFalse(answer.contains("Constants:"), answer);
        assertTrue(ws.tab().network().constants().isEmpty());
        assertTrue(answer.endsWith("No problems.\n"), answer);

        // the agent may close its own untouched composed net
        PetriNetTab composed = ws.tab();
        String closed = call("closeTab", Map.of());
        assertTrue(closed.contains("Closed this tab; nothing was saved"), closed);
        assertFalse(ws.allTabs().contains(composed));
    }

    @Test
    void theConstantsCanBeKept() throws Exception {
        String answer = merge("workflow-complaint.tapn", Map.of("inlineConstants", false));
        assertTrue(answer.contains(" The constants were kept. "), answer);
        assertTrue(answer.contains("Constants: Deadline = 37\n"), answer);
        assertEquals(1, ws.tab().network().constants().size());
    }

    @Test
    void oneComponentIsComposedToo() throws Exception {
        String answer = merge("intro-example.tapn", Map.of());
        assertTrue(answer.startsWith("Net: composed-intro-example.tapn\nComposed the only active component of intro-example.tapn "
            + "(nothing to merge, so it is a copy) in this new tab and selected it; the tab intro-example.tapn is unchanged. The "
            + "new tab is not saved. As in TAPAAL's merge, the composed net has no queries; the query of intro-example.tapn stays "
            + "there.\n"), answer);
        assertFalse(answer.contains("constants"), answer);
    }

    @Test
    void inactiveComponentsAreLeftOut() throws Exception {
        String answer = merge("alternating-bit-protocol-components.tapn", Map.of());
        assertTrue(answer.contains("Merged the 3 active components of alternating-bit-protocol-components.tapn into one component"), answer);
        assertTrue(answer.contains(" The inactive component was left out, as TAPAAL merges only the active ones."), answer);
    }

    @Test
    void aColoredNetStaysColored() throws Exception {
        String answer = merge("referendum-colored.tapn", Map.of());
        assertTrue(answer.contains("Type: colored Petri net\n"), answer);
        assertTrue(answer.contains("Color types (1):\n  Voters = {"), answer);
        assertTrue(ws.tab().lens.isColored());
    }

    @Test
    void aChangedComposedNetCannotBeClosedByTheAgent() throws Exception {
        merge("intro-example.tapn", Map.of());
        PetriNetTab composed = ws.tab();
        call("editNet", Map.of("operations", List.of(Map.of("op", "addPlace", "name", "Extra"))));
        assertTrue(refusal("closeTab", Map.of()).contains("TAPAAL has unsaved changes in composed-intro-example.tapn"));
        assertTrue(ws.allTabs().contains(composed));
    }

    @Test
    void aBadOptionIsRefused() throws Exception {
        call("openNet", Map.of("example", "intro-example.tapn"));
        assertEquals("Net: intro-example.tapn\ninlineConstants must be true or false.", refusal("mergeComponents", Map.of("inlineConstants", "yes")));
        assertEquals(1, ws.tabs.size(), "no tab opened");
    }
}
