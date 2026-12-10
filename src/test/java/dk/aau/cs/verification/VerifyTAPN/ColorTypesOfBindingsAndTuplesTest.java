package dk.aau.cs.verification.VerifyTAPN;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.TimedToken;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Colors read for the simulator are of the right type when two color types share color names or constituents. */
class ColorTypesOfBindingsAndTuplesTest {

    /** Two product types with the same constituents, Pos = A x A and Pair = A x A; the places are of type PLACE. */
    private static String sameConstituents(String placeType) {
        String tuple = """
            <subterm><numberof><subterm><numberconstant value="1"><positive/></numberconstant></subterm>
              <subterm><tuple>
                <subterm><finiteintrangeconstant value="1"><finiteintrange end="3" start="1"/></finiteintrangeconstant></subterm>
                <subterm><finiteintrangeconstant value="2"><finiteintrange end="3" start="1"/></finiteintrangeconstant></subterm>
              </tuple></subterm></numberof></subterm>""";
        String variables = """
            <numberof><subterm><numberconstant value="1"><positive/></numberconstant></subterm>
              <subterm><tuple><subterm><variable refvariable="a"/></subterm><subterm><variable refvariable="b"/></subterm></tuple></subterm></numberof>""";
        return """
            <?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
              <declaration><structure><declarations>
                <namedsort id="dot" name="dot"><dot/></namedsort>
                <namedsort id="A" name="A"><finiteintrange end="3" start="1"/></namedsort>
                <namedsort id="Pos" name="Pos"><productsort><usersort declaration="A"/><usersort declaration="A"/></productsort></namedsort>
                <namedsort id="Pair" name="Pair"><productsort><usersort declaration="A"/><usersort declaration="A"/></productsort></namedsort>
                <variabledecl id="a" name="a"><usersort declaration="A"/></variabledecl>
                <variabledecl id="b" name="b"><usersort declaration="A"/></variabledecl>
              </declarations></structure></declaration>
              <net active="true" id="C" type="P/T net">
                <place displayName="true" id="P" initialMarking="0" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="90" positionY="90">
                  <type><text>PLACE</text><structure><usersort declaration="PLACE"/></structure></type>
                  <hlinitialMarking><text>1'(1, 2)</text><structure><add>TUPLE</add></structure></hlinitialMarking>
                </place>
                <place displayName="true" id="Q" initialMarking="0" invariant="&lt; inf" name="Q" nameOffsetX="0" nameOffsetY="0" positionX="390" positionY="90">
                  <type><text>PLACE</text><structure><usersort declaration="PLACE"/></structure></type>
                </place>
                <transition angle="0" displayName="true" id="T" infiniteServer="false" name="T" nameOffsetX="0" nameOffsetY="0" player="0" positionX="240" positionY="90" priority="0" urgent="false"/>
                <transition angle="0" displayName="true" id="U" infiniteServer="false" name="U" nameOffsetX="0" nameOffsetY="0" player="0" positionX="540" positionY="90" priority="0" urgent="false"/>
                <arc id="A0" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="P" target="T" type="timed" weight="1">
                  <hlinscription><text>1'(a, b)</text><structure>VARIABLES</structure></hlinscription>
                </arc>
                <arc id="A1" inscription="1" nameOffsetX="0" nameOffsetY="0" source="T" target="Q" type="normal" weight="1">
                  <hlinscription><text>1'(a, b)</text><structure>VARIABLES</structure></hlinscription>
                </arc>
                <arc id="A2" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="Q" target="U" type="timed" weight="1">
                  <hlinscription><text>1'(1, 2)</text><structure>TUPLE</structure></hlinscription>
                </arc>
              </net>
              <feature isColored="true" isGame="false" isStochastic="false" isTimed="true"/>
            </pnml>
            """.replace("PLACE", placeType).replace("VARIABLES", variables).replace("TUPLE", tuple);
    }

    @Test
    void aTupleIsOfItsOwnProductTypeWhenTwoProductsHaveTheSameConstituents() throws Exception {
        for (String type : List.of("Pair", "Pos")) {
            PetriNetTab tab = TestTabs.fromXml(sameConstituents(type), "pairs.tapn");
            TestTabs.runOnEdt(() -> {
                var p = tab.network().getTAPNByName("C").getPlaceByName("P");
                for (TimedToken token : p.tokens()) {
                    // the engine's tokens are of the place's type, so the simulator found no token matching these
                    assertEquals(type, token.color().getColorType().getName(), "the initial token of a " + type + " place");
                }
            });
        }
    }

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
