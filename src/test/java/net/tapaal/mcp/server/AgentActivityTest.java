package net.tapaal.mcp.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.simulate.SimulatingTools;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The activity log and the user's Stop agent, through {@link McpServer#callTool}, headless. */
@Timeout(60)
class AgentActivityTest {
    private static final String TOKEN = "activity-test-token-0123456789";
    private static final String OBJECT = "{\"type\":\"object\"}";
    private static final String TEXT_ARG = "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}";

    private McpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop();
    }

    private McpServer server(Tool... tools) throws Exception {
        ToolRegistry registry = new ToolRegistry();
        for (Tool t : tools) registry.register(t);
        server = new McpServer(0, TOKEN, registry, "");
        return server;
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void callsAreRecordedNewestFirstWithNetResultDurationAndErrorFlag() throws Exception {
        McpServer s = server(
            new Tool("echo", "reading", "Echoes.", TEXT_ARG, ThreadMark.ENGINE,
                a -> ToolResult.ok("Net: Fischer\n\nEchoed " + a.get("text") + "\nsecond line")),
            new Tool("slow", "reading", "Sleeps.", OBJECT, ThreadMark.ENGINE, a -> {
                try {
                    Thread.sleep(60);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return ToolResult.ok("slept");
            }),
            new Tool("refuse", "editing", "Refuses.", OBJECT, ThreadMark.EDT, a -> {
                throw new ToolException("Net: Fischer\nNo such place p99.");
            }));
        AgentActivity activity = s.activity();
        assertEquals("Agent: idle", activity.status(System.currentTimeMillis()));

        s.callTool("echo", args("text", "hi"));
        s.callTool("slow", args());
        s.callTool("refuse", args());

        List<AgentActivity.Call> calls = activity.recent();
        assertEquals(List.of("refuse", "slow", "echo"), calls.stream().map(AgentActivity.Call::tool).toList());
        AgentActivity.Call refuse = calls.get(0), slow = calls.get(1), echo = calls.get(2);
        assertEquals("Fischer", echo.net());
        assertEquals("Echoed hi", echo.result());
        assertEquals("{\"text\":\"hi\"}", echo.arguments());
        assertFalse(echo.error());
        assertTrue(slow.durationMillis() >= 60, "duration " + slow.durationMillis());
        assertEquals("", slow.net());
        assertEquals("slept", slow.result());
        assertTrue(refuse.error());
        assertEquals("Fischer", refuse.net());
        assertEquals("No such place p99.", refuse.result());
        assertTrue(echo.startedAt() <= slow.startedAt() && slow.startedAt() <= refuse.startedAt());

        assertNull(activity.running());
        long now = System.currentTimeMillis();
        assertEquals("Agent: connected", activity.status(now));
        assertEquals("Agent: idle", activity.status(now + AgentActivity.CONNECTED_MILLIS + 1));

        s.callTool("nosuchtool", args());
        assertTrue(activity.recent().get(0).error(), "an unknown tool is recorded as an error");

        activity.clear();
        assertEquals(List.of(), activity.recent());
    }

    @Test
    void logIsBoundedAndShortensArgumentsAndResultsWithoutTheToken() throws Exception {
        McpServer s = server(new Tool("echo", "reading", "Echoes.", TEXT_ARG, ThreadMark.ENGINE,
            a -> ToolResult.ok("got " + a.get("text"))));
        for (int i = 0; i < AgentActivity.CAPACITY + 50; i++) {
            s.callTool("echo", args("text", "call " + i));
        }
        List<AgentActivity.Call> calls = s.activity().recent();
        assertEquals(AgentActivity.CAPACITY, calls.size());
        assertEquals("got call " + (AgentActivity.CAPACITY + 49), calls.get(0).result());
        assertEquals("got call 50", calls.get(calls.size() - 1).result());

        String pasted = "my token is " + TOKEN + " " + "x".repeat(500);
        s.callTool("echo", args("text", pasted));
        AgentActivity.Call last = s.activity().recent().get(0);
        assertFalse(last.arguments().contains(TOKEN), last.arguments());
        assertFalse(last.result().contains(TOKEN), last.result());
        assertTrue(last.arguments().contains("••••"), last.arguments());
        assertTrue(last.arguments().length() <= AgentActivity.ARGUMENTS_CHARS, last.arguments());
        assertTrue(last.arguments().endsWith("…"), last.arguments());
        assertTrue(last.result().length() <= AgentActivity.RESULT_CHARS, last.result());
    }

    @Test
    void indicatorSaysWorkingWhileACallRuns() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        McpServer s = server(new Tool("block", "verifying", "Blocks.", OBJECT, ThreadMark.ENGINE, a -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ToolResult.ok("done");
        }));
        Thread caller = new Thread(() -> s.callTool("block", args()));
        caller.start();
        assertTrue(started.await(10, TimeUnit.SECONDS));
        assertEquals("block", s.activity().running());
        assertEquals("Agent: working — block", s.activity().status(System.currentTimeMillis()));
        release.countDown();
        caller.join(10_000);
        assertNull(s.activity().running());
    }

    @Test
    void stopAnswersEveryCallWithTheStoppedMessageUntilContinue() throws Exception {
        int[] runs = {0};
        McpServer s = server(new Tool("count", "reading", "Counts.", OBJECT, ThreadMark.ENGINE, a -> {
            runs[0]++;
            return ToolResult.ok("ran");
        }));
        int[] changes = {0};
        s.activity().addListener(() -> changes[0]++);
        TestTabs.runOnEdt(s.activity()::stopAgent);
        assertTrue(changes[0] > 0, "the indicator is told");
        assertEquals("Agent: stopped by you", s.activity().status(System.currentTimeMillis()));
        for (int i = 0; i < 3; i++) {
            ToolResult r = s.callTool("count", args());
            assertEquals(McpServer.STOPPED_MESSAGE, r.text());
            assertFalse(r.isError(), "a stop is no error, so the agent does not retry");
        }
        assertEquals(0, runs[0], "no tool runs while stopped");
        assertEquals(McpServer.STOPPED_MESSAGE, s.activity().recent().get(0).result());

        s.activity().letContinue();
        assertFalse(s.activity().isStopped());
        assertEquals("ran", s.callTool("count", args()).text());
        assertEquals(1, runs[0]);
    }

    @Test
    void stopIsOnlyVisibleToToolsDuringACall() throws Exception {
        AtomicReference<Boolean> seen = new AtomicReference<>();
        McpServer s = server(new Tool("peek", "reading", "Peeks.", OBJECT, ThreadMark.ENGINE, a -> {
            seen.set(McpServer.stopRequested());
            return ToolResult.ok("peeked");
        }));
        s.callTool("peek", args());
        assertFalse(seen.get());
        s.stopped().set(true);
        assertFalse(McpServer.stopRequested(), "no call runs on this thread");
    }

    @Test
    void stopDuringRandomStepsEndsTheRunWithTheStoppedMessage() throws Exception {
        PetriNetTab tab = TestTabs.load("fischer-protocol.tapn");
        McpServer s = server(SimulatingTools.all(TestTabs.workspace(tab), () -> null).toArray(new Tool[0]));
        ToolResult started = s.callTool("startSimulation", args());
        assertFalse(started.isError(), started.text());
        // An EDT task that posts itself again until the run took 3 steps, then presses Stop agent as the user can.
        int[] stoppedAt = {-1};
        Runnable[] probe = new Runnable[1];
        probe[0] = () -> {
            int steps = tab.getAnimator().getActionHistory().size();
            if (steps < 3) {
                SwingUtilities.invokeLater(probe[0]);
            } else {
                stoppedAt[0] = steps;
                s.activity().stopAgent();
            }
        };
        SwingUtilities.invokeLater(probe[0]);
        ToolResult r = s.callTool("randomSteps", args("count", (long) SimulatingTools.MAX_RANDOM_STEPS, "maxDelay", 3L));
        assertFalse(r.isError(), r.text());
        assertTrue(r.text().startsWith("Net: "), r.text());
        assertTrue(r.text().contains("Stopped early: the user stopped the agent."), r.text());
        assertTrue(r.text().endsWith("\n" + McpServer.STOPPED_MESSAGE), r.text());
        int steps = TestTabs.onEdt(() -> tab.getAnimator().getActionHistory().size());
        assertTrue(stoppedAt[0] >= 3 && steps < 2 * SimulatingTools.MAX_RANDOM_STEPS, "stopped at " + stoppedAt[0] + ", steps " + steps);
        assertTrue(TestTabs.onEdt(tab::isInAnimationMode), "the simulation itself stays");

        assertEquals(McpServer.STOPPED_MESSAGE, s.callTool("getSimulationState", args()).text());
        s.activity().letContinue();
        assertFalse(s.callTool("getSimulationState", args()).isError());
        TestTabs.runOnEdt(tab::toggleAnimationMode);
    }
}
