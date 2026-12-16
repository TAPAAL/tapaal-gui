package dk.aau.cs.verification.VerifyTAPN;

import dk.aau.cs.verification.VerificationOptions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Engine options the user wrote: the trace is read on the unfolded net the engine writes where they say. */
class RawOptionsUnfoldedPathsTest {
    private static VerificationOptions raw(String text) {
        return new VerificationOptions() {
            {
                useUnfoldedPathsOf(text);
            }

            @Override
            public String toString() {
                return text;
            }
        };
    }

    @Test
    void thePathsComeFromTheText() {
        VerificationOptions o = raw("-t 1 --write-unfolded-queries /tmp/q.xml --write-unfolded-net /tmp/n.pnml --bindings");
        assertEquals("/tmp/n.pnml", o.unfoldedModelPath());
        assertEquals("/tmp/q.xml", o.unfoldedQueriesPath());
    }

    @Test
    void theQuotesOfWindowsPathsAreLeftOut() {
        VerificationOptions o = raw("--write-unfolded-net \"C:\\My Files\\n.pnml\" --write-unfolded-queries \"\"C:\\q.xml\"\" -t 1");
        assertEquals("C:\\My Files\\n.pnml", o.unfoldedModelPath());
        assertEquals("C:\\q.xml", o.unfoldedQueriesPath());
    }

    @Test
    void withoutThemThereAreNone() {
        for (String text : new String[] {null, "", "-t 1"}) {
            assertNull(raw(text).unfoldedModelPath());
            assertNull(raw(text).unfoldedQueriesPath());
        }
    }
}
