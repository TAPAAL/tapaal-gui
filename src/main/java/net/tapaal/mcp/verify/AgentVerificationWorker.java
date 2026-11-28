package net.tapaal.mcp.verify;

import dk.aau.cs.Messenger;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.VerificationResult;
import net.tapaal.gui.petrinet.verification.RunVerificationBase;
import pipe.gui.petrinet.dataLayer.DataLayer;

import java.util.HashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * TAPAAL's verification worker (translation, engine, trace mapped back by {@link RunVerificationBase#doInBackground})
 * for an agent run: instead of result or error dialogs it completes {@link #result}. When cancelled, it kills the engine
 * and completes {@code result} with a {@link CancellationException}.
 */
final class AgentVerificationWorker extends RunVerificationBase {
    final CompletableFuture<VerificationResult<TAPNNetworkTrace>> result = new CompletableFuture<>();

    AgentVerificationWorker(ModelChecker modelChecker, Messenger messenger, HashMap<TimedArcPetriNet, DataLayer> guiModels, String reducedNetFilePath) {
        super(modelChecker, messenger, guiModels, reducedNetFilePath, false, null);
    }

    /** Stops the run: cancels the worker and kills the engine process. */
    void stop() {
        cancel(true);
        modelChecker.kill();
    }

    @Override
    protected void done() {
        if (isCancelled()) {
            modelChecker.kill();
            result.completeExceptionally(new CancellationException());
            return;
        }
        try {
            result.complete(get());
        } catch (ExecutionException e) {
            result.completeExceptionally(e.getCause() == null ? e : e.getCause());
        } catch (InterruptedException | CancellationException e) {
            result.completeExceptionally(e);
        }
    }

    @Override
    protected boolean showResult(VerificationResult<TAPNNetworkTrace> result) {
        return false; // never called: done() is replaced
    }
}
