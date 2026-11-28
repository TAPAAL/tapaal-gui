package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.visitors.HasDeadlockVisitor;
import dk.aau.cs.TCTL.visitors.PlaceNodeCollectorVisitor;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.SMCSettings;
import dk.aau.cs.verification.SMCTraceType;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.EngineFeature;
import net.tapaal.gui.petrinet.verification.EngineSupportOptions;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.tools.ToolException;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * A new query with the options the query dialog gives a new query whose text the user typed in and saved without
 * touching the options. It follows the dialog's initial widget states and the rules it applies when the query changes
 * (QueryDialog: init, initReductionOptionsPanel, rebuildReductionOptions, setEnabledOptionsAccordingToCurrentReduction,
 * updateSearchStrategies, toggleSmc, getTimedQuery and getUntimedQuery). The dialog is a Swing state machine that
 * cannot be built headless, so the rules are restated here rather than shared; keep them in step when the dialog changes.
 */
final class NewQuery {
    /** The dialog's default for "extra tokens" (numberOfExtraTokensInNet). */
    static final int DEFAULT_CAPACITY = 4;
    /** The dialog's default approximation denominator. */
    private static final int DEFAULT_DENOMINATOR = 2;
    /** The engines in the order the dialog offers them (QueryDialog.engineSupportOptions); the first that supports the query is selected. */
    private static final List<ReductionOption> ENGINES = List.of(ReductionOption.VerifyDTAPN, ReductionOption.VerifyTAPN,
        ReductionOption.COMBI, ReductionOption.OPTIMIZEDSTANDARD, ReductionOption.STANDARD, ReductionOption.BROADCAST,
        ReductionOption.DEGREE2BROADCAST, ReductionOption.VerifyPN);

    private NewQuery() {}

    /**
     * @param category CTL or LTL for untimed nets (ignored for timed nets, where the dialog has no query types)
     * @throws ToolException when no engine supports the query on this net (the dialog refuses to save it then)
     */
    static TAPNQuery create(String name, TCTLAbstractProperty property, TAPNQuery.QueryCategory category,
                            TimedArcPetriNetNetwork net, TAPNLens lens) throws ToolException {
        String text = property.toString();
        boolean egOrAf = text.contains("EG") || text.contains("AF");
        boolean deadlock = new HasDeadlockVisitor().hasDeadLock(property);
        boolean colored = lens.isColored();

        if (!lens.isTimed()) {
            ReductionOption engine = ReductionOption.VerifyPN;
            boolean explicitSearch = colored && !lens.isGame() && supports(engine, EngineFeature.EXPLICIT_SEARCH)
                && (text.contains("AG") || text.contains("EF")) && !property.hasNestedPathQuantifiers();
            TAPNQuery.SearchOption search;
            if (lens.isGame()) {
                search = TAPNQuery.SearchOption.DFS;
            } else if (!property.hasNestedPathQuantifiers() && (property instanceof TCTLAGNode || property instanceof TCTLEFNode) && !explicitSearch) {
                search = TAPNQuery.SearchOption.RANDOMHEURISTIC;
            } else {
                search = TAPNQuery.SearchOption.HEURISTIC;
            }
            TAPNQuery query = new TAPNQuery(name, DEFAULT_CAPACITY, property, TAPNQuery.TraceOption.NONE, search, engine,
                false, false, false, false, false, !lens.isGame(), null, null, new InclusionPlaces(), false, false, 0,
                colored, colored, colored, colored, colored && !lens.isGame(), false, "");
            query.setCategory(category == TAPNQuery.QueryCategory.LTL ? TAPNQuery.QueryCategory.LTL : TAPNQuery.QueryCategory.CTL);
            query.setUseSiphontrap(false);
            query.setUseQueryReduction(true);
            query.setUseStubbornReduction(true);
            query.setUseTarOption(false);
            query.setUseTarjan(true);
            query.setUseExplicitSearch(explicitSearch);
            query.setTraceInOriginalNet(colored && supports(engine, EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET));
            return query;
        }

        ReductionOption engine = engine(property, net, lens, egOrAf, deadlock);
        if (engine == null) {
            throw new ToolException("no verification engine supports this query on this net, so TAPAAL's query dialog would not save it either.");
        }
        boolean discrete = engine == ReductionOption.VerifyDTAPN;
        boolean stochastic = lens.isStochastic();
        TAPNQuery.SearchOption search = lens.isGame()
            || egOrAf && engine != ReductionOption.VerifyTAPN && engine != ReductionOption.VerifyDTAPN
            ? TAPNQuery.SearchOption.DFS : TAPNQuery.SearchOption.HEURISTIC;
        boolean symmetry = !(discrete && deadlock && egOrAf);
        boolean gcd = !stochastic && !(discrete && (deadlock || egOrAf || lens.isGame()));
        boolean skeletonAnalysis = !stochastic && !(deadlock || egOrAf);
        TAPNQuery query = new TAPNQuery(name, DEFAULT_CAPACITY, property, TAPNQuery.TraceOption.NONE, search, engine,
            symmetry, gcd, false, true, skeletonAnalysis, true, null, null, new InclusionPlaces(), false, false,
            DEFAULT_DENOMINATOR, false, false, false, colored, false, false, "");
        query.setOldCapacity(DEFAULT_CAPACITY);
        query.setUseStubbornReduction(!(discrete && egOrAf));
        query.setTraceInOriginalNet(colored && supports(engine, EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET));
        if (engine == ReductionOption.VerifyTAPN) query.setDiscreteInclusion(false);
        if (stochastic) {
            SMCSettings settings = SMCSettings.Default();
            query.setCategory(TAPNQuery.QueryCategory.SMC);
            query.setParallel(true);
            query.setSmcSettings(settings);
            query.setVerificationType(settings.compareToFloat ? TAPNQuery.VerificationType.QUALITATIVE : TAPNQuery.VerificationType.QUANTITATIVE);
            query.setNumberOfTraces(1);
            query.setSmcTraceType(new SMCTraceType());
            query.setMaxGranularity(false);
        }
        return query;
    }

    /** The engine the dialog selects for a timed net: the first that supports what the query and net need (verifydtapn for stochastic nets). */
    private static ReductionOption engine(TCTLAbstractProperty property, TimedArcPetriNetNetwork net, TAPNLens lens, boolean egOrAf, boolean deadlock) {
        String text = property.toString();
        int degree = deadlock || egOrAf ? net.getHighestNetDegree() : 0;
        Set<EngineFeature> required = EnumSet.noneOf(EngineFeature.class);
        if (deadlock && (text.contains("EF") || text.contains("AG")) && degree <= 2) required.add(EngineFeature.DEADLOCK_NET_DEGREE_2_EXP);
        if (deadlock && egOrAf) required.add(EngineFeature.DEADLOCK_EG_OR_AF);
        if (deadlock && net.hasInhibitorArcs()) required.add(EngineFeature.DEADLOCK_WITH_INHIB);
        if (net.hasWeights()) required.add(EngineFeature.WEIGHTS);
        if (net.hasInhibitorArcs()) required.add(EngineFeature.INHIBITOR_ARCS);
        if (net.hasColoredInhibitorArcs()) required.add(EngineFeature.COLORED_INHIBITOR_ARCS);
        if (net.hasUrgentTransitions()) required.add(EngineFeature.URGENT_TRANSITIONS);
        if (egOrAf) required.add(EngineFeature.EG_OR_AF);
        if (!net.isNonStrict()) required.add(EngineFeature.STRICT_NETS);
        required.add(EngineFeature.TIMED_NETS);
        if (deadlock && degree > 2) required.add(EngineFeature.DEADLOCK_NET_DEGREE_GREATER_THAN_2);
        if (lens.isGame()) required.add(EngineFeature.GAMES);
        if (egOrAf && degree > 2) required.add(EngineFeature.EG_OR_AF_WITH_NET_DEGREE_GREATER_THAN_2);
        if (property.hasNestedPathQuantifiers()) required.add(EngineFeature.NESTED_QUANTIFICATIONS);
        if (lens.isColored()) required.add(EngineFeature.COLORED);
        if (lens.isStochastic()) required.add(EngineFeature.SMC);
        if (PlaceNodeCollectorVisitor.collect(property).stream().anyMatch(place -> place.getColor() != null)) required.add(EngineFeature.COLORED_PLACE_QUERIES);
        if (Verifier.hasNonzeroInitialTokenAges(net)) required.add(EngineFeature.NONZERO_INITIAL_TOKEN_AGES);

        if (lens.isStochastic() && EngineSupportOptions.fromReductionOption(ReductionOption.VerifyDTAPN).areOptionsSupported(required)) {
            return ReductionOption.VerifyDTAPN;
        }
        for (ReductionOption engine : ENGINES) {
            if (lens.isStochastic() && engine == ReductionOption.VerifyTAPN) continue;
            if (EngineSupportOptions.fromReductionOption(engine).areOptionsSupported(required)) return engine;
        }
        return null;
    }

    private static boolean supports(ReductionOption engine, EngineFeature feature) {
        return EngineSupportOptions.fromReductionOption(engine).supports(feature);
    }
}
