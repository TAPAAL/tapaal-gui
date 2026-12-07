package pipe.gui.petrinet.animation;

import java.awt.MouseInfo;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.text.ParseException;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Vector;
import java.util.stream.Collectors;

import javax.swing.BoxLayout;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;

import dk.aau.cs.model.tapn.simulation.*;
import net.tapaal.gui.petrinet.animation.AnimationTokenSelectDialog;
import pipe.gui.petrinet.dataLayer.DataLayer;
import net.tapaal.gui.petrinet.Template;
import pipe.gui.MessengerImpl;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.action.GuiAction;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.swingcomponents.EscapableDialog;
import pipe.gui.petrinet.PetriNetTab;
import net.tapaal.gui.petrinet.animation.TransitionFiringComponent;
import net.tapaal.gui.petrinet.dialog.ColoredBindingSelectionDialog;
import dk.aau.cs.model.CPN.Expressions.ExpressionContext;
import dk.aau.cs.model.CPN.Expressions.AllExpression;
import dk.aau.cs.model.CPN.Expressions.Expression;
import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.ProductType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.CPN.Expressions.AddExpression;
import dk.aau.cs.model.CPN.Expressions.ArcExpression;
import dk.aau.cs.model.CPN.Expressions.ColorExpression;
import dk.aau.cs.model.CPN.Expressions.DotConstantExpression;
import dk.aau.cs.model.CPN.Expressions.NumberOfExpression;
import dk.aau.cs.model.CPN.Expressions.TupleExpression;
import dk.aau.cs.model.CPN.Expressions.UserOperatorExpression;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.util.IntervalOperations;
import dk.aau.cs.util.RequireException;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.NameMapping;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerifyTAPN.ColorBindingParser;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import dk.aau.cs.verification.VerifyTAPN.VerifyCPNExporter;
import dk.aau.cs.verification.VerifyTAPN.VerifyTACPNExporter;
import dk.aau.cs.verification.VerifyTAPN.InteractiveHandle;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPNExporter;
import dk.aau.cs.model.tapn.TimeInterval;

public class Animator {
    private final ArrayList<TAPNNetworkTraceStep> actionHistory = new ArrayList<TAPNNetworkTraceStep>();
    private int currentAction = -1;
    private final ArrayList<NetworkMarking> markings = new ArrayList<NetworkMarking>();
    private int currentMarkingIndex = 0;
    private TAPNNetworkTrace trace = null;

    public FiringMode firingmode = new RandomFiringMode();
    private final PetriNetTab tab;
    private NetworkMarking initialMarking;

    private boolean isDisplayingUntimedTrace = false;
    private static boolean isUrgentTransitionEnabled = false;

    private Map<String, TAPNNetworkTrace> traceMap;

    private InteractiveHandle interactiveEngine;
    private boolean isUsingInteractiveEngine;
    private boolean integerDelaysOnly;
    private Map<TimedTransition, List<Map<Variable, Color>>> validBindingsMap;
    private Map<TimedTransition, List<Map<Variable, Color>>> delayEnabledBindingsMap;

    public static boolean isUrgentTransitionEnabled(){
        return isUrgentTransitionEnabled;
    }

    public Animator(PetriNetTab tab) {
        this.tab = tab;
    }

    public void initializeInteractiveEngine() {
        String error = startInteractiveEngine();
        if (error != null) {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), error, "Engine Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** The model file exported for the interactive engine, deleted when the engine is no longer used. */
    private String interactiveModelFile;

    private void deleteInteractiveModelFile() {
        if (interactiveModelFile != null) {
            File f = new File(interactiveModelFile);
            if (!f.delete() && f.exists()) f.deleteOnExit();
            interactiveModelFile = null;
        }
    }

    /** Starts the interactive engine of a colored net without showing a dialog; returns why it failed, or null. */
    public String startInteractiveEngine() {
        if (!tab.getLens().isColored()) return null;

        integerDelaysOnly = tab.getLens().isTimed();
        tab.getAnimationController().setIntegerDelayInput(integerDelaysOnly);

        try {
            TAPNComposer composer = new TAPNComposer(new MessengerImpl(), tab.getGuiModels(), tab.getLens(), false, true);
            Tuple<TimedArcPetriNet, NameMapping> composedModel = composer.transformModel(tab.network());

            VerifyTAPNExporter exporter;
            if (tab.getLens().isTimed()) {
                exporter = new VerifyTACPNExporter();
            } else {
                exporter = new VerifyCPNExporter();
            }

            var exportedModel = exporter.exportModel(composedModel, composer.getGuiModel());
            deleteInteractiveModelFile(); // of an engine started before
            if (exportedModel != null) {
                interactiveModelFile = exportedModel.modelFile();
                new File(interactiveModelFile).deleteOnExit(); // also when the tab is closed or TAPAAL quits while simulating
            }

            interactiveEngine = new InteractiveHandle(tab.network(), composer, composedModel.value2());
            isUsingInteractiveEngine = interactiveEngine.startInteractiveMode(exportedModel.modelFile(), tab.getLens().isTimed());
            if (!isUsingInteractiveEngine) {
                return "Failed to start interactive mode";
            }
        } catch (Exception e) {
            return "Error initializing interactive engine: " + e.getMessage();
        }
        return null;
    }

    /** Whether the interactive engine of a colored net was started and its process still runs. */
    public boolean isUsingInteractiveEngine() {
        return isUsingInteractiveEngine && interactiveEngine != null && interactiveEngine.isRunning();
    }

    /** Colored nets: the valid bindings of the transitions enabled now, from the interactive engine (null before it answered). */
    public Map<TimedTransition, List<Map<Variable, Color>>> getValidBindings() {
        return validBindingsMap;
    }

    /** Colored nets: the bindings of the transitions that become enabled after a delay. */
    public Map<TimedTransition, List<Map<Variable, Color>>> getDelayEnabledBindings() {
        return delayEnabledBindingsMap;
    }

    /** Colored timed nets: per transition and binding, the delay after which it becomes enabled. */
    public Map<TimedTransition, Map<Map<Variable, Color>, BigDecimal>> getBindingDelays() {
        return bindingDelayMap;
    }

    private NetworkMarking currentMarking() {
        return markings.get(currentMarkingIndex);
    }

    public void setTrace(TAPNNetworkTrace trace, Map<String, TAPNNetworkTrace> traceMap) {
        // enter simulation mode first: entering it resets the animator, which forgets the trace map
        tab.setAnimationMode(true, tab.getLens().isColored());
        this.traceMap = traceMap;
        setTrace(trace, 0);
        tab.getAnimationController().updateTraceBox(traceMap);
    }

    public Map<String, TAPNNetworkTrace> getTraceMap() {
        return this.traceMap;
    }

    public void switchTrace(TAPNNetworkTrace trace) {
        setTrace(trace, currentMarkingIndex);
    }

    public void setTrace(TAPNNetworkTrace trace) {
        forgetTraceMap();
        setTrace(trace, 0);
    }

    /** While set, an error in a trace being loaded is kept here instead of being shown in a dialog. */
    private String quietTraceError;
    private boolean quietTrace;

    /**
     * Loads {@code trace} (with the traces of {@code traceMap}, unless it is null) as {@link #setTrace} does, but an error
     * in it opens no dialog: for the AI agent's tools, which must not block TAPAAL's window. Returns the error, or null.
     */
    public String setTraceWithoutDialogs(TAPNNetworkTrace trace, Map<String, TAPNNetworkTrace> traceMap) {
        quietTrace = true;
        quietTraceError = null;
        try {
            if (traceMap == null) setTrace(trace); else setTrace(trace, traceMap);
            return quietTraceError;
        } finally {
            quietTrace = false;
            quietTraceError = null;
        }
    }

    /** Forgets the traces loaded together (and empties their box), so that a later trace or history is not exported under their names. */
    private void forgetTraceMap() {
        if (traceMap != null) {
            traceMap = null;
            tab.getAnimationController().resetTraceBox(true);
        }
    }

    private void setTrace(TAPNNetworkTrace trace, int targetIndex) {
        tab.setAnimationMode(true, tab.getLens().isColored());

        try {
            resetForTraceChange();
            if (trace.isConcreteTrace()) {
                this.trace = trace;
                if (trace.isColoredTrace()) {
                    setColoredTrace(trace);
                    if (trace instanceof ColoredTAPNNetworkTrace coloredTrace && coloredTrace.getTraceType() != TraceType.NOT_EG) {
                        tab.getAnimationHistorySidePanel().setLastShown(coloredTrace.getTraceType());
                    }
                } else {
                    setTimedTrace(trace);
                    TimedTAPNNetworkTrace timedTrace = (TimedTAPNNetworkTrace)trace;
                    if (timedTrace.getTraceType() != TraceType.NOT_EG) { //If the trace was not explicitly set, maybe we have calculated it is deadlock.
                        tab.getAnimationHistorySidePanel().setLastShown(timedTrace.getTraceType());
                    }
                }
            } else {
                setUntimedTrace(trace);
                isDisplayingUntimedTrace = true;
            }
   
            while (trace.isConcreteTrace() && currentMarkingIndex < targetIndex) {
                int previousIndex = currentMarkingIndex;
                extendTrace();
                if (currentMarkingIndex == previousIndex) break;
            }

            currentMarkingIndex = Math.min(targetIndex, markings.size() - 1);
            currentAction = currentMarkingIndex - 1;
            updateBindings(currentAction + 1);
            tab.network().setMarking(markings.get(currentMarkingIndex));
            updateColoredMarking();
            refreshAnimation();
            activeGuiModel().redrawVisibleTokenLists();
            tab.getAnimationHistorySidePanel().setSelectedIndex(currentMarkingIndex);
            updateAnimationButtonsEnabled();
            updateFireableTransitions();
        } catch (Exception e) {
            e.printStackTrace();
            disableTransitions();
            tab.setAnimationMode(false);
            if (quietTrace) {
                quietTraceError = String.valueOf(e.getMessage());
                return;
            }
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "There was an error in the trace. Reason: " + e.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
    }

    private void setUntimedTrace(TAPNNetworkTrace trace) {
        tab.addAbstractAnimationPane();
        AnimationHistoryList untimedAnimationHistory = tab.getUntimedAnimationHistory();
        for(TAPNNetworkTraceStep step : trace){
            untimedAnimationHistory.addHistoryItem(step.toString(), tab.getLens().isColored());
        }

        tab.getUntimedAnimationHistory().setSelectedIndex(0);
        setFiringmode("Random");

        JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
            "The verification process returned an untimed trace.\n\n"
                + "This means that with appropriate time delays the displayed\n"
                + "sequence of discrete transitions can become a concrete trace.\n"
                + "In case of liveness properties (EG, AF) the untimed trace\n"
                + "either ends in a deadlock, a time divergent computation without\n"
                + "any discrete transitions, or it loops back to some earlier configuration.\n"
                + "The user may experiment in the simulator with different time delays\n"
                + "in order to realize the suggested untimed trace in the model.",
            "Verification Information", JOptionPane.INFORMATION_MESSAGE);
    }

    private void setTimedTrace(TAPNNetworkTrace trace) {
        NetworkMarking previousMarking = initialMarking;
        TimedTransition previousTransition = null;
        for (TAPNNetworkTraceStep step : trace) {
            if (step instanceof TAPNNetworkTimedTransitionStep) {
                TimedTransition transition = ((TAPNNetworkTimedTransitionStep) step).getTransition();

                if (previousMarking != null && previousTransition != null) {
                    checkTokensRemoved(previousMarking, previousTransition);
                }

                previousMarking = currentMarking();
                previousTransition = transition;
            }

            addMarking(step, step.performStepFrom(currentMarking()));
        }
    }

    private void setColoredTrace(TAPNNetworkTrace trace) {
        addToColoredTrace(trace);
        updateBindings(0);
    }

    private void addToColoredTrace(Iterable<TAPNNetworkTraceStep> steps) {
        int firstAction = actionHistory.size();
        List<String> historyItems = new ArrayList<>();
        boolean engineMarkingCurrent = false;
        for (var step : steps) {
            NetworkMarking marking;
            if (step instanceof TAPNNetworkColoredTransitionStep) {
                var coloredStep = (TAPNNetworkColoredTransitionStep)step;
                marking = coloredStep.getMarking();
                if (marking == null && isUsingInteractiveEngine) {
                    if (!engineMarkingCurrent) {
                        tab.network().setMarking(currentMarking());
                        updateColoredMarking();
                        interactiveEngine.sendMarking(currentMarking());
                    }
                    
                    marking = interactiveEngine.sendTransition(coloredStep.getTransition(), coloredStep.getBindings());
                    engineMarkingCurrent = marking != null;
                    coloredStep.setMarking(marking);
                } else {
                    engineMarkingCurrent = false;
                }
            } else if (step instanceof TAPNNetworkTimeDelayStep) {
                var delayStep = (TAPNNetworkTimeDelayStep)step;
                marking = currentMarking().delay(delayStep.getDelay());
                engineMarkingCurrent = false;
            } else {
                continue;
            }

            historyItems.add(step.toString());
            actionHistory.add(step);
            markings.add(marking != null ? marking : currentMarking());
            currentAction++;
            currentMarkingIndex++;
        }

        var history = tab.getAnimationHistorySidePanel();
        history.getListModel().addAll(firstAction + 1, historyItems);
        for (int i = firstAction; i < actionHistory.size(); ++i) {
            if (actionHistory.get(i) instanceof TAPNNetworkColoredTransitionStep step) {
                history.setTooltipForIndex(i + 1, ColorBindingParser.createTooltip(step.getBindings()));
            }
        }
    }

    /**
     * Checks if the number of tokens removed from a place is as expected, otherwise shows an error message
     */
    private void checkTokensRemoved(NetworkMarking previousMarking, TimedTransition previousTransition) {
        if (tab.getLens().isStochastic()) return;
        for (TimedInputArc inputArc : previousTransition.getInputArcs()) {
            int tokensBefore = previousMarking.getTokensFor(inputArc.source()).size();
            
            int newTokens = 0;
            for (TimedOutputArc outputArc : previousTransition.getOutputArcs()) {
                if (outputArc.destination().equals(inputArc.source())) {
                    newTokens += outputArc.getWeight().value();
                }
            }

            int tokensAfter = currentMarking().getTokensFor(inputArc.source()).size() + newTokens;
            int tokenDelta = Math.abs(tokensBefore - tokensAfter);

            if (tokenDelta != inputArc.getWeight().value()) {
                String errorStr = "Error executing trace: expected to have " + inputArc.getWeight().value();
                errorStr += inputArc.getWeight().value() == 1 ? " token" : " tokens"; 
                errorStr += " in place " + inputArc.source().name() + ", but had " + tokenDelta;
                errorStr += tokenDelta == 1 ? " token" : " tokens";
                errorStr += " in step number " + currentMarkingIndex;
                JOptionPane.showMessageDialog(TAPAALGUI.getApp(), errorStr, "Error", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void addToTimedTrace(List<TAPNNetworkTraceStep> stepList){
        for (TAPNNetworkTraceStep step : stepList) {
            addMarking(step, step.performStepFrom(currentMarking()));
        }
    }

    public NetworkMarking getInitialMarking(){
        return initialMarking;
    }

    private Map<TimedTransition, Map<Map<Variable, Color>, BigDecimal>> bindingDelayMap = new HashMap<>();

    private void updateValidBindingsMap() {
        if (!isUsingInteractiveEngine) return;
        var result = interactiveEngine.sendMarking(currentMarking());
        validBindingsMap = result.validBindings;
        delayEnabledBindingsMap = result.delayEnabledBindings;
        bindingDelayMap = result.bindingDelayMap;
    }

    private boolean isColoredTransitionInMap(TimedTransition transition, Map<TimedTransition, ?> map) {
        if (tab.getLens().isColored() && isUsingInteractiveEngine) {
            if (transition.isShared()) {
                for (var t : transition.sharedTransition().transitions()) {
                    if (map.containsKey(t)) {
                        return true;
                    }
                }
            } else if (map.containsKey(transition)) {
                return true;
            }
        }

        return false;
    }

    private boolean isColoredTransitionEnabled(TimedTransition transition) {
        return isColoredTransitionInMap(transition, validBindingsMap);
    }

    private boolean isColoredTransitionDelayEnabled(TimedTransition transition) {
        return isColoredTransitionInMap(transition, delayEnabledBindingsMap);
    }

    public TimeInterval getColoredTransitionInterval(TimedTransition transition) {
        if (!isUsingInteractiveEngine) return null;
        List<Map<Variable, Color>> bindings = new ArrayList<>();
        var members = transition.isShared() ? transition.sharedTransition().transitions() : List.of(transition);
        for (var member : members) {
            if (validBindingsMap != null) bindings.addAll(validBindingsMap.getOrDefault(member, List.of()));
            if (delayEnabledBindingsMap != null) bindings.addAll(delayEnabledBindingsMap.getOrDefault(member, List.of()));
        }

        return ColoredTransitionIntervals.calculate(transition, bindings, isUrgentTransitionEnabled());
    }

    private void updateFireableTransitionsColored(TransitionFiringComponent transFireComponent) {
        boolean anyTransitionsEnabled = false;
        updateValidBindingsMap();
        for (var template : tab.activeTemplates()) {
            for (var transition : template.model().transitions()) {
                boolean isEnabled = isColoredTransitionEnabled(transition);
                if (transition.isUrgent() && isEnabled) {
                    isUrgentTransitionEnabled = true;
                }
                boolean isDelayEnabled = !isEnabled && TAPAALGUI.isShowingDelayEnabledTransitions() && isColoredTransitionDelayEnabled(transition);
                if (isEnabled || isDelayEnabled) {
                    var guiTransition = template.guiModel().getTransitionByName(transition.name());
                    if (guiTransition != null) {
                        if (isEnabled) {
                            guiTransition.markTransitionEnabled(true);
                        } else {
                            guiTransition.markTransitionDelayEnabled(true);
                        }
                        
                        transFireComponent.addTransition(template, guiTransition);
                        anyTransitionsEnabled = true;
                    }
                }
            }
        }

        if (!anyTransitionsEnabled) {
            tab.getAnimationHistorySidePanel().setLastShown(TraceType.EG_DEADLOCK);
        }
    }

    public void updateFireableTransitions() {
        TransitionFiringComponent transFireComponent = tab.getTransitionFiringComponent();
        transFireComponent.startReInit();

        isUrgentTransitionEnabled = false;

        if (tab.getLens().isColored()) {
            updateFireableTransitionsColored(transFireComponent);
        } else {
            outer: for( Template template : tab.activeTemplates()){
                for (TimedTransition t : template.model().transitions()) {
                    if (t.isUrgent() && t.isEnabled()) {
                        isUrgentTransitionEnabled = true;
                        break outer;
                    }
                }
            }
    
            for (Template template : tab.activeTemplates()) {
                for (Transition t : template.guiModel().transitions()) {
                    if (t.isTransitionEnabled()) {
                        t.markTransitionEnabled(true);
                        transFireComponent.addTransition(template, t);
                    } else if (TAPAALGUI.isShowingDelayEnabledTransitions() &&
                        t.isDelayEnabled() && !isUrgentTransitionEnabled
                    ) {
                        t.markTransitionDelayEnabled(true);
                        transFireComponent.addTransition(template, t);
                    }
                }
            }
        }

        transFireComponent.reInitDone();
    }

    /**
     * Called at end of animation and resets all Transitions to false and
     * unhighlighted
     */
    private void disableTransitions() {
        for (Template template : tab.allTemplates()) {
            for (Transition tempTransition : template.guiModel().transitions()) {
                tempTransition.disableHightlight();
                tempTransition.repaint();
            }
        }
    }

    /**
     * Stores model at start of animation
     */
    public void storeModel() {
        initialMarking = tab.network().marking();
        resethistory();
        markings.add(initialMarking);
        storeTokenState();
        updateColoredMarking();
    }

    /**
     * Restores model at end of animation and sets all transitions to false and
     * unhighlighted
     */
    public void restoreModel() {
        if (tab != null) {
            disableTransitions();
            tab.network().setMarking(initialMarking);
            restoreTokenState();
            currentAction = -1;

            if (isUsingInteractiveEngine) {
                interactiveEngine.stopInteractiveMode();
                isUsingInteractiveEngine = false;
            }
            deleteInteractiveModelFile(); // the engine has stopped (or never ran)
        }
    }

    private Map<TimedPlace, Tuple<List<TimedToken>, ArcExpression>> storedTokenState = new HashMap<>();

    private void storeTokenState() {
        storedTokenState.clear();
        var marking = tab.network().marking();
        for (var template : tab.activeTemplates()) {
            for (var guiPlace : template.guiModel().getPlaces()) {
                var place = ((TimedPlaceComponent)guiPlace).underlyingPlace();
                List<TimedToken> tokensCopy = new ArrayList<>(marking.getTokensFor(place));
                storedTokenState.put(place, new Tuple<>(tokensCopy, place.getTokensAsExpression()));
            }
        }
    }

    private void restoreTokenState() {
        for (var template : tab.activeTemplates()) {
            for (var guiPlace : template.guiModel().getPlaces()) {
                var placeComponent = (TimedPlaceComponent)guiPlace;
                var place = placeComponent.underlyingPlace();
                var state = storedTokenState.get(place);
                if (state != null) {
                    place.resetNumberOfTokensColor();
                    var tokens = state.value1();
                    var expression = state.value2();
                    if (expression != null && containsAllExpression(expression)) {
                        Map<String, ColorType> colorTypes = new HashMap<>();
                        for (var ct : tab.network().colorTypes()) {
                            colorTypes.put(ct.getName(), ct);
                        }

                        var context = new ExpressionContext(null, colorTypes);
                        var multiset = expression.eval(context);
                        if (multiset != null) {
                            tokens = new ArrayList<>(multiset.getTokens(place));
                        }
                    }

                    place.updateTokens(tokens, expression);
                    placeComponent.setUnderlyingPlace(place);
                }
            }
        }

        activeGuiModel().repaintPlaces();
    }

    /**
     * Steps back through previously fired transitions
     *
     * @author jokke refactored and added backwards firing for TAPNTransitions
     */

    public int getCurrentMarkingIndex() {
        return currentMarkingIndex;
    }

    public void seekToMarking(int index) {
        if (index < 0 || index >= tab.getAnimationHistorySidePanel().getListModel().size()) return;

        int target = Math.min(index, markings.size() - 1);
        if (target < 0) return;
        if (target != currentMarkingIndex) {
            if (isDisplayingUntimedTrace) {
                seekSuggestedTrace(target);
            }

            currentMarkingIndex = target;
            currentAction = target - 1;
            tab.getAnimationHistorySidePanel().setSelectedIndex(target);
            restoreCurrentMarking();
        }

        if (index > target) stepForward();
    }

    private void seekSuggestedTrace(int target) {
        var history = tab.getUntimedAnimationHistory();
        int position = history.getSelectedIndex();

        for (int action = currentMarkingIndex; action < target; ++action) {
            if (matchesSuggestedTransition(action, position + 1)) {
                ++position;
            }
        }

        for (int action = currentMarkingIndex - 1; action >= target; --action) {
            if (matchesSuggestedTransition(action, position)) {
                --position;
            }
        }

        history.setSelectedIndex(position);
    }

    private boolean matchesSuggestedTransition(int action, int position) {
        var history = tab.getUntimedAnimationHistory();
        return position > 0 && position < history.getListModel().size()
            && actionHistory.get(action) instanceof TAPNNetworkTimedTransitionStep
            && history.getElement(position).equals(actionHistory.get(action).toString());
    }

    public void stepBack() {
        tab.getAnimationHistorySidePanel().stepBackwards();
        if (!actionHistory.isEmpty() && currentAction >= 0 && currentMarkingIndex > 0) {
            TAPNNetworkTraceStep lastStep = actionHistory.get(currentAction);
            if(isDisplayingUntimedTrace && lastStep instanceof TAPNNetworkTimedTransitionStep){
                AnimationHistoryList untimedAnimationHistory = tab.getUntimedAnimationHistory();
                String previousInUntimedTrace = untimedAnimationHistory.getElement(untimedAnimationHistory.getSelectedIndex());
                if(previousInUntimedTrace.equals(lastStep.toString())){
                    untimedAnimationHistory.stepBackwards();
                }
            }

            currentAction--;
            currentMarkingIndex--;
            restoreCurrentMarking();
        }
    }

    /** Takes back the current step for good: steps back and removes it (and any steps ahead) from the history. */
    public void discardCurrentStep() {
        if (currentMarkingIndex == 0) return;
        stepBack();
        tab.getAnimationHistorySidePanel().clearStepsForward(tab.getLens().isColored());
        removeStoredActions(currentAction + 1);
        updateAnimationButtonsEnabled();
    }

    /**
     * Steps forward through previously fired transitions
     */

    public void stepForward() {
        tab.getAnimationHistorySidePanel().stepForward();
        if (currentAction == actionHistory.size()-1 && trace != null) {
            int selectedIndex = tab.getAnimationHistorySidePanel().getSelectedIndex();
            int action = currentAction;
            int markingIndex = currentMarkingIndex;

            extendTrace();

            tab.getAnimationHistorySidePanel().setSelectedIndex(selectedIndex);
            currentAction = action;
            currentMarkingIndex = markingIndex;
        }
        
        if (currentAction < actionHistory.size() - 1) {
            TAPNNetworkTraceStep nextStep = actionHistory.get(currentAction+1);
            if(isDisplayingUntimedTrace && nextStep instanceof TAPNNetworkTimedTransitionStep){
                AnimationHistoryList untimedAnimationHistory = tab.getUntimedAnimationHistory();
                String nextInUntimedTrace = untimedAnimationHistory.getElement(untimedAnimationHistory.getSelectedIndex()+1);
                if(nextInUntimedTrace.equals(nextStep.toString())){
                    untimedAnimationHistory.stepForward();
                }
            }

            currentAction++;
            currentMarkingIndex++;
            restoreCurrentMarking();
        }
    }

    private void extendTrace() {
        if (trace instanceof TimedTAPNNetworkTrace) {
            TimedTAPNNetworkTrace timedTrace = (TimedTAPNNetworkTrace)trace;
            if (timedTrace.getTraceType() == TraceType.EG_DELAY_FOREVER) {
                addMarking(new TAPNNetworkTimeDelayStep(BigDecimal.ONE), currentMarking().delay(BigDecimal.ONE));
            }

            if (timedTrace.getLoopToIndex() != -1) {
                addToTimedTrace(timedTrace.getLoopSteps());
            }
        } else if (trace instanceof ColoredTAPNNetworkTrace coloredTrace) {
            if (coloredTrace.getTraceType() == TraceType.EG_DELAY_FOREVER) {
                addMarking(new TAPNNetworkTimeDelayStep(BigDecimal.ONE), currentMarking().delay(BigDecimal.ONE));
            }

            if (coloredTrace.getLoopToIndex() != -1) {
                addToColoredTrace(coloredTrace.getLoopSteps());
            }
        }
    }

    private void restoreCurrentMarking() {
        updateBindings(currentAction + 1);
        if (currentMarkingIndex >= 0 && currentMarkingIndex < markings.size()) {
            tab.network().setMarking(markings.get(currentMarkingIndex));
        }

        updateColoredMarking();
        refreshAnimation();
        if (activeGuiModel() != null) {
            activeGuiModel().redrawVisibleTokenLists();
        }

        updateMouseOverInformation();
        reportBlockingPlaces();
    }

    private void updateColoredMarking() {
        if (!tab.getLens().isColored()) return;

        NetworkMarking marking = tab.network().marking();
        var markingMap = marking.getMarkingMap();
        
        for (var template : tab.activeTemplates()) {
            var localMarking = markingMap.get(template.model());
            Map<TimedPlace, List<TimedToken>> placesToTokensCopy = new HashMap<>();
            if (localMarking != null) {
                for (var entry : localMarking.getPlacesToTokensMap().entrySet()) {
                    placesToTokensCopy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
                }
            }
    
            for (var entry : marking.getSharedPlacesTokens().entrySet()) {
                placesToTokensCopy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
     
            for (var guiPlace : template.guiModel().getPlaces()) {
                var placeComponent = (TimedPlaceComponent)guiPlace;
                TimedPlace place = placeComponent.underlyingPlace();
                place.resetNumberOfTokensColor();
                
                if (!placesToTokensCopy.containsKey(place) || placesToTokensCopy.get(place).isEmpty()) {
                    place.updateTokens(new ArrayList<>(), null);
                    placeComponent.setUnderlyingPlace(place);
                    continue;
                }
    
                List<TimedToken> tokens = placesToTokensCopy.get(place);
                
                place.updateTokens(tokens, tokensToExpression(tokens));
                placeComponent.setUnderlyingPlace(place);
            }
        }
    }

    private ArcExpression tokensToExpression(List<TimedToken> tokens) {
        Vector<ArcExpression> numberOfExpressions = new Vector<>();
        Map<Color, Integer> numberOfMap = new HashMap<>();
        for (TimedToken token : tokens) {
            numberOfMap.merge(token.color(), 1, Integer::sum);
        }

        numberOfMap.entrySet().stream()
            .sorted((e1, e2) -> e1.getKey().toString().compareTo(e2.getKey().toString()))
            .forEach(numberOfEntry -> {
                Color color = numberOfEntry.getKey();
                Vector<ColorExpression> colorExpressions = new Vector<>();
                if (color.getColorType().equals(ColorType.COLORTYPE_DOT)) {
                    colorExpressions.add(new DotConstantExpression());
                } else if (color.getColorType().isProductColorType()) {
                    ProductType productType = (ProductType)color.getColorType();
                    Vector<ColorExpression> subColorExpressions = new Vector<>();
                    subColorExpressions.addAll(color.getTuple().stream()
                        .map(UserOperatorExpression::new)
                        .collect(Collectors.toList()));
                    colorExpressions.add(new TupleExpression(subColorExpressions, productType));
                } else {
                    colorExpressions.add(new UserOperatorExpression(color));
                }

                numberOfExpressions.add(new NumberOfExpression(numberOfEntry.getValue(), colorExpressions));
            });

        return new AddExpression(numberOfExpressions);
    }

    private boolean containsAllExpression(Expression expr) {
        if (expr instanceof AllExpression) {
            return true;
        } else if (expr instanceof AddExpression) {
            for (ArcExpression arcExpr : ((AddExpression) expr).getAddExpression()) {
                if (containsAllExpression(arcExpr)) return true;
            }
        } else if (expr instanceof NumberOfExpression) {
            for (ColorExpression e : ((NumberOfExpression) expr).getNumberOfExpression()) {
                if (containsAllExpression(e)) return true;
            }
        } else if (expr instanceof TupleExpression) {
            for (ColorExpression ce : ((TupleExpression) expr).getColors()) {
                if (containsAllExpression(ce)) return true;
            }
        }

        return false;
    }

    private void updateBindings(int stepIdx) {
        if (!tab.getLens().isColored()) return;

        resetBindings();
        if (stepIdx < actionHistory.size() && stepIdx >= 0) {
            TAPNNetworkTraceStep step = actionHistory.get(stepIdx);
            if (step.isColoredTransitionStep()) {
                TAPNNetworkColoredTransitionStep coloredStep = (TAPNNetworkColoredTransitionStep)step;
                TimedTransition transition = coloredStep.getTransition();
                Transition guiTransition = null;
                for (Template template : tab.activeTemplates()) {
                    guiTransition = template.guiModel().getTransitionByName(transition.name());
                    if (guiTransition != null) break;
                }

                if (guiTransition != null) {
                    Map<Variable, Color> bindings = coloredStep.getBindings();
                    guiTransition.setToolTipText(ColorBindingParser.createTooltip(bindings));
                    reloadTooltip(guiTransition);
                }
            }
        }
    }

    private void resetBindings() {
        for (Template template : tab.activeTemplates()) {
            for (Transition guiTransition : template.guiModel().transitions()) {
                guiTransition.setToolTipText(null);
                reloadTooltip(guiTransition);
            }
        }
    }

    private void reloadTooltip(Transition transition) {
        if (transition == null || !transition.isShowing() || !transition.isVisible()) {
            return;
        }

        try {
            var pointerInfo = MouseInfo.getPointerInfo();
            if (pointerInfo == null) {
                return;
            }

            var mousePos = pointerInfo.getLocation();
            if (mousePos == null) {
                return;
            }

            SwingUtilities.convertPointFromScreen(mousePos, transition);
            
            var mouseOver = transition.contains(mousePos);
            if (mouseOver) {
                var manager = ToolTipManager.sharedInstance();
                long time = System.currentTimeMillis();
                manager.mouseMoved(new MouseEvent(transition, -1, time, 0, mousePos.x, mousePos.y, 0, false));
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Make the selected transition in the animation box blink, based on the
     * list element label
     */
    public void blinkSelected(String label) {
        if (label == null) {
            return;
        }

        if (label.contains(" [")) {
            label = label.substring(0, label.indexOf(" ["));
        }

        if (label.contains(".")) {
            label = label.split("\\.")[1];
        }

        if (activeGuiModel() != null) {
            var t = activeGuiModel().getTransitionByName(label);
            if (t != null) {
                t.blink();
            }
        }
    }

    public void dFireTransition(TimedTransition transition) {
        if (tab.getLens().isColored()) {
            fireColoredTransition(transition);
            return;
        }

        if (!TAPAALGUI.isShowingDelayEnabledTransitions() || isUrgentTransitionEnabled()) {
            fireTransition(transition);
            return;
        }

        var dInterval = transition.getdInterval();

        var delayGranularity = tab.getDelayEnabledTransitionControl().getValue();
        //Make sure the granularity is small enough
        var lowerBound = IntervalOperations.getRatBound(dInterval.lowerBound()).getBound();
        if (!dInterval.isLowerBoundNonStrict() && !dInterval.isIncluded(lowerBound.add(delayGranularity))) {
            do {
                delayGranularity = delayGranularity.divide(BigDecimal.TEN);
            } while (delayGranularity.compareTo(new BigDecimal("0.00001")) >= 0 && !dInterval.isIncluded(lowerBound.add(delayGranularity)));
        }

        if (delayGranularity.compareTo(new BigDecimal("0.00001")) < 0) {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "<html>Due to the limit of only five decimal points in the simulator</br> its not possible to fire the transition</html>");
        } else {
            var delay = tab.getDelayEnabledTransitionControl().getDelayMode().GetDelay(transition, dInterval, delayGranularity);
            if (delay != null) {
                if (delay.compareTo(BigDecimal.ZERO) != 0) { //Don't delay if the chosen delay is 0
                    if (!letTimePass(delay)) {
                        return;
                    }
                }

                fireTransition(transition);
            }
        }
    }

    private void fireColoredTransition(TimedTransition transition) {
        if (!validBindingsMap.containsKey(transition) && !delayEnabledBindingsMap.containsKey(transition)) {
            return;
        }
        
        if (trace != null && trace.isColoredTrace()) {
            if (isColoredTransitionEnabled(transition) || isColoredTransitionDelayEnabled(transition)) {
                if (currentAction < actionHistory.size() - 1) {
                    var nextStep = actionHistory.get(currentAction + 1);
                    if (nextStep.isColoredTransitionStep()) {
                        var coloredStep = (TAPNNetworkColoredTransitionStep)nextStep;
                        if (coloredStep.getTransition().equals(transition)) {
                            stepForward();
                            return;
                        }
                    }
                }

                int fireTransition = JOptionPane.showConfirmDialog(TAPAALGUI.getApp(),
                        "Are you sure you want to fire a transition which does not follow the colored trace?\n"
                            + "Firing this transition will discard the colored trace and revert to standard simulation.",
                        "Discarding Colored Trace", JOptionPane.YES_NO_OPTION );

                if (fireTransition == JOptionPane.NO_OPTION) {
                    return;
                }

                removeSetTrace(false);
            } else {
                return;
            }
        }

        if (isUsingInteractiveEngine) {
            var isDelayEnabledOnly = !isColoredTransitionEnabled(transition) && isColoredTransitionDelayEnabled(transition);

            Map<Variable, Color> bindings = new HashMap<>(); 
            var validBindings = validBindingsMap.get(transition);
            if (validBindings == null || validBindings.isEmpty()) {
                validBindings = delayEnabledBindingsMap.get(transition);
            }

            if (validBindings != null && !validBindings.isEmpty()) {
                if (SimulationControl.getInstance().randomSimulation()) {
                    var random = new Random();
                    int randomIndex = random.nextInt(validBindings.size());
                    bindings = validBindings.get(randomIndex);
                } else if (validBindings.size() == 1) {
                    bindings = validBindings.get(0);
                } else {
                    bindings = ColoredBindingSelectionDialog.showDialog(transition, validBindings);
                    if (bindings == null) {
                        return; // Cancelled
                    }
                }
            }

            if (isDelayEnabledOnly && tab.getLens().isTimed()) {
                var bindingDelays = bindingDelayMap.get(transition);
                if (bindingDelays == null && transition.isShared()) {
                    for (var t : transition.sharedTransition().transitions()) {
                        if (bindingDelayMap.containsKey(t)) {
                            bindingDelays = bindingDelayMap.get(t);
                            break;
                        }
                    }
                }

                var minDelay = bindingDelays == null ? null : bindingDelays.get(bindings);
                if (minDelay == null || minDelay.compareTo(BigDecimal.ZERO) <= 0) {
                    minDelay = BigDecimal.ONE;
                }

                if (!letTimePass(minDelay)) {
                    return;
                }
            }

            fireWithBindings(transition, bindings);
        }
    }

    /**
     * Fires a colored transition enabled now with the given binding, without asking for one; with a loaded trace this
     * asks whether to discard it, like firing in the simulator does.
     */
    public void fireColoredTransition(TimedTransition transition, Map<Variable, Color> bindings) {
        if (isUsingInteractiveEngine) fireWithBindings(transition, bindings);
    }

    private void fireWithBindings(TimedTransition transition, Map<Variable, Color> bindings) {
        if (!clearStepsForward()) {
            return;
        }

        NetworkMarking newMarking;

        newMarking = interactiveEngine.sendTransition(transition, bindings);
        if (newMarking == null) {
            return; // the engine did not answer (it stopped): nothing fired
        }
        if (interactiveEngine.getLastBindingsResult() != null) {
            validBindingsMap = interactiveEngine.getLastBindingsResult().validBindings;
            delayEnabledBindingsMap = interactiveEngine.getLastBindingsResult().delayEnabledBindings;
            bindingDelayMap = interactiveEngine.getLastBindingsResult().bindingDelayMap;
        }

        addMarking(new TAPNNetworkColoredTransitionStep(transition, bindings, newMarking), newMarking);

        updateColoredMarking();
        refreshAnimation();
        reportBlockingPlaces();
    }

    /** Fires a transition enabled now (not a colored one), with the firing mode's tokens and without a delay first. */
    public void fireTransitionNow(TimedTransition transition) {
        fireTransition(transition);
    }

    // TODO: Clean up this method
    private void fireTransition(TimedTransition transition) {

        if(!clearStepsForward()){
            return;
        }

        Tuple<NetworkMarking, List<TimedToken>> next = null;
        List<TimedToken> tokensToConsume = null;
        try{
            if (getFiringmode() != null) {
                next = currentMarking().fireTransition(transition, getFiringmode());
            } else {
                tokensToConsume = getTokensToConsume(transition);
                if(tokensToConsume == null) return; // Cancelled
                next = new Tuple<NetworkMarking, List<TimedToken>> (currentMarking().fireTransition(transition, tokensToConsume), tokensToConsume);
            }
        }catch(RequireException e){
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "There was an error firing the transition. Reason: " + e.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        // It is important that this comes after the above, since
        // cancelling the token selection dialogue above should not result in changes
        // to the untimed animation history
        if (isDisplayingUntimedTrace){
            AnimationHistoryList untimedAnimationHistory = tab.getUntimedAnimationHistory();
            if(untimedAnimationHistory.isStepForwardAllowed()){
                String nextFromUntimedTrace = untimedAnimationHistory.getElement(untimedAnimationHistory.getSelectedIndex()+1);

                if(nextFromUntimedTrace.equals(transition.model().name() + "." + transition.name()) || transition.isShared() && nextFromUntimedTrace.equals(transition.name())){
                    untimedAnimationHistory.stepForward();
                }else{
                    int fireTransition = JOptionPane.showConfirmDialog(TAPAALGUI.getApp(),
                        "Are you sure you want to fire a transition which does not follow the untimed trace?\n"
                            + "Firing this transition will discard the untimed trace and revert to standard simulation.",
                        "Discarding Untimed Trace", JOptionPane.YES_NO_OPTION );

                    if (fireTransition == JOptionPane.NO_OPTION){
                        return;
                    }else{
                        removeSetTrace(false);
                    }
                }
            }
        }

        addMarking(new TAPNNetworkTimedTransitionStep(transition, next.value2()), next.value1());
        refreshAnimation();
        updateMouseOverInformation();
        reportBlockingPlaces();

    }

    public boolean letTimePass(BigDecimal delay) {

        if (integerDelaysOnly && delay.stripTrailingZeros().scale() > 0) {
            return false;
        }

        if (delay.compareTo(BigDecimal.ZERO) != 0
            && (isUrgentTransitionEnabled || !currentMarking().isDelayPossible(delay))) {
            return false;
        }

        if(!clearStepsForward()){
            return false;
        }

        boolean result = false;
        if (isUsingInteractiveEngine && tab.getLens().isTimed()) {
            interactiveEngine.sendDelay(delay);
            NetworkMarking delayedMarking = currentMarking().delay(delay);
            addMarking(new TAPNNetworkTimeDelayStep(delay), delayedMarking);
            updateColoredMarking();
            result = true;
        } else {
            NetworkMarking delayedMarking = currentMarking().delay(delay);
            addMarking(new TAPNNetworkTimeDelayStep(delay), delayedMarking);
            result = true;
        }

        refreshAnimation();
        updateMouseOverInformation();
        reportBlockingPlaces();
        return result;
    }

    public void reportBlockingPlaces() {

        try {
            BigDecimal delay = tab.getAnimationController().getCurrentDelay();

            if (delay.signum() < 0) {
                tab.getAnimationController().getOkButton().setEnabled(false);
                tab.getAnimationController().getOkButton().setToolTipText("Time delay is possible only for nonnegative rational numbers");
                return;
            }

            var reasons = new StringBuilder();
            if (isUrgentTransitionEnabled && delay.signum() > 0) {
                reasons.append("Enabled urgent transitions:<br />");
                for (Template template : tab.activeTemplates()) {
                    for (var transition : template.model().transitions()) {
                        if (transition.isUrgent() && (tab.getLens().isColored()
                            ? isColoredTransitionEnabled(transition) : transition.isEnabled())) {
                            reasons.append(template + "." + transition.name() + "<br />");
                        }
                    }
                }
            }

            var blockingPlaces = currentMarking().getBlockingPlaces(delay);
            if (!blockingPlaces.isEmpty()) {
                if (reasons.length() > 0) {
                    reasons.append("<br />");
                }
                reasons.append("Age invariants in the following places:<br />");
                for (var place : blockingPlaces) {
                    reasons.append(place.toString()).append("<br />");
                }
            }

            var delayPossible = reasons.length() == 0;
            tab.getAnimationController().getOkButton().setEnabled(delayPossible);
            tab.getAnimationController().getOkButton().setToolTipText(delayPossible
                ? "Press to add the delay"
                : "<html>Time delay of " + delay + " time unit(s) is disabled due to:<br /><br />" + reasons + "</html>");
        } catch (ParseException | NumberFormatException e) {
            tab.getAnimationController().getOkButton().setEnabled(false);
            tab.getAnimationController().getOkButton().setToolTipText("The text in the input field is not a number");
        }
    }

    private DataLayer activeGuiModel() {
        return tab.currentTemplate().guiModel();
    }

    private void refreshAnimation() {
        activeGuiModel().repaintPlaces();
        disableTransitions();
        updateFireableTransitions();
        updateAnimationButtonsEnabled();
    }

    private void resethistory() {
        actionHistory.clear();
        markings.clear();
        currentAction = -1;
        currentMarkingIndex = 0;
        tab.getAnimationHistorySidePanel().reset(tab.getLens().isColored());
        if(tab.getUntimedAnimationHistory() != null){
            tab.getUntimedAnimationHistory().reset(tab.getLens().isColored());
        }
    }

    public FiringMode getFiringmode() {
        return firingmode;
    }

    // removes stored markings and actions from index "startWith" (included)
    private void removeStoredActions(int startWith) {
        int lastIndex = actionHistory.size() - 1;
        for (int i = startWith; i <= lastIndex; i++) {
            removeLastHistoryStep();
        }
    }

    private void addMarking(TAPNNetworkTraceStep action, NetworkMarking marking) {
        if (currentAction < actionHistory.size() - 1) {
            removeStoredActions(currentAction + 1);
        }

        tab.network().setMarking(marking);
        tab.getAnimationHistorySidePanel().addHistoryItem(action.toString(), tab.getLens().isColored());
        if (action.isColoredTransitionStep()) {
            TAPNNetworkColoredTransitionStep coloredStep = (TAPNNetworkColoredTransitionStep)action;
            Map<Variable, Color> bindings = coloredStep.getBindings();
            tab.getAnimationHistorySidePanel().setTooltipForSelectedItem(ColorBindingParser.createTooltip(bindings));
        } else if (action.isTimedTransitionStep()) {
            var timedStep = (TAPNNetworkTimedTransitionStep)action;
            var transition = timedStep.getTransition();
            Transition guiTransition = null;
            for (Template template : tab.activeTemplates()) {
                if (template.model().equals(transition.model())) {
                    guiTransition = template.guiModel().getTransitionByName(transition.name());
                    break;
                }
            }
            
            if (guiTransition != null) {
                tab.getAnimationHistorySidePanel().setTooltipForSelectedItem(guiTransition.getToolTipText());
            }
        }

        actionHistory.add(action);
        markings.add(marking);
        currentAction++;
        currentMarkingIndex++;
    }

    private void removeLastHistoryStep() {
            actionHistory.remove(actionHistory.size() - 1);
        markings.remove(markings.size() - 1);
    }

    //XXX: should be enum?
    public static final String[] FIRINGMODES = { "Random", "Oldest", "Youngest", "Manual" };
    public void setFiringmode(String t) {
        switch (t) {
            case "Random":
                firingmode = new RandomFiringMode();
                break;
            case "Youngest":
                firingmode = new YoungestFiringMode();
                break;
            case "Oldest":
                firingmode = new OldestFiringMode();
                break;
            case "Manual":
                firingmode = null;
                break;
            default:
                System.err
                    .println("Illegal firing mode mode: " + t + " not found.");
                break;
        }

        tab.getAnimationController().updateFiringModeComboBox();
        tab.getAnimationController().setToolTipText("Select a method for choosing tokens during transition firing");
    }

    public boolean hasNonZeroTrance() {
        return tab.getAnimationHistorySidePanel().getListModel().size() > 1;
    }

    enum FillListStatus{
        lessThanWeight,
        weight,
        moreThanWeight
    }

    //Creates a list of tokens if there is only weight tokens in each of the places
    //Used by getTokensToConsume
    private  FillListStatus fillList(TimedTransition transition, List<TimedToken> listToFill){
        for(TimedInputArc in: transition.getInputArcs()){
            List<TimedToken> elligibleTokens = in.getElligibleTokens();
            if(elligibleTokens.size() < in.getWeight().value()){
                return FillListStatus.lessThanWeight;
            } else if(elligibleTokens.size() == in.getWeight().value()){
                listToFill.addAll(elligibleTokens);
            } else {
                return FillListStatus.moreThanWeight;
            }
        }
        for(TransportArc in: transition.getTransportArcsGoingThrough()){
            List<TimedToken> elligibleTokens = in.getElligibleTokens();
            if(elligibleTokens.size() < in.getWeight().value()){
                return FillListStatus.lessThanWeight;
            } else if(elligibleTokens.size() == in.getWeight().value()){
                listToFill.addAll(elligibleTokens);
            } else {
                return FillListStatus.moreThanWeight;
            }
        }
        return FillListStatus.weight;
    }

    private List<TimedToken> getTokensToConsume(TimedTransition transition){
        List<TimedToken> result = new ArrayList<>();
        var transitions = transition.isShared()
            ? transition.sharedTransition().transitions()
            : List.of(transition);
        for (TimedTransition candidate : transitions) {
            FillListStatus status = fillList(candidate, result);
            if (status == FillListStatus.lessThanWeight) {
                return null;
            } else if(status == FillListStatus.moreThanWeight){
                return showSelectSimulatorDialogue(transition);
            }
        }
        
        return result;
    }

    private List<TimedToken> showSelectSimulatorDialogue(TimedTransition transition) {
        var guiDialog = new EscapableDialog(TAPAALGUI.getApp(), "Select Tokens", true);

        var contentPane = guiDialog.getContentPane();
        contentPane.setLayout(new BoxLayout(contentPane, BoxLayout.PAGE_AXIS));
        var animationSelectmodeDialog = new AnimationTokenSelectDialog(transition);
        contentPane.add(animationSelectmodeDialog);
        guiDialog.setResizable(true);

        // Make window fit contents' preferred size
        guiDialog.pack();

        // Move window to the middle of the screen
        guiDialog.setLocationRelativeTo(TAPAALGUI.getApp());
        guiDialog.setVisible(true);

        return animationSelectmodeDialog.getTokens();
    }

    public void resetForTraceChange() {
        resethistory();
        removeSetTrace(false);
        markings.add(initialMarking);
        tab.network().setMarking(initialMarking);
        tab.getAnimationHistorySidePanel().setLastShown(TraceType.NOT_EG);
    }

    public void reset(boolean keepInitial){
        resethistory();
        removeSetTrace(false);
        if(keepInitial && initialMarking != null){
            markings.add(initialMarking);
            tab.network().setMarking(initialMarking);
            currentAction = -1;
            updateFireableTransitions();
        }

        forgetTraceMap();
    }

    public void resetTraceBox() {
        if(tab.getAnimationController().getTraceBox().getModel().getSize() > 0) {
            tab.getAnimationController().resetTraceBox(true);
        }
    }

    private boolean removeSetTrace(boolean askUser){
        if(askUser && isShowingTrace()){ //Warn about deleting trace
            int answer = JOptionPane.showConfirmDialog(TAPAALGUI.getApp(),
                "You are about to remove the current trace.",
                "Removing Trace", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
            if(answer != JOptionPane.OK_OPTION) return false;
        }
        if(isDisplayingUntimedTrace){
            tab.removeAbstractAnimationPane();
        }
        isDisplayingUntimedTrace = false;
        trace = null;
        return true;
    }

    public TAPNNetworkTrace getTrace(){
        return trace; 
    }

    private boolean clearStepsForward(){
        boolean answer = true;
        if(!isDisplayingUntimedTrace){
            answer = removeSetTrace(true);
        }

        if(answer){
            tab.getAnimationHistorySidePanel().clearStepsForward(tab.getLens().isColored());
        } else if (SimulationControl.getInstance().isRunning()) {
            SimulationControl.stopSimulation();
        }
        return answer;
    }

    public boolean isDisplayingUntimedTrace() {
        return isDisplayingUntimedTrace;
    }

    private boolean isShowingTrace(){
        return isDisplayingUntimedTrace || trace != null;
    }

    public ArrayList<TAPNNetworkTraceStep> getActionHistory() {
        return actionHistory;
    }


    // Headless (no main window) the animator gets inert step actions of its own.
    public final GuiAction stepforwardAction = TAPAALGUI.getAppGui() != null ? TAPAALGUI.getAppGui().stepforwardAction : inertAction("Step forward");
    public final GuiAction stepbackwardAction = TAPAALGUI.getAppGui() != null ? TAPAALGUI.getAppGui().stepbackwardAction : inertAction("Step backward");

    private static GuiAction inertAction(String name) {
        return new GuiAction(name, name) {
            public void actionPerformed(ActionEvent e) {}
        };
    }

    public void updateAnimationButtonsEnabled() {
        AnimationHistoryList animationHistory = tab.getAnimationHistorySidePanel();

        stepforwardAction.setEnabled(animationHistory.isStepForwardAllowed());
        stepbackwardAction.setEnabled(animationHistory.isStepBackAllowed());

    }

    /**
     * Updates the mouseOver label showing token ages in animationmode
     * when a "animation" action is happening. "live updates" any mouseOver label
     */
    private void updateMouseOverInformation() {
        // update mouseOverView
        for (Place p : tab.getModel().getPlaces()) {
            if (((TimedPlaceComponent) p).isAgeOfTokensShown()) {
                ((TimedPlaceComponent) p).showAgeOfTokens(true);
            }
        }
    }
}
