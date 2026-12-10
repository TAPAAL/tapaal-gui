package dk.aau.cs.verification.VerifyTAPN;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.Variable;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Colors read for the simulator are of the right type when two color types share color names. */
class ColorTypesOfBindingsAndTuplesTest {

    /** Two integer types share the color names 1..3 (Row 1..4 and Dist 1..3), as in a net of seats. */
    private static final String OVERLAPPING_NAMES = """
        <?xml version="1.0" encoding="UTF-8" standalone="no"?>
        <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
          <declaration><structure><declarations>
            <namedsort id="dot" name="dot"><dot/></namedsort>
            <namedsort id="Row" name="Row"><finiteintrange end="4" start="1"/></namedsort>
            <namedsort id="Dist" name="Dist"><finiteintrange end="3" start="1"/></namedsort>
            <namedsort id="Seat" name="Seat"><productsort><usersort declaration="Row"/><usersort declaration="Dist"/></productsort></namedsort>
            <variabledecl id="r" name="r"><usersort declaration="Row"/></variabledecl>
            <variabledecl id="d" name="d"><usersort declaration="Dist"/></variabledecl>
          </declarations></structure></declaration>
          <net active="true" id="C" type="P/T net">
            <place displayName="true" id="P" initialMarking="0" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="90" positionY="90">
              <type><text>Seat</text><structure><usersort declaration="Seat"/></structure></type>
              <hlinitialMarking><text>1'(4, 2)</text><structure><add><subterm><numberof>
                <subterm><numberconstant value="1"><positive/></numberconstant></subterm>
                <subterm><tuple>
                  <subterm><finiteintrangeconstant value="4"><finiteintrange end="4" start="1"/></finiteintrangeconstant></subterm>
                  <subterm><finiteintrangeconstant value="2"><finiteintrange end="3" start="1"/></finiteintrangeconstant></subterm>
                </tuple></subterm>
              </numberof></subterm></add></structure></hlinitialMarking>
            </place>
            <transition angle="0" displayName="true" id="T" infiniteServer="false" name="T" nameOffsetX="0" nameOffsetY="0" player="0" positionX="270" positionY="90" priority="0" urgent="false"/>
            <arc id="A0" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="P" target="T" type="timed" weight="1">
              <hlinscription><text>1'(r, d)</text><structure><numberof>
                <subterm><numberconstant value="1"><positive/></numberconstant></subterm>
                <subterm><tuple><subterm><variable refvariable="r"/></subterm><subterm><variable refvariable="d"/></subterm></tuple></subterm>
              </numberof></structure></hlinscription>
            </arc>
          </net>
          <feature isColored="true" isGame="false" isStochastic="false" isTimed="true"/>
        </pnml>
        """;

    @Test
    void aBindingsColorIsOfItsVariablesType() throws Exception {
        PetriNetTab tab = TestTabs.fromXml(OVERLAPPING_NAMES, "seats.tapn");
        TestTabs.runOnEdt(() -> {
            // as the interactive engine names a binding of T: r = 4, d = 2 (2 is a color of Row and of Dist)
            String output = "<bindings><transition id=\"T\"><variable id=\"r\"><color>4</color></variable>"
                + "<variable id=\"d\"><color>2</color></variable></transition></bindings>";
            Map<Variable, Color> binding = new ColorBindingParser().parseBindingsForSingleTransition(output, "T", tab.network());
            assertEquals(2, binding.size(), binding.toString());
            for (Map.Entry<Variable, Color> b : binding.entrySet()) {
                assertEquals(b.getKey().getColorType().getName(), b.getValue().getColorType().getName(), b.getKey().getName());
            }
        });
    }
}
