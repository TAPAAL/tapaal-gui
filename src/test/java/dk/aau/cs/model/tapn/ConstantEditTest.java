package dk.aau.cs.model.tapn;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.CPN.ConstantsParser.ConstantsParser;
import dk.aau.cs.model.CPN.Expressions.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class ConstantEditTest {
    private TimedArcPetriNetNetwork network;
    private TimedArcPetriNet net;
    private TimedPlace place;
    private TimedTransition transition;

    @BeforeEach
    public void setUp() {
        network = new TimedArcPetriNetNetwork();
        net = new TimedArcPetriNet("N");
        network.add(net);
        place = new LocalTimedPlace("P", TimeInvariant.LESS_THAN_INFINITY, ColorType.COLORTYPE_DOT);
        transition = new TimedTransition("T");
        net.add(place);
        net.add(transition);
    }

    private Constant constant(String name, int value) {
        network.addConstant(name, value);
        return network.getConstantStore().getConstantByName(name);
    }

    private static Map<String, Constant> values(Object... namesAndValues) {
        Map<String, Constant> result = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            String name = (String) namesAndValues[i];
            result.put(name, new Constant(name, (Integer) namesAndValues[i + 1]));
        }
        return result;
    }

    private void addInputArc(TimeInterval interval, Weight weight) {
        net.add(new TimedInputArc(place, transition, interval, weight, null));
    }

    @Test
    public void emptyIntervalIsReported() {
        addInputArc(new TimeInterval(true, new ConstantBound(constant("k", 5)), new IntBound(10), true), new IntWeight(1));

        assertEquals(1, network.findInvalidConstantUses(values("k", 11)).size());
        assertTrue(network.findInvalidConstantUses(values("k", 10)).isEmpty());
    }

    @Test
    public void openIntervalNeedsDifferentBounds() {
        addInputArc(new TimeInterval(true, new ConstantBound(constant("k", 5)), new IntBound(10), false), new IntWeight(1));

        assertEquals(1, network.findInvalidConstantUses(values("k", 10)).size());
        assertTrue(network.findInvalidConstantUses(values("k", 9)).isEmpty());
    }

    @Test
    public void bothBoundsCanChangeTogether() {
        addInputArc(new TimeInterval(true, new ConstantBound(constant("a", 1)), new ConstantBound(constant("b", 2)), true), new IntWeight(1));

        assertTrue(network.findInvalidConstantUses(values("a", 11, "b", 12)).isEmpty());
        assertEquals(1, network.findInvalidConstantUses(values("a", 11, "b", 2)).size());
    }

    @Test
    public void unboundedIntervalAllowsAnyValue() {
        addInputArc(new TimeInterval(true, new ConstantBound(constant("k", 5)), Bound.Infinity, false), new IntWeight(1));

        assertTrue(network.findInvalidConstantUses(values("k", Integer.MAX_VALUE)).isEmpty());
    }

    @Test
    public void everyValueOfAConstantIsChecked() {
        addInputArc(new TimeInterval(true, new ConstantBound(constant("k", 5)), new IntBound(10), true), new IntWeight(1));

        var several = Map.of("k", new Constant("k", new LinkedHashSet<>(List.of(5, 11))));
        assertEquals(1, network.findInvalidConstantUses(several).size());
    }

    @Test
    public void unchangedConstantDoesNotBlockOtherEdits() throws Exception {
        network.addConstant("k", new LinkedHashSet<>(List.of(5, 11)));
        Constant k = network.getConstantStore().getConstantByName("k");
        addInputArc(new TimeInterval(true, new ConstantBound(k), new IntBound(10), true), new IntWeight(1));

        assertTrue(ConstantsParser.parse("const int k = {5, 11}; const int z = 1;", network, false));
        var changed = Map.of("k", new Constant("k", new LinkedHashSet<>(List.of(5, 12))));
        assertEquals(1, network.findInvalidConstantUses(changed).size());
    }

    @Test
    public void weightAndStrictInvariantCannotBecomeZero() {
        addInputArc(TimeInterval.ZERO_INF, new ConstantWeight(constant("w", 2)));
        place.setInvariant(new TimeInvariant(false, new ConstantBound(constant("i", 3))));

        assertEquals(1, network.findInvalidConstantUses(values("w", 0, "i", 1)).size());
        assertEquals(1, network.findInvalidConstantUses(values("w", 1, "i", 0)).size());
        assertTrue(network.findInvalidConstantUses(values("w", 1, "i", 1)).isEmpty());
    }

    @Test
    public void variableOnInhibitorArcIsInUse() {
        ColorType colors = new ColorType("C");
        colors.addColor("red");
        Variable used = new Variable("x", "x", colors);
        Variable unused = new Variable("y", "y", colors);
        Vector<ColorExpression> color = new Vector<>();
        color.add(new VariableExpression(used));
        net.add(new TimedInhibitorArc(place, transition, TimeInterval.ZERO_INF, new NumberOfExpression(1, color)));

        assertFalse(network.canVariableBeRemoved(used, new ArrayList<>()));
        assertTrue(network.canVariableBeRemoved(unused, new ArrayList<>()));
    }

    @Test
    public void distributionParameterCanBecomeReal() throws Exception {
        transition.setDistribution(new SMCExponentialDistribution(2));
        transition.getDistribution().getParamRefs().put("rate", constant("rate", 2));

        assertFalse(network.isConstantUsedAsInteger("rate"));
        assertTrue(ConstantsParser.parse("const real rate = 2.5;", network, false));
        assertEquals(2.5, network.getRealConstant("rate").value());
        assertSame(network.getRealConstant("rate"), transition.getDistribution().getParamRefs().get("rate"));
    }

    @Test
    public void constantInIntervalOrWeightIsUsedAsInteger() {
        addInputArc(new TimeInterval(true, new ConstantBound(constant("k", 5)), Bound.Infinity, false), new ConstantWeight(constant("w", 2)));

        assertTrue(network.isConstantUsedAsInteger("k"));
        assertTrue(network.isConstantUsedAsInteger("w"));
        assertFalse(network.isConstantUsedAsInteger("other"));
    }
}
