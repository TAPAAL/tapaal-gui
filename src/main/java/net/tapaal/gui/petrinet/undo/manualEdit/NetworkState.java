package net.tapaal.gui.petrinet.undo.manualEdit;

import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.CPN.ColoredTimeInvariant;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.CPN.Expressions.GuardExpression;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import java.util.List;

public class NetworkState {
    private final List<Constant> constants;
    private final List<RealConstant> realConstants;
    private final List<ColorType> colorTypes;
    // With their ids and color types, since an edit changes these in place
    private record VariableState(Variable variable, String id, ColorType colorType) {}
    private final List<VariableState> variables;

    // The parts of the net that a change of a color type updates
    private record PlaceState(ColorType colorType, List<TimedToken> tokens, ArcExpression tokenExpression, List<ColoredTimeInvariant> invariants) {}
    private final Map<TimedPlace, PlaceState> places = new IdentityHashMap<>();
    private final Map<TimedInputArc, ArcExpression> inputArcs = new IdentityHashMap<>();
    private final Map<TimedOutputArc, ArcExpression> outputArcs = new IdentityHashMap<>();
    private final Map<TimedTransition, GuardExpression> guards = new IdentityHashMap<>();

    public NetworkState(TimedArcPetriNetNetwork network) {
        this.constants = network.constants().stream().collect(Collectors.toList());
        this.realConstants = network.realConstants().stream().collect(Collectors.toList());
        this.colorTypes = network.colorTypes().stream().collect(Collectors.toList());
        this.variables = network.variables().stream().map(v -> new VariableState(v, v.getId(), v.getColorType())).collect(Collectors.toList());

        for (TimedPlace place : network.allPlaces()) {
            places.put(place, new PlaceState(place.getColorType(), new ArrayList<>(place.tokens()),
                place.getTokensAsExpression(), new ArrayList<>(place.getCtiList())));
        }

        for (TimedArcPetriNet tapn : network.allTemplates()) {
            tapn.inputArcs().forEach(arc -> inputArcs.put(arc, arc.getArcExpression()));
            tapn.outputArcs().forEach(arc -> outputArcs.put(arc, arc.getExpression()));
            for (TimedTransition transition : tapn.transitions()) {
                // Guards are updated in place
                if (transition.getGuard() != null) guards.put(transition, transition.getGuard().deepCopy());
            }
        }
    }

    /**
     * Changes the declarations of the network, and everything in the net that depends on them, back to this state.
     *
     * @param current the state the network is in now
     */
    public void restore(TimedArcPetriNetNetwork network, NetworkState current) {
        network.getConstantStore().clear();
        network.setConstants(constants);
        network.setRealConstants(realConstants);
        // Copies, since the network changes its lists when a declaration is added or removed
        network.setColorTypes(new ArrayList<>(colorTypes));
        variables.forEach(state -> {
            state.variable().setId(state.id());
            state.variable().setColorType(state.colorType());
        });
        network.setVariables(variables.stream().map(VariableState::variable).collect(Collectors.toCollection(ArrayList::new)));

        if (!colorTypes.equals(current.colorTypes)) {
            places.forEach((place, state) -> {
                network.marking().removePlaceFromMarking(place);
                place.setColorType(state.colorType());
                place.setCtiList(new ArrayList<>(state.invariants()));
                // The stored count is that of the marking being replaced
                place.resetNumberOfTokens();
                place.updateTokens(state.tokens(), state.tokenExpression());
            });
            inputArcs.forEach(TimedInputArc::setExpression);
            outputArcs.forEach(TimedOutputArc::setExpression);
            guards.forEach((transition, guard) -> transition.setGuard(guard.deepCopy()));
        }

        network.rebindConstantRefs();
    }

}
