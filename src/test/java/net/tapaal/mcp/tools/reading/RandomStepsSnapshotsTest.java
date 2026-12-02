package net.tapaal.mcp.tools.reading;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.simulate.SimulatingTools;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** randomSteps runs the change-tracking hooks a bounded number of times, not around every step. */
class RandomStepsSnapshotsTest {
    @Test
    void theSnapshotsOfARandomStepsRunDoNotGrowWithItsSteps() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Workspace ws = TestTabs.workspace(tab);
        Map<String, Tool> tools = new HashMap<>();
        for (Tool t : SimulatingTools.all(ws, () -> null)) tools.put(t.name(), t);
        TestTabs.runOnEdt(() -> tools.get("startSimulation").handler().call(Map.of("tokenChoice", "random")));
        ChangeTracker tracker = new ChangeTracker();
        TestTabs.runOnEdt(() -> tracker.snapshot(ws));

        int few = snapshotsOf(tracker, ws, tools.get("randomSteps"), 2);
        int many = snapshotsOf(tracker, ws, tools.get("randomSteps"), 40);
        assertEquals(few, many, "the hooks run on the run's first part, not around each step");
        assertTrue(few <= 4, "at most a collect and a snapshot around the first part: " + few);
        TestTabs.runOnEdt(() -> tools.get("stopSimulation").handler().call(Map.of()));
    }

    /** The snapshots one randomSteps call builds, with the server's hooks as McpServer runs an engine tool. */
    private static int snapshotsOf(ChangeTracker tracker, Workspace ws, Tool randomSteps, int count) throws Exception {
        int before = TestTabs.onEdt(tracker::snapshotsBuilt);
        OnEdt.Hooks hooks = new OnEdt.Hooks(() -> tracker.collect(ws), () -> tracker.snapshot(ws));
        ToolResult result = OnEdt.withHooks(hooks, () -> randomSteps.handler().call(Map.of("count", (long) count, "maxDelay", 1L)));
        assertFalse(result.isError(), result.text());
        assertFalse(hooks.used(), "the server takes the snapshot after the steps");
        return TestTabs.onEdt(tracker::snapshotsBuilt) - before;
    }
}
