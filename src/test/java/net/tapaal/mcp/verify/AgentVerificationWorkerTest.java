package net.tapaal.mcp.verify;

import dk.aau.cs.verification.ModelChecker;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.edit.TestTabs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stop ends an agent's verification at once, whatever TAPAAL is doing for it. */
@Timeout(60)
class AgentVerificationWorkerTest {
    private final CountDownLatch verifying = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    /** An engine that has finished, whose answer TAPAAL reads without noticing an interrupt. */
    private ModelChecker busyReading() {
        return (ModelChecker) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ModelChecker.class}, (proxy, method, args) -> {
            if (method.getName().equals("verify")) {
                verifying.countDown();
                while (release.getCount() > 0) Thread.onSpinWait();
            }
            return method.getReturnType() == boolean.class ? (Object) true : null;
        });
    }

    private static File file() throws Exception {
        File f = File.createTempFile("agent-worker-test-", ".xml");
        f.deleteOnExit();
        return f;
    }

    @Test
    void stopDoesNotWaitForAnAnswerBeingRead() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        File made = file();
        List<File> files = new ArrayList<>(List.of(made));
        AgentVerificationWorker worker = new AgentVerificationWorker(busyReading(), new VerificationRunner.AgentMessenger(), new HashMap<>(), "", files);
        try {
            TestTabs.runOnEdt(() -> {
                var query = tab.queries().iterator().next();
                query.setUseOverApproximation(false);
                worker.execute(Verifier.getVerificationOptions(query, false, ""), tab.network(),
                    new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty(), query.getCapacity()), query, tab.getLens());
            });
            assertTrue(verifying.await(30, TimeUnit.SECONDS), "the engine's answer is being read");
            stopEndsIt(worker);
        } finally {
            release.countDown();
        }
        for (int i = 0; i < 500 && made.exists(); i++) Thread.sleep(10);
        assertFalse(made.exists(), "its files are deleted once it has ended");
    }

    @Test
    void aWorkerStoppedBeforeItBeganEndsToo() throws Exception {
        File made = file();
        AgentVerificationWorker worker = new AgentVerificationWorker(busyReading(), new VerificationRunner.AgentMessenger(), new HashMap<>(), "",
            new ArrayList<>(List.of(made)));
        stopEndsIt(worker);
        assertFalse(made.exists());
    }

    /** By itself: before Swing can call done(), which older JDKs do soon after and newer ones late or never. */
    private static void stopEndsIt(AgentVerificationWorker worker) throws Exception {
        TestTabs.runOnEdt(() -> {
            worker.stop();
            assertTrue(worker.result.isDone());
        });
        assertThrows(CancellationException.class, worker.result::get);
    }
}
