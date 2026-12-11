package net.tapaal.mcp.verify;

import dk.aau.cs.util.TempFiles;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A temporary file the engine options cannot make (VerifyTAPNOptions, VerifyDTAPNOptions, VerifyPNOptions report it with
 * TempFiles.failed): in an agent's run it ends the run's query with an error message instead of TAPAAL's error dialog,
 * which would wait for a click from a user who may not be there.
 */
class TempFileFailureTest {

    @Test
    void aFailedTempFileEndsTheCollectingCallWithAMessageAndDeletesTheFilesMadeSoFar() throws Exception {
        List<File> files = new ArrayList<>();
        File[] made = new File[1];
        var e = assertThrows(VerificationRunner.TempFileException.class, () -> VerificationRunner.collectingTempFiles(files, () -> {
            made[0] = TempFiles.create("unfolded-", ".pnml");
            TempFiles.failed(new IOException("No space left on device"));
            return "options";
        }));
        assertTrue(e.getMessage().contains("TAPAAL could not make a temporary file for the engine (No space left on device)"), e.getMessage());
        assertTrue(e.getMessage().contains("nothing was verified"), e.getMessage());
        assertFalse(made[0].exists(), "the file made before the failure is deleted");
        assertTrue(files.isEmpty());
    }

    @Test
    void theFailureIsForgottenAfterwards() throws Exception {
        List<File> first = new ArrayList<>();
        assertThrows(VerificationRunner.TempFileException.class, () -> VerificationRunner.collectingTempFiles(first, () -> {
            TempFiles.failed(new IOException("first"));
            return null;
        }));
        List<File> second = new ArrayList<>();
        assertEquals("ok", VerificationRunner.collectingTempFiles(second, () -> "ok"), "a later run on the same thread is not failed");
    }

    @Test
    void onlyTheFirstFailureIsReported() {
        var e = assertThrows(VerificationRunner.TempFileException.class, () -> VerificationRunner.collectingTempFiles(new ArrayList<>(), () -> {
            TempFiles.failed(new IOException("model file"));
            TempFiles.failed(new IOException("queries file"));
            return null;
        }));
        assertTrue(e.getMessage().contains("(model file)"), e.getMessage());
    }
}
