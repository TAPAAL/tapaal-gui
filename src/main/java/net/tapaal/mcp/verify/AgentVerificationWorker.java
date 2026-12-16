package net.tapaal.mcp.verify;

import dk.aau.cs.Messenger;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.VerificationResult;
import net.tapaal.gui.petrinet.verification.RunVerificationBase;
import pipe.gui.petrinet.dataLayer.DataLayer;

import dk.aau.cs.util.MemoryMonitor;
import dk.aau.cs.util.TempFiles;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * TAPAAL's verification worker (translation, engine, trace mapped back by {@link RunVerificationBase#doInBackground})
 * for an agent run: instead of result or error dialogs it completes {@link #result}. When stopped, it kills the engine
 * and completes {@code result} with a {@link CancellationException}.
 */
final class AgentVerificationWorker extends RunVerificationBase {
    final CompletableFuture<VerificationResult<TAPNNetworkTrace>> result = new CompletableFuture<>();

    /** The engine's temporary files (exported model and queries, unfolded net), also those made with the options. */
    private final List<File> tempFiles;

    /** @param tempFiles the temporary files the options made already (collected with {@link TempFiles}); the run's own are added */
    AgentVerificationWorker(ModelChecker modelChecker, Messenger messenger, HashMap<TimedArcPetriNet, DataLayer> guiModels,
                            String reducedNetFilePath, List<File> tempFiles) {
        super(modelChecker, messenger, guiModels, reducedNetFilePath, false, null);
        this.tempFiles = tempFiles;
    }

    /** TAPAAL's verification, after which the engine's temporary files are deleted (TAPAAL's own runs leave them). */
    @Override
    protected VerificationResult<TAPNNetworkTrace> doInBackground() throws Exception {
        try {
            // the engine is left out of TAPAAL's shared memory monitor, which a verification of the user's may use
            return MemoryMonitor.privately(() -> TempFiles.collecting(tempFiles, () -> super.doInBackground()));
        } finally {
            TempFiles.delete(tempFiles);
        }
    }

    /**
     * Stops the run: cancels the worker, kills the engine process and completes {@link #result} at once. Not only in
     * {@link #done}: Swing calls that after doInBackground has ended, which may still be reading a large answer of an
     * engine that has finished, and never when the worker had not begun. What it still does is thrown away.
     */
    void stop() {
        boolean begun = getState() != StateValue.PENDING;
        cancel(true);
        try {
            modelChecker.kill();
        } finally {
            result.completeExceptionally(new CancellationException());
            // the files the options made; once begun, doInBackground deletes them when it ends
            if (!begun) TempFiles.delete(tempFiles);
        }
    }

    @Override
    protected void done() {
        if (isCancelled()) {
            modelChecker.kill();
            // stopped before doInBackground began: the files the options made are deleted here (else it deletes them)
            TempFiles.delete(tempFiles);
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
