package dk.aau.cs.verification.VerifyTAPN;

import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.TCTLTrueNode;
import dk.aau.cs.model.tapn.TAPNQuery;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.QueryResult;
import dk.aau.cs.verification.Stats;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The engines' transition and place statistics, also those of a large unfolded net, which are one very long line each. */
class EngineStatisticsParserTest {
    private static final int SIZE = 200_000;

    private static String output(String transitions, String places) {
        return "Query is satisfied.\n\nTRANSITION STATISTICS\n" + transitions + "\n\nPLACE-BOUND STATISTICS\n" + places + "\n";
    }

    private static String entries(String name, String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < SIZE; i++) out.append('<').append(name).append(i).append(value).append('>');
        return out.toString();
    }

    private static TAPNQuery query() {
        return new TAPNQuery(new TCTLEFNode(new TCTLTrueNode()), 0);
    }

    @Test
    void readsTheStatisticsOfASmallNet() {
        Tuple<QueryResult, Stats> result = new VerifyPNOutputParser(1, 0, query()).parseOutput(output("<T1:3><T2:?>", "<P1;1><P2;?>"));
        assertTrue(result.value1().isQuerySatisfied());
        Stats stats = result.value2();
        assertEquals(2, stats.transitionsCount());
        assertEquals(2, stats.placeBoundCount());
        assertEquals("T1", stats.getTransitionStats(0).value1());
        assertEquals(3, stats.getTransitionStats(0).value2());
        assertEquals("P2", stats.getPlaceBoundStats(1).value1());
        assertEquals(-1, stats.getPlaceBoundStats(1).value2());
    }

    @Test
    void readsTheStatisticsOfALargeNetQuickly() {
        String output = output(entries("T", ":1"), entries("P", ";1"));
        // took minutes to hours when each entry was searched to the end of the line
        Stats untimed = assertTimeoutPreemptively(Duration.ofSeconds(20),
            () -> new VerifyPNOutputParser(1, 0, query()).parseOutput(output).value2());
        assertEquals(SIZE, untimed.transitionsCount());
        assertEquals(SIZE, untimed.placeBoundCount());
        Stats discrete = assertTimeoutPreemptively(Duration.ofSeconds(20),
            () -> new VerifyDTAPNOutputParser(1, 0, query()).parseOutput(output).value2());
        assertEquals(SIZE, discrete.transitionsCount());
        assertEquals(SIZE, discrete.placeBoundCount());
        // this parser does not read the place bounds
        Stats continuous = assertTimeoutPreemptively(Duration.ofSeconds(20),
            () -> new VerifyTAPNOutputParser(1, 0, query()).parseOutput(output).value2());
        assertEquals(SIZE, continuous.transitionsCount());
    }
}
