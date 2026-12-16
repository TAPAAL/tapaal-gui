package net.tapaal.mcp.tools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** OnEdt: an abandoned call never runs, and the server's hooks run in the same EDT task as the call. */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class OnEdtTest {
    /** Blocks the EDT until {@code release} (at most 10 s, so a failed test never leaves it blocked); returns once it is. */
    private static void blockEdt(CountDownLatch blocked, CountDownLatch release) throws InterruptedException {
        SwingUtilities.invokeLater(() -> {
            blocked.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(blocked.await(10, TimeUnit.SECONDS), "the EDT took the blocking task");
    }

    /** Waits until {@code caller} waits (for the queued EDT task), rather than for a fixed time. */
    private static void awaitWaiting(Thread caller) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (caller.getState() != Thread.State.WAITING) {
            assertTrue(System.currentTimeMillis() < end, "the caller never waited: " + caller.getState());
            Thread.sleep(5);
        }
    }

    @Test
    void aCallInterruptedWhileQueuedNeverRuns() throws Exception {
        CountDownLatch edtBlocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean ran = new AtomicBoolean();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        blockEdt(edtBlocked, release);
        try {
            Thread caller = new Thread(() -> {
                try {
                    OnEdt.call(() -> {
                        ran.set(true);
                        return "changed";
                    });
                } catch (Throwable t) {
                    thrown.set(t);
                }
            });
            caller.start();
            awaitWaiting(caller); // the call is queued behind the blocked EDT
            caller.interrupt();
            caller.join(5_000);
        } finally {
            release.countDown();
        }
        SwingUtilities.invokeAndWait(() -> { }); // let the EDT run what is queued
        SwingUtilities.invokeAndWait(() -> { });

        assertInstanceOf(ToolException.class, thrown.get());
        assertEquals("The call was interrupted.", thrown.get().getMessage());
        assertFalse(ran.get(), "an abandoned call does nothing when the EDT gets to it");
    }

    @Test
    void theHooksRunInTheSameEdtTaskAsTheCall() throws Exception {
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        OnEdt.Hooks hooks = new OnEdt.Hooks(() -> events.add("before"), () -> events.add("after"));
        // something queued for the EDT meanwhile must not come between the hooks and the call
        String answer = OnEdt.withHooks(hooks, () -> OnEdt.call(() -> {
            SwingUtilities.invokeLater(() -> events.add("other EDT task"));
            events.add("call");
            return "done";
        }));
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals("done", answer);
        assertTrue(hooks.used());
        assertEquals(List.of("before", "call", "after", "other EDT task"), events);

        // every EDT part of a tool runs between the hooks
        events.clear();
        OnEdt.Hooks twice = new OnEdt.Hooks(() -> events.add("before"), () -> events.add("after"));
        OnEdt.withHooks(twice, () -> {
            OnEdt.call(() -> events.add("first"));
            return OnEdt.call(() -> events.add("second"));
        });
        assertEquals(List.of("before", "first", "after", "before", "second", "after"), events);

        // a tool that never reaches its EDT part leaves the hooks to the server
        OnEdt.Hooks unused = new OnEdt.Hooks(() -> events.add("x"), () -> events.add("y"));
        OnEdt.withHooks(unused, () -> "nothing on the EDT");
        assertFalse(unused.used());
    }

    @Test
    void aStartSimulationCancelledWhileQueuedDoesNotStartTheSimulation() throws Exception {
        pipe.gui.petrinet.PetriNetTab tab = net.tapaal.mcp.edit.TestTabs.load("intro-example.tapn");
        Tool start = null;
        for (Tool t : net.tapaal.mcp.simulate.SimulatingTools.all(net.tapaal.mcp.edit.TestTabs.workspace(tab), () -> null)) {
            if (t.name().equals("startSimulation")) start = t;
        }
        Tool startSimulation = start;
        CountDownLatch edtBlocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        blockEdt(edtBlocked, release);
        try {
            Thread caller = new Thread(() -> {
                try {
                    startSimulation.handler().call(java.util.Map.of());
                } catch (Throwable t) {
                    thrown.set(t);
                }
            });
            caller.start();
            awaitWaiting(caller);
            caller.interrupt();
            caller.join(5_000);
        } finally {
            release.countDown();
        }
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
        assertInstanceOf(ToolException.class, thrown.get());
        assertEquals("The call was interrupted.", thrown.get().getMessage());
        assertFalse(net.tapaal.mcp.edit.TestTabs.onEdt(tab::isInAnimationMode), "the cancelled call never entered simulation mode");
    }

    /** An EDT part of a tool that may change something runs only when no dialog shows on the EDT; else it waits again. */
    @Test
    void anEdtPartWaitsAgainWhenADialogShowedMeanwhile() throws Exception {
        java.util.concurrent.atomic.AtomicInteger waits = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger looks = new java.util.concurrent.atomic.AtomicInteger();
        OnEdt.DialogGate gate = new OnEdt.DialogGate() {
            @Override
            public void awaitNoDialog() {
                waits.incrementAndGet();
            }

            @Override
            public String dialogNow() {
                return looks.incrementAndGet() == 1 ? "dialog" : null; // one showed just before the first try
            }
        };
        java.util.concurrent.atomic.AtomicInteger ran = new java.util.concurrent.atomic.AtomicInteger();
        String result = OnEdt.withHooks(new OnEdt.Hooks(() -> { }, () -> { }), gate, () -> OnEdt.call(() -> {
            ran.incrementAndGet();
            return "ran";
        }));
        assertEquals("ran", result);
        assertEquals(1, ran.get(), "it ran once, after the dialog was gone");
        assertEquals(2, waits.get(), "it waited again after the dialog showed");

        // a reading call's parts run at once
        assertEquals("read", OnEdt.withHooks(new OnEdt.Hooks(() -> { }, () -> { }), OnEdt.DialogGate.NONE, () -> OnEdt.call(() -> "read")));
    }
}
