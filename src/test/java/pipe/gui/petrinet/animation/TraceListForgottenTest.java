package pipe.gui.petrinet.animation;

import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Traces loaded together (a HyperLTL answer) are forgotten when a single trace is loaded or the simulation is
 * reset. Before, the old list stayed, offered in the "Select a trace" box and written by Export trace in place of
 * the trace now shown.
 */
class TraceListForgottenTest {

    private static TAPNNetworkTrace trace(int delay) {
        TimedTAPNNetworkTrace trace = new TimedTAPNNetworkTrace(-1);
        trace.add(new TAPNNetworkTimeDelayStep(BigDecimal.valueOf(delay)));
        trace.setTraceType(dk.aau.cs.verification.VerifyTAPN.TraceType.NOT_EG);
        return trace;
    }

    private static Map<String, TAPNNetworkTrace> twoTraces() {
        Map<String, TAPNNetworkTrace> traces = new LinkedHashMap<>();
        traces.put("T1", trace(1));
        traces.put("T2", trace(2));
        return traces;
    }

    @Test
    void aSingleTraceAfterATraceListForgetsTheList() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Animator animator = tab.getAnimator();
            Map<String, TAPNNetworkTrace> traces = twoTraces();
            animator.setTrace(traces.get("T1"), traces);
            assertSame(traces, animator.getTraceMap(), "the list is kept with its first trace");

            animator.setTrace(trace(3));
            assertNull(animator.getTraceMap(), "a single trace forgets the list");
            tab.setAnimationMode(false);
        });
    }

    @Test
    void resettingTheSimulationForgetsTheList() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Animator animator = tab.getAnimator();
            Map<String, TAPNNetworkTrace> traces = twoTraces();
            animator.setTrace(traces.get("T1"), traces);
            assertSame(traces, animator.getTraceMap());

            animator.reset(true);
            assertNull(animator.getTraceMap(), "a reset forgets the list");
            tab.setAnimationMode(false);
        });
    }
}
