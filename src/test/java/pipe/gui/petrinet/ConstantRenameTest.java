package pipe.gui.petrinet;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.ConstantBound;
import dk.aau.cs.model.tapn.IntBound;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.undo.Command;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Renaming a constant changes every use of it. */
class ConstantRenameTest {

    @Test
    void theColorSpecificInvariantsAndIntervalsFollowTheConstant() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-timed-colored.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNetNetwork network = tab.network();
            network.addConstant("k", 5);
            Constant k = network.getConstant("k");
            Color voter2 = network.getColorByName("Voters2");
            Color voter4 = network.getColorByName("Voters4");

            TimedPlace voting = network.allTemplates().get(0).getPlaceByName("voting");
            List<ColoredTimeInvariant> invariants = new ArrayList<>(voting.getCtiList());
            invariants.add(new ColoredTimeInvariant(true, new ConstantBound(k), voter2));
            voting.setCtiList(invariants);
            TimedInputArc arc = network.allTemplates().get(0).getInputArcFromPlaceToTransition(
                voting, network.allTemplates().get(0).getTransitionByName("no"));
            List<ColoredTimeInterval> intervals = new ArrayList<>(arc.getColorTimeIntervals());
            intervals.add(new ColoredTimeInterval(true, new IntBound(0), new ConstantBound(k), true, voter4));
            arc.setColorTimeIntervals(intervals);

            Command rename = network.updateConstant("k", new Constant("m", 6));
            ColoredTimeInvariant invariant = voting.getCtiList().get(voting.getCtiList().size() - 1);
            ColoredTimeInterval interval = arc.getColorTimeIntervals().get(arc.getColorTimeIntervals().size() - 1);
            assertEquals("m", invariant.upperBound().toString());
            assertEquals(6, invariant.upperBound().value());
            assertEquals("m", interval.upperBound().toString());
            assertEquals(6, interval.upperBound().value());

            rename.undo();
            assertEquals("k", invariant.upperBound().toString());
            assertEquals(5, interval.upperBound().value());
        });
    }
}
