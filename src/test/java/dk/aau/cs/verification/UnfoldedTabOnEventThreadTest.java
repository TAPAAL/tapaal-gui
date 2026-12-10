package dk.aau.cs.verification;

import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import javax.swing.SwingUtilities;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A verification of a colored net hands back how to build the unfolded net's tab, and the result builds it on the
 * event thread, once, also when asked from the verification's own thread. Before, the verifiers built the tab on the
 * verification thread.
 */
class UnfoldedTabOnEventThreadTest {

    @Test
    void theUnfoldedTabIsBuiltOnceOnTheEventThread() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        AtomicInteger builds = new AtomicInteger();
        AtomicInteger offEventThread = new AtomicInteger();

        PetriNetTab[] got = CompletableFuture.supplyAsync(() -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            VerificationResult<?> result = new VerificationResult<>("done", 0).withUnfoldedTab(() -> {
                builds.incrementAndGet();
                if (!SwingUtilities.isEventDispatchThread()) offEventThread.incrementAndGet();
                return tab;
            });
            return new PetriNetTab[] { result.getUnfoldedTab(), result.getUnfoldedTab() };
        }).get(30, TimeUnit.SECONDS);

        assertSame(tab, got[0]);
        assertSame(tab, got[1]);
        assertEquals(1, builds.get(), "built once");
        assertEquals(0, offEventThread.get(), "built on the event thread");
    }

    @Test
    void aResultWithoutUnfoldingHasNoTab() {
        assertNull(new VerificationResult<>("done", 0).getUnfoldedTab());
        assertNull(new VerificationResult<>("done", 0).withUnfoldedTab(null).getUnfoldedTab());
    }
}
