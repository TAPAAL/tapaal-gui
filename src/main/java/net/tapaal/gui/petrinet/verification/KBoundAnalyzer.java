package net.tapaal.gui.petrinet.verification;

import java.util.ArrayList;
import java.util.HashMap;

import javax.swing.JSpinner;

import dk.aau.cs.Messenger;
import dk.aau.cs.TCTL.AritmeticOperator;
import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLAbstractStateProperty;
import dk.aau.cs.TCTL.TCTLAtomicPropositionNode;
import dk.aau.cs.TCTL.TCTLConstNode;
import dk.aau.cs.TCTL.TCTLPlaceNode;
import dk.aau.cs.TCTL.TCTLTermListNode;
import dk.aau.cs.TCTL.TCTLTrueNode;
import dk.aau.cs.model.tapn.TAPNQuery;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.NameMapping;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerifyTAPN.ModelReduction;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPNOptions;
import dk.aau.cs.verification.VerifyTAPN.VerifyPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyPNOptions;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPNOptions;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.TAPNQuery.AlgorithmOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery.QueryCategory;
import net.tapaal.gui.petrinet.verification.TAPNQuery.QueryReductionTime;
import net.tapaal.gui.petrinet.verification.TAPNQuery.SearchOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.dataLayer.DataLayer;

public class KBoundAnalyzer {
	protected final TimedArcPetriNetNetwork tapnNetwork;

    protected final int k;

    private final TAPNLens lens;
	private final ModelChecker modelChecker;
	private final Messenger messenger;
	private final JSpinner spinner;
	private final HashMap<TimedArcPetriNet, DataLayer> guiModels;
	private final net.tapaal.gui.petrinet.verification.TAPNQuery dataLayerQuery;

    private boolean useRawVerification = false;
    private String rawVerificationPrompt = "";

	public KBoundAnalyzer(TimedArcPetriNetNetwork tapnNetwork, TAPNLens lens, HashMap<TimedArcPetriNet, DataLayer> guiModels, int k,
                          ModelChecker modelChecker, Messenger messenger, JSpinner tokensControl, net.tapaal.gui.petrinet.verification.TAPNQuery query) {
        this.lens = lens;
        this.k = k;
		this.tapnNetwork = tapnNetwork;
		this.modelChecker = modelChecker;
        this.messenger = messenger;
        this.guiModels = guiModels;
		spinner = tokensControl;
        dataLayerQuery = query;

        if (dataLayerQuery != null) {
            useRawVerification = dataLayerQuery.getRawVerification();
            rawVerificationPrompt = dataLayerQuery.getRawVerificationPrompt();
        }
	}

	public void analyze() {
		analyze(verificationOptions(), false);
	}

    public void analyze(VerifyTAPNOptions options, boolean resultShown) {
        TAPNQuery query = boundednessQuery();

        RunKBoundAnalysis analyzer = new RunKBoundAnalysis(modelChecker, messenger, guiModels, spinner, resultShown);
        RunningVerificationDialog dialog = new RunningVerificationDialog(TAPAALGUI.getApp(), analyzer);

        analyzer.execute(options, tapnNetwork, query, dataLayerQuery, lens);
        dialog.setVisible(true);
    }

	/** The query the check verifies; for verifypn it also sets the category of the query given to CTL. */
	public TAPNQuery boundednessQuery() {
		return modelChecker instanceof VerifyPN ? getPNBoundednessQuery() : getBoundednessQuery();
	}

	public VerifyTAPNOptions verificationOptions() {
		if(modelChecker instanceof VerifyPN){
			return new VerifyPNOptions(k, TraceOption.NONE, SearchOption.BFS, false, ModelReduction.BOUNDPRESERVING, false, false, 1, QueryCategory.CTL, AlgorithmOption.CERTAIN_ZERO, false, QueryReductionTime.NoTime,false, null, false, true, lens.isColored(), false, true, true, true, useRawVerification, rawVerificationPrompt);
		} else if(modelChecker instanceof VerifyTAPN){
			return new VerifyTAPNOptions(k, TraceOption.NONE, SearchOption.BFS, true, false, true, false, false, 1, useRawVerification, rawVerificationPrompt);
		} else if(modelChecker instanceof VerifyDTAPN){
            //gdc and dart can be used together with game
            boolean gcd = !lens.isGame() && !lens.isStochastic();
            boolean dart = !tapnNetwork.hasUrgentTransitions() && !lens.isGame() && !lens.isStochastic();

			return new VerifyDTAPNOptions(true, k, TraceOption.NONE, SearchOption.BFS, true, gcd, dart, true, false, false, 1, false, true, true, lens.isColored(), useRawVerification, rawVerificationPrompt);
		}
		return null;
	}

	protected TAPNQuery getBoundednessQuery() {
		TCTLAbstractProperty property = new TCTLAGNode(new TCTLTrueNode());
		TAPNQuery query = new TAPNQuery(property, k);
		query.setUseGameSemantics(false);
		return query;
	}

	protected TAPNQuery getPNBoundednessQuery() {
        int totalTokens = k + tapnNetwork.marking().size();

        TCTLAtomicPropositionNode child = new TCTLAtomicPropositionNode(new TCTLTermListNode(getFactors()), "<=", new TCTLConstNode(totalTokens));
        TCTLAbstractProperty property = new TCTLAGNode(child);

        TAPNQuery query = new TAPNQuery(property, k);
        query.setUseGameSemantics(false);
        dataLayerQuery.setCategory(QueryCategory.CTL);

        return query;
    }

    private ArrayList<TCTLAbstractStateProperty> getFactors() {
        var composedModel = mergeNetComponents();
        var factors = new ArrayList<TCTLAbstractStateProperty>();

        for (var place : composedModel.value1().places()) {
            if (!factors.isEmpty()) {
                factors.add(new AritmeticOperator("+"));
            }

            var originalName = composedModel.value2().map(place.name());
            factors.add(new TCTLPlaceNode(originalName.value1(), originalName.value2()));
        }

        return factors;
    }

    private Tuple<TimedArcPetriNet, NameMapping> mergeNetComponents() {
        var updatedModels = new HashMap<TimedArcPetriNet, DataLayer>();

        // FIXME: Fixed issue #1987383, error due to changes to collection while iterating iteration over it.
        //  however, this code seem way out of place and wrong, the way the the update is done is wired.
        //  I guess the update is done due to a de-sync between the tapnNetwork and gui model, but fixing it this way seems
        //  crazy. Better would be to make sure the correct gui model is passed.
        //  The loop looks even weirder now, but for the bugfix I just rewrote the loop to keep the same behaviour as before
        //  -- kyrke 2023-02-09
        for (var net : guiModels.keySet()) {
            var template = tapnNetwork.getTAPNByName(net.name());
            updatedModels.put(template != null ? template : net, guiModels.get(net));
        }

        var composer = new TAPNComposer(messenger, updatedModels, lens, true, true);

        return composer.transformModel(tapnNetwork);
    }
}
