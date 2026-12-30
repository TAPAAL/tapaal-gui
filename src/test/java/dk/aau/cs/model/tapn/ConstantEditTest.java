package dk.aau.cs.model.tapn;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ColoredTimeInterval;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.CPN.ConstantsParser.ConstantsParser;
import dk.aau.cs.model.CPN.Expressions.*;
import net.tapaal.gui.petrinet.undo.manualEdit.NetworkState;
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

    /** A shared place that is not used in any component, with the invariant < k. */
    private SharedPlace addUnusedSharedPlace(Constant k) {
        SharedPlace shared = new SharedPlace("S", new TimeInvariant(false, new ConstantBound(k)));
        network.add(shared);
        network.buildConstraints();
        return shared;
    }

    @Test
    public void constantOfUnusedSharedPlaceIsUpdated() throws Exception {
        SharedPlace shared = addUnusedSharedPlace(constant("k", 5));

        assertTrue(ConstantsParser.parse("const int k = 7;", network, false));
        assertEquals(7, shared.invariant().upperBound().value());
        assertSame(network.getConstant("k"), ((ConstantBound) shared.invariant().upperBound()).constant());
    }

    @Test
    public void constantOfUnusedSharedPlaceIsChecked() {
        addUnusedSharedPlace(constant("k", 5));

        assertTrue(network.getConstantStore().isConstantInUse("k"));
        assertTrue(network.isConstantUsedAsInteger("k"));
        assertEquals(1, network.findInvalidConstantUses(values("k", 0)).size());
    }

    @Test
    public void constantOfUnusedSharedTransitionIsUpdated() throws Exception {
        SharedTransition shared = new SharedTransition("ST");
        shared.setWeight(new ConstantProbability(constant("w", 2)));
        network.add(shared);
        network.buildConstraints();

        assertTrue(network.getConstantStore().isConstantInUse("w"));
        assertTrue(network.isConstantUsedAsInteger("w"));
        assertTrue(ConstantsParser.parse("const int w = 3;", network, false));
        assertSame(network.getConstant("w"), ((ConstantProbability) shared.getWeight()).constant());
    }

    private static final String COLORS = "type C is [red, green]; type D is [a, b]; ";

    /** Declares the types and gives the place one token with the first color of the given type. */
    private void useType(TimedPlace place, String declarations, String type) throws Exception {
        assertTrue(ConstantsParser.parse(declarations, network, true));
        ColorType colorType = network.getColorTypeByName(type);
        place.setColorType(colorType);
        Vector<ColorExpression> color = new Vector<>();
        color.add(colorType.createColorExpressionForFirstColor());
        Vector<ArcExpression> tokens = new Vector<>();
        tokens.add(new NumberOfExpression(1, color));
        place.updateTokens(List.of(new TimedToken(place, colorType.getFirstColor())), new AddExpression(tokens));
    }

    @Test
    public void constituentsOfUsedProductTypeKeepTheirOrder() {
        ProductType used = product("P", "C", "D");

        assertTrue(used.hasSameConstituentNames(product("P", "C", "D")));
        assertFalse(used.hasSameConstituentNames(product("P", "D", "C")));
        assertFalse(product("P", "C", "C").hasSameConstituentNames(product("P", "C", "D")));
        assertFalse(used.hasSameConstituentNames(product("P", "C")));
    }

    private static ProductType product(String name, String... constituents) {
        ProductType result = new ProductType(name);
        for (String constituent : constituents) {
            result.addType(new ColorType(constituent));
        }
        return result;
    }

    @Test
    public void usedProductTypeFollowsItsConstituents() throws Exception {
        useType(place, COLORS + "type P is <C, D>;", "P");

        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b]; type P is <C, D>;", network, true));
        assertEquals(1, place.tokens().size());
        assertEquals(network.getColorTypeByName("P"), place.getColorType());
    }

    @Test
    public void unusedProductTypeCanBeReordered() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "type P is <C, D>;", network, true));
        assertTrue(ConstantsParser.parse(COLORS + "type P is <D, C>;", network, true));
        assertEquals("D", network.getColorTypeByName("P").getProductColorTypes().get(0).getName());
    }

    @Test
    public void colorTypeEditCanBeUndoneAndRedone() throws Exception {
        useType(place, COLORS, "C");
        checkUndoAndRedo(place);
    }

    @Test
    public void colorTypeEditOfSharedPlacesCanBeUndoneAndRedone() throws Exception {
        SharedPlace shared = new SharedPlace("S");
        network.add(shared);
        useType(shared, COLORS, "C");
        checkUndoAndRedo(shared);

        TimedArcPetriNet other = new TimedArcPetriNet("M");
        network.add(other);
        net.add(shared);
        other.add(shared);
        checkUndoAndRedo(shared);
    }

    @Test
    public void tokenCountFollowsUndoAndRedo() throws Exception {
        useType(place, "type C is [red, green, blue];", "C");
        ColorType colorType = network.getColorTypeByName("C");
        Vector<ColorExpression> all = new Vector<>();
        all.add(new AllExpression(colorType));
        List<TimedToken> tokens = new ArrayList<>();
        colorType.getColors().forEach(color -> tokens.add(new TimedToken(place, color)));
        place.updateTokens(tokens, new AddExpression(new Vector<>(List.of(new NumberOfExpression(1, all)))));
        checkTokenCount(3);

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse("type C is [red, green];", network, true));
        NetworkState after = new NetworkState(network);
        checkTokenCount(2);

        before.restore(network, after);
        checkTokenCount(3);
        after.restore(network, before);
        checkTokenCount(2);
        before.restore(network, after);
        checkTokenCount(3);
    }

    private void checkTokenCount(int count) {
        assertEquals(count, place.tokens().size());
        assertEquals(count, place.numberOfTokens());
    }

    private static final String WITH_VARIABLES = COLORS + "var x in C; var unused in C;";

    /** Declares x with the given id, and uses it on an input arc and in a guard. */
    private Variable useVariable(String id) throws Exception {
        assertTrue(ConstantsParser.parse(WITH_VARIABLES, network, true));
        Variable x = network.getVariableByName("x");
        x.setId(id);
        Vector<ColorExpression> color = new Vector<>();
        color.add(new VariableExpression(x));
        net.add(new TimedInputArc(place, transition, TimeInterval.ZERO_INF, new NumberOfExpression(1, color)));
        transition.setGuard(new EqualityExpression(new VariableExpression(x), new VariableExpression(x)));
        return x;
    }

    /** The arc and the guard must use the variable object of the network, so that they follow when it is renamed. */
    private void checkVariableIsShared(Variable x) {
        assertSame(x, network.getVariableByName("x"));
        assertSame(network.getColorTypeByName("C"), x.getColorType());
        Set<Variable> onArc = new HashSet<>();
        net.inputArcs().iterator().next().getArcExpression().getVariables(onArc);
        assertSame(x, onArc.iterator().next());
        Set<Variable> inGuard = new HashSet<>();
        transition.getGuard().getVariables(inGuard);
        assertSame(x, inGuard.iterator().next());
        assertFalse(network.canVariableBeRemoved(x, new ArrayList<>()));
    }

    @Test
    public void editKeepsVariablesOfArcsAndGuards() throws Exception {
        Variable x = useVariable("x");

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse("const int k = 1; " + WITH_VARIABLES, network, true));
        checkVariableIsShared(x);

        // With a color type that changes, the expressions on arcs are replaced
        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b]; var x in C;", network, true));
        NetworkState after = new NetworkState(network);
        checkVariableIsShared(x);

        before.restore(network, after);
        checkVariableIsShared(x);
        assertNotNull(network.getVariableByName("unused"));
        after.restore(network, before);
        checkVariableIsShared(x);
        assertNull(network.getVariableByName("unused"));
    }

    @Test
    public void editKeepsVariablesWithOtherIds() throws Exception {
        // Older versions wrote the id "Varx" for a variable x
        Variable x = useVariable("Varx");

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse(WITH_VARIABLES, network, true));
        NetworkState after = new NetworkState(network);
        checkVariableIsShared(x);
        assertEquals("x", x.getId());

        before.restore(network, after);
        checkVariableIsShared(x);
        assertEquals("Varx", x.getId());
        after.restore(network, before);
        checkVariableIsShared(x);
        assertEquals("x", x.getId());
    }

    @Test
    public void colorTypeOfUnusedVariableIsRestoredByUndo() throws Exception {
        assertTrue(ConstantsParser.parse(WITH_VARIABLES, network, true));
        Variable unused = network.getVariableByName("unused");

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse(COLORS + "var x in C; var unused in D;", network, true));
        NetworkState after = new NetworkState(network);
        assertEquals("D", unused.getColorType().getName());

        before.restore(network, after);
        assertEquals("C", unused.getColorType().getName());
        after.restore(network, before);
        assertEquals("D", unused.getColorType().getName());
    }

    @Test
    public void colorTypeCanBeRemovedWhenItsVariableGetsAnotherType() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "var unused in C;", network, true));
        Variable unused = network.getVariableByName("unused");

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse("type D is [a, b]; var unused in D;", network, true));
        NetworkState after = new NetworkState(network);
        assertNull(network.getColorTypeByName("C"));
        assertSame(unused, network.getVariableByName("unused"));
        assertSame(network.getColorTypeByName("D"), unused.getColorType());

        before.restore(network, after);
        assertSame(network.getColorTypeByName("C"), unused.getColorType());
        after.restore(network, before);
        assertNull(network.getColorTypeByName("C"));
        assertSame(network.getColorTypeByName("D"), unused.getColorType());
    }

    /** Checks that the edit is refused and changes nothing, and returns the message without its first line. */
    private String refusal(String declarations) throws Exception {
        List<Object> before = declarations();
        List<String> warnings = new ArrayList<>();
        assertFalse(ConstantsParser.parse(declarations, network, true, (title, message) -> warnings.add(message)));
        assertEquals(before, declarations());
        assertEquals(1, warnings.size());
        return warnings.get(0).substring(warnings.get(0).indexOf("\n\n") + 2);
    }

    private List<Object> declarations() {
        List<Object> result = new ArrayList<>(network.colorTypes());
        for (Variable variable : network.variables()) result.add(variable.getName() + " in " + variable.getColorType().getName());
        for (Constant constant : network.constants()) result.add(constant.toString());
        return result;
    }

    private static final String C_REMOVED = "type D is [a, b]; ";

    @Test
    public void colorTypeInGuardCannotBeRemoved() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "var x in C;", network, true));
        ColorType type = network.getColorTypeByName("C");
        transition.setGuard(new EqualityExpression(new UserOperatorExpression(type.getColorByName("red")),
            new UserOperatorExpression(type.getColorByName("green"))));

        // The variable is not a reason, since it no longer has the type
        assertEquals("Colors of color type C are used in transition T", refusal(C_REMOVED + "var x in D;"));
        assertEquals("Colors of color type C are used in transition T", refusal(C_REMOVED));
    }

    @Test
    public void colorTypeOfPlaceCannotBeRemoved() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "var x in C;", network, true));
        place.setColorType(network.getColorTypeByName("C"));

        assertEquals("Color type C is used in place P", refusal(C_REMOVED + "var x in D;"));
    }

    @Test
    public void colorTypeOfUsedVariableCannotBecomeProductType() throws Exception {
        useVariable("x");

        String declarations = C_REMOVED + "type C is <D, D>; var x in C;";
        assertEquals("Color type C is used in variable x", refusal(declarations));
    }

    @Test
    public void colorTypeOfUnusedVariableCanBecomeProductType() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "var x in C;", network, true));
        Variable x = network.getVariableByName("x");
        ColorType oldType = x.getColorType();

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse(C_REMOVED + "type C is <D, D>; var x in C;", network, true));
        NetworkState after = new NetworkState(network);
        ColorType newType = network.getColorTypeByName("C");
        assertInstanceOf(ProductType.class, newType);
        assertSame(newType, x.getColorType());

        before.restore(network, after);
        assertSame(oldType, x.getColorType());
        after.restore(network, before);
        assertSame(newType, x.getColorType());
    }

    @Test
    public void productTypeOfUnusedVariableCanBeReordered() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "type P is <C, D>; var p in P;", network, true));

        assertTrue(ConstantsParser.parse(COLORS + "type P is <D, C>; var p in P;", network, true));
        assertSame(network.getColorTypeByName("P"), network.getVariableByName("p").getColorType());
    }

    @Test
    public void usedVariableKeepsItsType() throws Exception {
        useVariable("x");

        String reasons = refusal(COLORS + "var x in D; var unused in C;");
        assertTrue(reasons.contains("Variable contained on input arc from P to T"), reasons);
        assertTrue(reasons.contains("Variable contained in guard of transition T"), reasons);
    }

    @Test
    public void refusedConstantValueChangesNothing() throws Exception {
        assertTrue(ConstantsParser.parse("const int k = 5;", network, true));
        addInputArc(new TimeInterval(true, new ConstantBound(network.getConstant("k")), new IntBound(10), true), new IntWeight(1));

        assertFalse(refusal("const int k = 11;").isBlank());
        assertEquals(5, network.getConstant("k").value());
    }

    private void checkUndoAndRedo(TimedPlace place) throws Exception {
        ColorType oldType = network.getColorTypeByName("C");
        ArcExpression oldExpression = place.getTokensAsExpression();
        place.setCtiList(new ArrayList<>(List.of(new ColoredTimeInvariant(true, new IntBound(4), oldType.getFirstColor()))));
        TimedInputArc arc = new TimedInputArc(this.place, transition, TimeInterval.ZERO_INF, null);
        if (!net.inputArcs().iterator().hasNext()) net.add(arc);
        ArcExpression oldArcExpression = net.inputArcs().iterator().next().getArcExpression();

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b];", network, true));
        NetworkState after = new NetworkState(network);
        ColorType newType = network.getColorTypeByName("C");
        checkPlace(place, newType);

        before.restore(network, after);
        checkPlace(place, oldType);
        assertEquals(oldExpression, place.getTokensAsExpression());
        assertSame(oldArcExpression, net.inputArcs().iterator().next().getArcExpression());

        after.restore(network, before);
        checkPlace(place, newType);
        before.restore(network, after);
    }

    private void checkPlace(TimedPlace place, ColorType colorType) {
        assertSame(colorType, network.getColorTypeByName("C"));
        assertSame(colorType, place.getColorType());
        assertEquals(1, place.tokens().size());
        assertEquals(1, place.numberOfTokens());
        assertSame(colorType, place.tokens().get(0).color().getColorType());
        assertSame(colorType, place.getCtiList().get(0).getColor().getColorType());
    }

    @Test
    public void guardIsRestoredByUndo() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "var x in C;", network, true));
        ColorType oldType = network.getColorTypeByName("C");
        Variable x = network.getVariableByName("x");
        GuardExpression equal = new EqualityExpression(new VariableExpression(x), new UserOperatorExpression(oldType.getFirstColor()));
        transition.setGuard(new AndExpression(equal, new NotExpression(equal.deepCopy())));
        String oldGuard = transition.getGuard().toString();

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b]; var x in C;", network, true));
        NetworkState after = new NetworkState(network);
        assertEquals(network.getColorTypeByName("C"), colorTypeInGuard());

        before.restore(network, after);
        assertEquals(oldType, colorTypeInGuard());
        assertEquals(oldGuard, transition.getGuard().toString());

        after.restore(network, before);
        assertEquals(network.getColorTypeByName("C"), colorTypeInGuard());
    }

    /** The color type of the color in the first part of the guard. */
    private ColorType colorTypeInGuard() {
        EqualityExpression equal = (EqualityExpression) ((AndExpression) transition.getGuard()).getLeftExpression();
        return ((UserOperatorExpression) equal.getRightExpression()).getUserOperator().getColorType();
    }

    @Test
    public void copiedGuardKeepsProductTypes() throws Exception {
        assertTrue(ConstantsParser.parse(COLORS + "type P is <C, D>;", network, true));
        ColorType type = network.getColorTypeByName("P");
        ColorExpression tuple = type.createColorExpressionForFirstColor();
        EqualityExpression copy = (EqualityExpression) new EqualityExpression(tuple, tuple).deepCopy();

        assertEquals(type, copy.getLeftExpression().getColorType());
    }

    private Color invariantColor() {
        return place.getCtiList().get(0).getColor();
    }

    private void addInvariant(Color color) {
        place.setCtiList(new ArrayList<>(List.of(new ColoredTimeInvariant(true, new IntBound(4), color))));
    }

    @Test
    public void invariantIsKeptWhenProductTypeContainsItsColorType() throws Exception {
        useType(place, COLORS + "type P is <C, D>;", "C");
        addInvariant(place.getColorType().getFirstColor());

        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b]; type P is <C, D>;", network, true));
        assertSame(network.getColorTypeByName("C").getFirstColor(), invariantColor());
        assertEquals("1'red", place.getTokensAsExpression().toString());
        assertSame(network.getColorTypeByName("C"), place.tokens().get(0).color().getColorType());
        assertEquals("C", ((UserOperatorExpression) ((NumberOfExpression) ((AddExpression) place.getTokensAsExpression())
            .getAddExpression().get(0)).getColor().get(0)).getUserOperator().getColorType().getName());
    }

    @Test
    public void invariantIsKeptWhenOtherIntegerTypeChanges() throws Exception {
        useType(place, "type A is [2, 5]; type B is [1, 5];", "A");
        addInvariant(place.getColorType().getFirstColor());

        assertTrue(ConstantsParser.parse("type A is [2, 5]; type B is [3, 5];", network, true));
        assertEquals(network.getColorTypeByName("A").getFirstColor(), invariantColor());
    }

    /** A tuple as in a loaded net: its elements have the product type, and it has the type of its first element. */
    private static Color loadedTuple(ColorType type, String... names) {
        Vector<Color> colors = new Vector<>();
        for (String name : names) {
            colors.add(new Color(type, 0, name));
        }
        return new Color(colors.get(0).getColorType(), 0, colors);
    }

    @Test
    public void tupleInvariantFollowsTheTypeOfItsPlace() throws Exception {
        useType(place, COLORS + "type P is <C, D>; type Q is <C, D>;", "P");
        addInvariant(loadedTuple(place.getColorType(), "red", "a"));

        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b]; type P is <C, D>; type Q is <C, D>;", network, true));
        assertSame(network.getColorTypeByName("P"), invariantColor().getColorType());
        assertSame(network.getColorTypeByName("C").getFirstColor(), invariantColor().getTuple().get(0));
    }

    @Test
    public void colorInTupleInvariantCannotBeRemoved() throws Exception {
        assertTrue(ConstantsParser.parse("type C is [1, 2]; type D is [2, 3]; type P is <C, D>;", network, true));
        ProductType type = (ProductType) network.getColorTypeByName("P");
        ColorType c = network.getColorTypeByName("C");
        ColorType d = network.getColorTypeByName("D");
        place.setColorType(type);

        for (Color color : List.of(loadedTuple(type, "1", "2"), type.getColor(new Vector<>(List.of(c.getColorByName("1"), d.getColorByName("2")))))) {
            addInvariant(color);
            assertFalse(network.canColorBeRemoved(c.getColorByName("1"), new ArrayList<>()));
            assertFalse(network.canColorBeRemoved(d.getColorByName("2"), new ArrayList<>()));
            assertTrue(network.canColorBeRemoved(c.getColorByName("2"), new ArrayList<>()));
            assertTrue(network.canColorBeRemoved(d.getColorByName("3"), new ArrayList<>()));
        }
    }

    private List<String> tokenColors() {
        List<String> colors = new ArrayList<>();
        for (TimedToken token : place.tokens()) {
            colors.add(token.getColor().toString());
        }
        Collections.sort(colors);
        return colors;
    }

    private void markAllColors() {
        ArcExpression all = new NumberOfExpression(1, new Vector<>(List.of(new AllExpression(place.getColorType()))));
        ArcExpression marking = new AddExpression(new Vector<>(List.of(all)));
        place.updateTokens(marking.eval(network.getContext()).getTokens(place), marking);
    }

    @Test
    public void newColorGetsATokenInAMarkingWithAllColors() throws Exception {
        useType(place, "type C is [red, green];", "C");
        markAllColors();
        TimedToken red = place.tokens().stream().filter(t -> t.getColor().getName().equals("red")).findFirst().orElseThrow();
        network.marking().remove(red);
        place.addToken(new TimedToken(place, java.math.BigDecimal.TEN, red.getColor()));

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse("type C is [red, green, blue];", network, true));
        assertEquals(List.of("blue", "green", "red"), tokenColors());
        assertEquals(3, place.numberOfTokens());
        assertEquals(1, place.tokens().stream().filter(t -> t.age().compareTo(java.math.BigDecimal.TEN) == 0).count());

        NetworkState after = new NetworkState(network);
        before.restore(network, after);
        assertEquals(List.of("green", "red"), tokenColors());
        assertEquals(2, place.numberOfTokens());
        after.restore(network, before);
        assertEquals(List.of("blue", "green", "red"), tokenColors());
        assertEquals(3, place.numberOfTokens());
    }

    @Test
    public void tokenCountFollowsARemovedColor() throws Exception {
        useType(place, "type C is [red, green, blue];", "C");
        markAllColors();
        place.setNumberOfTokens(3); // as in a loaded net

        assertTrue(ConstantsParser.parse("type C is [red, green];", network, true));
        assertEquals(List.of("green", "red"), tokenColors());
        assertEquals(2, place.numberOfTokens());
    }

    @Test
    public void newColorGetsTokensInAProductType() throws Exception {
        useType(place, "type C is [red, green]; type D is [a, b]; type P is <C, D>;", "P");
        markAllColors();

        assertTrue(ConstantsParser.parse("type C is [red, green, blue]; type D is [a, b]; type P is <C, D>;", network, true));
        assertEquals(6, place.tokens().size());
        assertEquals(6, new HashSet<>(tokenColors()).size());
        assertEquals(6, place.numberOfTokens());
    }

    @Test
    public void newColorGetsNoTokenInAnotherMarking() throws Exception {
        useType(place, "type C is [red, green];", "C");
        ArcExpression marking = new AddExpression(new Vector<>(List.of(
            new NumberOfExpression(2, new Vector<>(List.of(new UserOperatorExpression(place.getColorType().getFirstColor())))))));
        place.updateTokens(marking.eval(network.getContext()).getTokens(place), marking);

        assertTrue(ConstantsParser.parse("type C is [red, green, blue];", network, true));
        assertEquals(List.of("red", "red"), tokenColors());
    }

    @Test
    public void colorInTimeIntervalCannotBeRemoved() throws Exception {
        useType(place, "type C is [red, green, blue];", "C");
        ColorType c = place.getColorType();
        ArcExpression red = new NumberOfExpression(1, new Vector<>(List.of(new UserOperatorExpression(c.getFirstColor()))));

        TimedInputArc input = new TimedInputArc(place, transition, TimeInterval.ZERO_INF, new IntWeight(1), red);
        input.setColorTimeIntervals(new ArrayList<>(List.of(ColoredTimeInterval.ZERO_INF_DYN_COLOR(c.getColorByName("blue")))));
        net.add(input);
        assertNotNull(refusal("type C is [red, green];"));
        assertTrue(ConstantsParser.parse("type C is [red, blue];", network, true));
    }

    @Test
    public void colorInTimeIntervalOfTransportArcCannotBeRemoved() throws Exception {
        useType(place, "type C is [red, green, blue];", "C");
        ColorType c = place.getColorType();
        ArcExpression red = new NumberOfExpression(1, new Vector<>(List.of(new UserOperatorExpression(c.getFirstColor()))));
        TimedPlace target = new LocalTimedPlace("Q", TimeInvariant.LESS_THAN_INFINITY, c);
        net.add(target);

        TransportArc arc = new TransportArc(place, transition, target, TimeInterval.ZERO_INF, new IntWeight(1), red, red);
        arc.setColorTimeIntervals(new ArrayList<>(List.of(ColoredTimeInterval.ZERO_INF_DYN_COLOR(c.getColorByName("blue")))));
        net.add(arc);
        List<String> messages = new ArrayList<>();
        assertFalse(network.canColorBeRemoved(c.getColorByName("blue"), messages));
        assertEquals(1, messages.size());
        assertTrue(network.canColorBeRemoved(c.getColorByName("green"), new ArrayList<>()));
    }

    private static ArcExpression marking(ColorExpression expression) {
        return new AddExpression(new Vector<>(List.of(new NumberOfExpression(1, new Vector<>(List.of(expression))))));
    }

    private void mark(TimedPlace place, ArcExpression marking) {
        place.updateTokens(marking.eval(network.getContext()).getTokens(place), marking);
    }

    /** One place has all colors of a product type, the other one the tuples (first.all, a). */
    private void checkNewColorInTuple(String first, String product, boolean typed, boolean tupleFirst) throws Exception {
        setUp();
        String declarations = "type " + first + " is [red, green]; type D is [a, b]; type " + product + " is <" + first + ", D>;";
        assertTrue(ConstantsParser.parse(declarations, network, true));
        ProductType type = (ProductType) network.getColorTypeByName(product);
        TimedPlace other = new LocalTimedPlace("Q", TimeInvariant.LESS_THAN_INFINITY, type);
        net.add(other);
        place.setColorType(type);
        TimedPlace tuples = tupleFirst ? place : other;
        TimedPlace all = tupleFirst ? other : place;

        Vector<ColorExpression> elements = new Vector<>(List.of(new AllExpression(type.getConstituents().get(0)),
            new UserOperatorExpression(type.getConstituents().get(1).getColorByName("a"))));
        mark(tuples, marking(typed ? new TupleExpression(elements, type) : new TupleExpression(elements)));
        mark(all, marking(new AllExpression(type)));

        NetworkState before = new NetworkState(network);
        assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
        checkMarking(tuples, 3);
        checkMarking(all, 6);

        NetworkState after = new NetworkState(network);
        before.restore(network, after);
        checkMarking(tuples, 2);
        checkMarking(all, 4);
        after.restore(network, before);
        checkMarking(tuples, 3);
        checkMarking(all, 6);
    }

    private void checkMarking(TimedPlace place, int count) {
        assertEquals(count, place.tokens().size());
        assertEquals(count, place.numberOfTokens());
        assertEquals(count, place.tokens().stream().map(t -> t.getColor().toString()).distinct().count());
        place.tokens().forEach(t -> assertSame(place.getColorType(), t.getColor().getColorType()));
        assertEquals(count, place.getTokensAsExpression().eval(network.getContext()).size());
    }

    @Test
    public void newColorGetsATokenInTuples() throws Exception {
        // The types are updated in the order of a hash map, so also with other names
        for (String[] names : new String[][] {{"C", "P"}, {"P", "C"}, {"Z", "B"}, {"B", "Z"}, {"Col", "Prod"}, {"Prod", "Col"}}) {
            for (boolean typed : new boolean[] {true, false}) {
                checkNewColorInTuple(names[0], names[1], typed, true);
                checkNewColorInTuple(names[0], names[1], typed, false);
            }
        }
    }

    @Test
    public void newColorInTupleGetsTheProductTypeOfThePlace() throws Exception {
        String declarations = "type C is [red, green]; type D is [a, b]; type P is <C, D>; type R is <C, D>;";
        for (String name : List.of("P", "R")) {
            setUp();
            useType(place, declarations, name);
            ProductType type = (ProductType) place.getColorType();
            mark(place, marking(new TupleExpression(new Vector<>(List.of(new AllExpression(type.getConstituents().get(0)),
                new UserOperatorExpression(type.getConstituents().get(1).getColorByName("a")))), type)));

            assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
            assertEquals(List.of("(blue, a)", "(green, a)", "(red, a)"), tokenColors());
            assertTrue(place.tokens().stream().anyMatch(t -> t.getColor().toString().equals("(blue, a)") && t.getColor().getColorType() == place.getColorType()));
        }
    }

    @Test
    public void newColorInSumOfProductColors() throws Exception {
        // P and R have the same constituents
        String declarations = "type C is [red, green]; type D is [a, b]; type P is <C, D>; type R is <C, D>;";
        for (String name : List.of("P", "R")) {
            setUp();
            useType(place, declarations, name);
            ProductType type = (ProductType) place.getColorType();
            ArcExpression all = new NumberOfExpression(1, new Vector<>(List.of(new AllExpression(type))));
            ArcExpression tuples = new NumberOfExpression(1, new Vector<>(List.of(new TupleExpression(new Vector<>(List.of(
                new AllExpression(type.getConstituents().get(0)),
                new UserOperatorExpression(type.getConstituents().get(1).getColorByName("a")))), type))));
            place.updateTokens(List.of(), new AddExpression(new Vector<>(List.of(all, tuples))));

            assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
            assertEquals(List.of("(blue, a)", "(blue, a)", "(blue, b)"), tokenColors());
            place.tokens().forEach(t -> assertSame(place.getColorType(), t.getColor().getColorType()));
        }
    }

    @Test
    public void newColorInProductTypeWithDot() throws Exception {
        String declarations = "type C is [red, green]; type P is <C, dot>;";
        for (boolean tupleFirst : new boolean[] {true, false}) {
            for (boolean constant : new boolean[] {true, false}) {
                setUp();
                useType(place, declarations, "P");
                ProductType type = (ProductType) place.getColorType();
                TimedPlace other = new LocalTimedPlace("Q", TimeInvariant.LESS_THAN_INFINITY, type);
                net.add(other);
                TimedPlace tuples = tupleFirst ? place : other;
                TimedPlace all = tupleFirst ? other : place;
                ColorExpression dot = constant ? new DotConstantExpression() : new UserOperatorExpression(new ColorType("dot") {{ addColor("dot"); }}.getFirstColor());
                mark(tuples, marking(new TupleExpression(new Vector<>(List.of(new AllExpression(type.getConstituents().get(0)), dot)), type)));
                all.updateTokens(tuples.tokens().stream().map(t -> new TimedToken(all, t.getColor())).toList(), marking(new AllExpression(type)));

                assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
                checkMarking(tuples, 3);
                checkMarking(all, 3);
            }
        }
    }

    @Test
    public void newColorInProductTypeWithSeveralDots() throws Exception {
        // The variable is checked against the colors of P, which are computed then
        String declarations = "type C is [red, green]; type P is <dot, C, dot>; var x in C;";
        useType(place, declarations, "P");
        ProductType type = (ProductType) place.getColorType();
        TimedPlace other = new LocalTimedPlace("Q", TimeInvariant.LESS_THAN_INFINITY, type);
        net.add(other);
        mark(place, marking(new TupleExpression(new Vector<>(List.of(new DotConstantExpression(),
            new AllExpression(type.getConstituents().get(1)), new DotConstantExpression())), type)));
        mark(other, marking(new AllExpression(type)));

        assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
        checkMarking(place, 3);
        checkMarking(other, 3);
    }

    @Test
    public void newColorWithAMarkingOfAnotherProductType() throws Exception {
        // Reordering P in the dialog removes the tokens of its places, but leaves the marking expression
        String declarations = "type C is [red, green]; type D is [a, b]; type P is <D, C>; type R is <C, D>;";
        useType(place, declarations, "P");
        ProductType r = (ProductType) network.getColorTypeByName("R");
        place.updateTokens(List.of(), marking(new TupleExpression(new Vector<>(List.of(new AllExpression(r.getConstituents().get(0)),
            new UserOperatorExpression(r.getConstituents().get(1).getColorByName("a")))), place.getColorType())));

        assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
        assertEquals(List.of(), tokenColors());
        assertEquals(0, place.numberOfTokens());
    }

    @Test
    public void markingThatDoesNotFitItsTypeIsNotEvaluated() throws Exception {
        // As after changing P from <C, D> to <C, E> in the dialog
        String types = "type C is [red, green]; type D is [a, b]; type E is [c, d]; type P is <C, E>;";
        for (boolean removeR : new boolean[] {true, false}) {
            setUp();
            useType(place, types + " type R is <C, D>;", "P");
            ProductType r = (ProductType) network.getColorTypeByName("R");
            place.updateTokens(List.of(), marking(new TupleExpression(new Vector<>(List.of(new AllExpression(r.getConstituents().get(0)),
                new UserOperatorExpression(r.getConstituents().get(1).getColorByName("a")))), place.getColorType())));
            TimedPlace other = new LocalTimedPlace("Q", TimeInvariant.LESS_THAN_INFINITY, removeR ? network.getColorTypeByName("C") : r);
            net.add(other);
            mark(other, marking(new AllExpression(other.getColorType())));

            assertTrue(ConstantsParser.parse(types.replace("green]", "green, blue]") + (removeR ? "" : " type R is <C, D>;"), network, true));
            assertEquals(List.of(), tokenColors());
            checkMarking(other, removeR ? 3 : 6);
        }
    }

    // 50 million tuples, which do not fit in the memory of the tests. The name of the variable is compared with the colors.
    private static final String LARGE = "type A is [1, 5000]; type B is [1, 5000]; type L is <A, B, C>; var x in C;";

    @Test
    public void newColorDoesNotComputeTheColorsOfOtherTypes() throws Exception {
        String declarations = "type C is [red, green]; " + LARGE;
        useType(place, declarations, "C");
        markAllColors();

        assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
        assertEquals(List.of("blue", "green", "red"), tokenColors());
    }

    @Test
    public void newColorDoesNotComputeAllColorsForATuple() throws Exception {
        String declarations = "type C is [red, green]; " + LARGE;
        assertTrue(ConstantsParser.parse(declarations, network, true));
        ProductType type = (ProductType) network.getColorTypeByName("L");
        place.setColorType(type);
        Vector<ColorExpression> elements = new Vector<>();
        for (int i = 0; i < 2; i++) elements.add(new UserOperatorExpression(type.getConstituents().get(i).getFirstColor()));
        elements.add(new AllExpression(type.getConstituents().get(2)));
        mark(place, marking(new TupleExpression(elements, type)));

        assertTrue(ConstantsParser.parse(declarations.replace("green]", "green, blue]"), network, true));
        assertEquals(List.of("(1, 1, blue)", "(1, 1, green)", "(1, 1, red)"), tokenColors());
        assertEquals(3, place.numberOfTokens());
    }

    @Test
    public void severalTypesCanChangeTogether() throws Exception {
        useType(place, "type C is [red, green]; type D is [a, b]; type P is <C, D>;", "P");
        markAllColors();
        SharedPlace shared = new SharedPlace("S");
        network.add(shared);
        shared.setColorType(network.getColorTypeByName("C"));
        mark(shared, new AddExpression(new Vector<>(List.of(
            new NumberOfExpression(2, new Vector<>(List.of(new AllExpression(shared.getColorType()))))))));

        assertTrue(ConstantsParser.parse("type C is [blue, green, x]; type D is [b, a, c]; type P is <C, D>;", network, true));
        checkMarking(place, 9);
        assertEquals(6, shared.tokens().size());
        assertEquals(6, shared.numberOfTokens());
    }
}
