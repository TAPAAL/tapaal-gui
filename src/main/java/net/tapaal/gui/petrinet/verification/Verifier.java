package net.tapaal.gui.petrinet.verification;

import javax.swing.JOptionPane;
import javax.swing.JSpinner;

import com.sun.jna.Platform;

import net.tapaal.gui.petrinet.TAPNLens;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.verification.VerifyTAPN.*;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.TAPAALGUI;
import pipe.gui.FileFinder;
import pipe.gui.MessengerImpl;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.VerificationCallback;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.UPPAAL.UppaalIconSelector;
import dk.aau.cs.verification.UPPAAL.Verifyta;
import dk.aau.cs.verification.UPPAAL.VerifytaOptions;
import java.util.HashMap;
import java.io.File;
import java.io.IOException;

/**
 * Implements of class for handling integrated Uppaal Verification
 * 
 * Copyright 2009 Author Kenneth Yrke Joergensen <kenneth@yrke.dk>
 * 
 * Licensed under the Open Software License version 3.0
 */

public class Verifier {
    private static File reducedNetTempFile = null;

    private static Verifyta getVerifyta() {
        Verifyta verifyta = new Verifyta(new FileFinder(), new MessengerImpl());
        verifyta.setup();
        return verifyta;
    }

    private static VerifyTAPN getVerifyTAPN() {
        VerifyTAPN verifytapn = new VerifyTAPN(new FileFinder(), new MessengerImpl());
        verifytapn.setup();
        return verifytapn;
    }

    public static VerifyDTAPN getVerifyDTAPN() {
        VerifyDTAPN verifydtapn = new VerifyDTAPN(new FileFinder(), new MessengerImpl());
        verifydtapn.setup();
        return verifydtapn;
    }

    public static VerifyPN getVerifyPN() {
        VerifyPN verifypn = new VerifyPN(new FileFinder(), new MessengerImpl());
        verifypn.setup();
        return verifypn;
    }

    public static TAPNQuery convertQuery(TAPNQuery query, TAPNLens lens) {
        if (lens == null) return query;

        TAPNQuery newQuery = query;
        if (!lens.isTimed() && query.getReductionOption() != ReductionOption.VerifyPN) {
            newQuery = new TAPNQuery(
                query.getName(),
                query.getCapacity(),
                query.getProperty().copy(),
                query.getTraceOption(),
                query.getSearchOption(),
                ReductionOption.VerifyPN,
                false,
                false,
                false,
                false,
                false,
                !lens.isGame() && query.useReduction(),
                null,
                null,
                query.inclusionPlaces(),
                false,
                false,
                0,
                lens.isColored() && query.usePartitioning(),
                lens.isColored() && query.useColorFixpoint(),
                lens.isColored() && query.useSymmetricVars(),
                lens.isColored(),
                query.useColoredReduction());
            newQuery.setCategory(TAPNQuery.QueryCategory.CTL);
            newQuery.setUseSiphontrap(query.isSiphontrapEnabled());
            newQuery.setUseQueryReduction(query.isQueryReductionEnabled());
            newQuery.setUseStubbornReduction(query.isStubbornReductionEnabled());
            newQuery.setUseTarOption(query.isTarOptionEnabled());
            newQuery.setUseTarjan(query.isTarjan());
            newQuery.setUseExplicitSearch(query.useExplicitSearch());
            newQuery.setTraceInOriginalNet(query.traceInOriginalNet());
        } else if (lens.isTimed() && query.getReductionOption() == ReductionOption.VerifyPN) {
            newQuery = new TAPNQuery(
                query.getName(),
                query.getCapacity(),
                query.getProperty().copy(),
                query.getTraceOption(),
                query.getSearchOption(),
                ReductionOption.VerifyDTAPN,
                query.useSymmetry(),
                query.useGCD(),
                query.useTimeDarts(),
                query.usePTrie(),
                query.useOverApproximation(),
                query.useReduction(),
                null,
                null,
                query.inclusionPlaces(),
                query.isOverApproximationEnabled(),
                query.isUnderApproximationEnabled(),
                query.approximationDenominator(),
                lens.isColored() && query.usePartitioning(),
                lens.isColored() && query.useColorFixpoint(),
                lens.isColored() && query.useSymmetricVars(),
                lens.isColored(),
                false);
            newQuery.setUseStubbornReduction(query.isStubbornReductionEnabled());
            newQuery.setUseExplicitSearch(query.useExplicitSearch());
            newQuery.setTraceInOriginalNet(query.traceInOriginalNet());
        }

        return newQuery;
    }

    public static TAPNQuery convertQuery(TAPNQuery query, TAPNLens lens, TimedArcPetriNetNetwork network) {
        TAPNQuery convertedQuery = convertQuery(query, lens);
        EngineSupportOptions engine = EngineSupportOptions.fromReductionOption(convertedQuery.getReductionOption());
        if (hasNonzeroInitialTokenAges(network) && (engine == null || !engine.supportsNonzeroInitialTokenAges())) {
            convertedQuery = convertedQuery.copy();
            convertedQuery.setReductionOption(ReductionOption.VerifyDTAPN);
        }
        return convertedQuery;
    }

    public static boolean hasNonzeroInitialTokenAges(TimedArcPetriNetNetwork network) {
        return hasNonzeroTokenAges(network, network.marking());
    }

    /**
     * Whether {@code marking} has a token of non-zero age in an active component. Pass the initial marking: in
     * simulation mode the network holds the simulation's current marking, whose tokens have aged.
     */
    public static boolean hasNonzeroTokenAges(TimedArcPetriNetNetwork network, NetworkMarking marking) {
        return network.activeTemplates().stream()
            .flatMap(template -> template.places().stream())
            .flatMap(place -> marking.getTokensFor(place).stream())
            .anyMatch(token -> token.age().signum() != 0);
    }

    public static ModelChecker getModelChecker(TAPNQuery query) {
        if (query.getReductionOption() == ReductionOption.VerifyTAPN) {
            return getVerifyTAPN();
        } else if (query.getReductionOption() == ReductionOption.VerifyDTAPN) {
            return getVerifyDTAPN();
        } else if (query.getReductionOption() == ReductionOption.VerifyPN) {
            return getVerifyPN();
        } else {
            throw new RuntimeException("Verification method: " + query.getReductionOption() + ", should not be send here");
        }
    }

    public static String getReducedNetFilePath() {
        if (Platform.isWindows()) {
            return "\"" + reducedNetTempFile.getAbsolutePath() + "\"";
        }

        return reducedNetTempFile.getAbsolutePath();
    }

    /** The engine the boundedness check runs for the net: VerifyPN, VerifyDTAPN or VerifyTAPN. */
    public static ReductionOption kBoundEngine(TimedArcPetriNetNetwork tapnNetwork, TAPNLens lens) {
        if ((lens == null && tapnNetwork.isUntimed()) || (lens != null && !lens.isTimed()))
            return ReductionOption.VerifyPN;
        else if ((lens == null && tapnNetwork.isColored()) || (lens != null && lens.isColored()) || tapnNetwork.hasWeights() ||
                tapnNetwork.hasUrgentTransitions() || tapnNetwork.hasUncontrollableTransitions())
            return ReductionOption.VerifyDTAPN;
        else
            return ReductionOption.VerifyTAPN;
    }

    public static void analyzeKBound(TimedArcPetriNetNetwork tapnNetwork, TAPNLens lens, HashMap<TimedArcPetriNet, DataLayer> guiModels, int k, JSpinner tokensControl, TAPNQuery query) {
        ModelChecker modelChecker = switch (kBoundEngine(tapnNetwork, lens)) {
            case VerifyPN -> getVerifyPN();
            case VerifyDTAPN -> getVerifyDTAPN();
            default -> getVerifyTAPN();
        };

        if (!modelChecker.isCorrectVersion()) {
            new MessengerImpl().displayErrorMessage(
                "No " + modelChecker + " specified or you are running an old version of it:\nThe verification is cancelled",
                "Verification Error");
            return;
        }

        KBoundAnalyzer optimizer = new KBoundAnalyzer(tapnNetwork, lens, guiModels, k, modelChecker, new MessengerImpl(), tokensControl, query);
        optimizer.analyze();
    }


    public static void runUppaalVerification(TimedArcPetriNetNetwork timedArcPetriNetNetwork, TAPNQuery input) {
        Verifyta verifyta = getVerifyta();
        if (!verifyta.isCorrectVersion()) {
            System.err.println("Verifyta not found, or you are running an old version of Verifyta.\n"
                + "Update to the latest development version.");
            return;
        }

        TCTLAbstractProperty inputQuery = input.getProperty();

        VerifytaOptions verifytaOptions = new VerifytaOptions(
            input.getTraceOption(),
            input.getSearchOption(),
            false,
            input.getReductionOption(),
            input.useSymmetry(),
            input.useOverApproximation(),
            input.isOverApproximationEnabled(),
            input.isUnderApproximationEnabled(),
            input.approximationDenominator()
        );

        if (inputQuery == null) {
            return;
        }

        if (timedArcPetriNetNetwork != null) {
            RunVerificationBase thread = new RunVerification(verifyta, new UppaalIconSelector(), new MessengerImpl());
            RunningVerificationDialog dialog = new RunningVerificationDialog(TAPAALGUI.getApp(), thread);
            thread.execute(
                verifytaOptions,
                timedArcPetriNetNetwork,
                new dk.aau.cs.model.tapn.TAPNQuery(input.getProperty(), input.getCapacity()),
                null
            );
            dialog.setVisible(true);
        } else {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
                "There was an error converting the model.",
                "Conversion error", JOptionPane.ERROR_MESSAGE);
        }

    }

    public static void runVerifyTAPNVerification(TimedArcPetriNetNetwork tapnNetwork, TAPNQuery query, VerificationCallback callback) {
        runVerifyTAPNVerification(tapnNetwork, query, callback, null, false, null);
    }

    public static void runVerifyTAPNVerification(
        TimedArcPetriNetNetwork tapnNetwork,
        TAPNQuery query,
        VerificationCallback callback,
        HashMap<TimedArcPetriNet, DataLayer> guiModels,
        boolean onlyCreateReducedNet,
        TAPNLens lens) {
        query = convertQuery(query, lens, tapnNetwork);
        ModelChecker verifytapn = getModelChecker(query);

        if (reducedNetTempFile == null) createTempFile();

        if (!verifytapn.isCorrectVersion()) {
            new MessengerImpl().displayErrorMessage(
                "No " + verifytapn + " specified: The verification is cancelled",
                "Verification Error");
            return;
        }

        TCTLAbstractProperty inputQuery = query.getProperty();

        boolean isColored = (lens != null && lens.isColored() || tapnNetwork.isColored());
        VerifyTAPNOptions verifytapnOptions = getVerificationOptions(query, isColored);

        if (inputQuery == null) {
            return;
        }

        if (tapnNetwork != null) {
            RunVerificationBase thread;
            if (reducedNetTempFile != null) {
                thread = new RunVerification(verifytapn, new VerifyTAPNIconSelector(), new MessengerImpl(), callback, guiModels, getReducedNetFilePath(), onlyCreateReducedNet);
            } else {
                thread = new RunVerification(verifytapn, new VerifyTAPNIconSelector(), new MessengerImpl(), callback, guiModels);
            }

            RunningVerificationDialog dialog = new RunningVerificationDialog(TAPAALGUI.getApp(), thread);
            thread.execute(verifytapnOptions, tapnNetwork, new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty(), query.getCapacity(), query.getSmcSettings()), query, lens);
            dialog.setVisible(true);
        } else {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
                "There was an error converting the model.",
                "Conversion error", JOptionPane.ERROR_MESSAGE);
        }

        return;
    }

    public static VerifyTAPNOptions getVerificationOptions(TAPNQuery query, boolean isColored) {
        return getVerificationOptions(query, isColored, getReducedNetFilePath());
    }

    /** The engine options for {@code query}, with the engine writing its reduced net to {@code reducedNetFilePath}. */
    public static VerifyTAPNOptions getVerificationOptions(TAPNQuery query, boolean isColored, String reducedNetFilePath) {
        if (query.getReductionOption() == ReductionOption.VerifyDTAPN) {
            boolean isSmcSimulation = query.isSimulate() && query.getCategory() == TAPNQuery.QueryCategory.SMC;
            boolean unfold = isColored && (query.getTraceOption() != TAPNQuery.TraceOption.NONE || isSmcSimulation) && !query.traceInOriginalNet();
            return new VerifyDTAPNOptions(
                query.getCapacity(),
                query.getTraceOption(),
                query.getSearchOption(),
                query.useSymmetry(),
                query.useGCD(),
                query.useTimeDarts(),
                query.usePTrie(),
                query.useOverApproximation(),
                query.discreteInclusion(),
                query.inclusionPlaces(),
                query.getWorkflowMode(),
                query.getStrongSoundnessBound(),
                query.isOverApproximationEnabled(),
                query.isUnderApproximationEnabled(),
                query.approximationDenominator(),
                query.isStubbornReductionEnabled(),
                reducedNetFilePath,
                query.usePartitioning(),
                query.useColorFixpoint(),
                unfold,// Unfold net
                query.getRawVerification(),
                query.getRawVerificationPrompt(),
                query.isBenchmarkMode(),
                query.getBenchmarkRuns(),
                query.isParallel(),
                query.getCategory(),
                query.getNumberOfTraces(),
                query.getSmcTraceType(),
                query.isSimulate(),
                query.getGranularity(),
                query.isMaxGranularity(),
                query.getSmcSettings().getNumericPrecision(),
                query.getSmcSettings().getSmcSeed(),
                isColored && query.traceInOriginalNet() // --trace-original-net is for colored nets only, as for verifypn
        );
        } else if (query.getReductionOption() == ReductionOption.VerifyPN) {
            boolean unfold = isColored && query.getTraceOption() != TAPNQuery.TraceOption.NONE
                && !query.useExplicitSearch() && !query.traceInOriginalNet();
            VerifyPNOptions options = new VerifyPNOptions(
                query.getCapacity(),
                query.getTraceOption(),
                query.getSearchOption(),
                query.useOverApproximation(),
                query.useReduction() ? ModelReduction.AGGRESSIVE : ModelReduction.NO_REDUCTION,
                query.isOverApproximationEnabled(),
                query.isUnderApproximationEnabled(),
                query.approximationDenominator(),
                query.getCategory(),
                query.getAlgorithmOption(),
                query.isSiphontrapEnabled(),
                query.isQueryReductionEnabled() ? TAPNQuery.QueryReductionTime.UnlimitedTime : TAPNQuery.QueryReductionTime.NoTime,
                query.isStubbornReductionEnabled(),
                reducedNetFilePath,
                query.isTarOptionEnabled(),
                query.isTarjan(),
                isColored,
                unfold,
                query.usePartitioning(),
                query.useColorFixpoint(),
                query.useSymmetricVars(),
                query.useColoredReduction(),
                query.useExplicitSearch(),
                query.getRawVerification(),
                query.getRawVerificationPrompt()
            );
            options.setTraceInOriginalNet(query.traceInOriginalNet() && !query.useExplicitSearch());
            return options;
        } else {
            return new VerifyTAPNOptions(
                query.getCapacity(),
                query.getTraceOption(),
                query.getSearchOption(),
                query.useSymmetry(),
                query.useOverApproximation(),
                query.discreteInclusion(),
                query.inclusionPlaces(),
                query.isOverApproximationEnabled(),
                query.isUnderApproximationEnabled(),
                query.approximationDenominator(),
                false,
                isColored,
                query.getRawVerification(),
                query.getRawVerificationPrompt()
            );
        }
    }

    public static void createTempFile() {
        try {
            if (reducedNetTempFile == null) {
                reducedNetTempFile = File.createTempFile("reduced-", ".pnml");
            }
        } catch (IOException e) {
            new MessengerImpl().displayErrorMessage(
                e.getMessage(),
                "Error");
            return;
        }
    }

    public static RunVerificationBase runVerifyTAPNSilent(
        TimedArcPetriNetNetwork tapnNetwork,
        TAPNQuery query,
        VerificationCallback callback,
        HashMap<TimedArcPetriNet, DataLayer> guiModels,
        boolean onlyCreateReducedNet,
        TAPNLens lens) {
        query = convertQuery(query, lens);
        ModelChecker verifytapn = getModelChecker(query);

        if (reducedNetTempFile == null) createTempFile();

        if (!verifytapn.isCorrectVersion()) {
            new MessengerImpl().displayErrorMessage(
                "No " + verifytapn + " specified: The verification is cancelled",
                "Verification Error");
            return null;
        }

        TCTLAbstractProperty inputQuery = query.getProperty();

        boolean isColored = (lens != null && lens.isColored() || tapnNetwork.isColored());
        VerifyTAPNOptions verifytapnOptions = getVerificationOptions(query, isColored);

        if (inputQuery == null) {
            return null;
        }

        if (tapnNetwork != null) {
            RunVerificationBase thread;
            if (reducedNetTempFile != null) {
                thread = new RunVerification(verifytapn, new VerifyTAPNIconSelector(), new MessengerImpl(), callback, guiModels, getReducedNetFilePath(), onlyCreateReducedNet);
            } else {
                thread = new RunVerification(verifytapn, new VerifyTAPNIconSelector(), new MessengerImpl(), callback, guiModels);
            }

            thread.execute(verifytapnOptions, tapnNetwork, new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty(), query.getCapacity(), query.getSmcSettings()), query, lens);
            return thread;
        } else {
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
                "There was an error converting the model.",
                "Conversion error", JOptionPane.ERROR_MESSAGE);
        }

        return null;
    }

}
