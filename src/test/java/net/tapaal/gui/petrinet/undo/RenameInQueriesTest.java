package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.TCTL.TCTLTransitionNode;
import dk.aau.cs.TCTL.visitors.RenameTransitionTCTLVisitor;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Renaming a local place or transition changes the queries naming it, not same-named elements of other components. */
class RenameInQueriesTest {

    private static String component(String name, int x) {
        return """
              <net active="true" id="NAME" type="P/T net">
                <place displayName="true" id="P" initialMarking="0" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="X" positionY="90"/>
                <transition angle="0" displayName="true" id="T" infiniteServer="false" name="T" nameOffsetX="0" nameOffsetY="0" player="0" positionX="X" positionY="240" priority="0" urgent="false"/>
                <arc id="A0" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="P" target="T" type="timed" weight="1"/>
              </net>
            """.replace("NAME", name).replace("X", Integer.toString(x));
    }

    private static final String NET = """
        <?xml version="1.0" encoding="UTF-8" standalone="no"?>
        <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
        """ + component("Sender", 90) + component("Receiver", 390) + """
          <query active="true" approximationDenominator="2" capacity="4" discreteInclusion="false" enableOverApproximation="false" enableUnderApproximation="false" extrapolationOption="AUTOMATIC" gcd="true" hashTableSize="MB_16" inclusionPlaces="*NONE*" name="Both" overApproximation="true" pTrie="true" query="EF (Sender.P &gt;= 1 and Receiver.P &gt;= 1)" reduction="true" reductionOption="VerifyTAPN" searchOption="HEURISTIC" symmetry="true" timeDarts="true" traceOption="NONE" useStubbornReduction="true" useTarOption="false"/>
          <feature isColored="false" isGame="false" isStochastic="false" isTimed="true"/>
        </pnml>
        """;

    private static String query(PetriNetTab tab) {
        TAPNQuery query = tab.queries().iterator().next();
        return query.getProperty().toString();
    }

    @Test
    void renamingSendersPlaceLeavesReceiversPlace() throws Exception {
        PetriNetTab tab = TestTabs.fromXml(NET, "rename.tapn");
        TestTabs.runOnEdt(() -> {
            String before = query(tab);
            LocalTimedPlace p = (LocalTimedPlace) tab.network().getTAPNByName("Sender").getPlaceByName("P");
            RenameTimedPlaceCommand rename = new RenameTimedPlaceCommand(tab, p, "P", "X");
            rename.redo();
            assertEquals(before.replace("Sender.P", "Sender.X"), query(tab));
            rename.undo();
            assertEquals(before, query(tab));
        });
    }

    @Test
    void renamingSendersPlaceLeavesAQueryNamingOnlyReceiversPlace() throws Exception {
        // the report of 8 December: EF Receiver.P = 1, then Sender's P renamed to Q
        PetriNetTab tab = TestTabs.fromXml(NET.replace("EF (Sender.P &gt;= 1 and Receiver.P &gt;= 1)", "EF Receiver.P = 1"), "rename-other.tapn");
        TestTabs.runOnEdt(() -> {
            String before = query(tab);
            assertEquals("EF Receiver.P = 1", before.trim());
            LocalTimedPlace p = (LocalTimedPlace) tab.network().getTAPNByName("Sender").getPlaceByName("P");
            RenameTimedPlaceCommand rename = new RenameTimedPlaceCommand(tab, p, "P", "Q");
            rename.redo();
            assertEquals(before, query(tab), "the query names Receiver's P, which keeps its name");
            rename.undo();
            assertEquals(before, query(tab));
        });
    }

    @Test
    void renamingSendersTransitionLeavesReceiversTransition() {
        TCTLTransitionNode sender = new TCTLTransitionNode("Sender", "T");
        TCTLTransitionNode receiver = new TCTLTransitionNode("Receiver", "T");
        TCTLTransitionNode withoutComponent = new TCTLTransitionNode("T");
        RenameTransitionTCTLVisitor rename = new RenameTransitionTCTLVisitor("Sender", "T", "U");
        sender.accept(rename, null);
        receiver.accept(rename, null);
        withoutComponent.accept(rename, null);
        assertEquals("U", sender.getTransition());
        assertEquals("T", receiver.getTransition());
        assertEquals("U", withoutComponent.getTransition());
    }
}
