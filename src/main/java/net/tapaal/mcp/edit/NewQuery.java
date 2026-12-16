package net.tapaal.mcp.edit;

import dk.aau.cs.TCTL.TCTLAFNode;
import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.TCTLEGNode;
import dk.aau.cs.TCTL.visitors.BooleanResult;
import dk.aau.cs.TCTL.visitors.ContainsPlaceWithDisabledTemplateVisitor;
import dk.aau.cs.TCTL.visitors.HasDeadlockVisitor;
import dk.aau.cs.TCTL.visitors.HyperLTLTraceNameVisitor;
import dk.aau.cs.TCTL.visitors.PlaceNodeCollectorVisitor;
import dk.aau.cs.io.queries.TAPNQueryLoader;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.SMCSettings;
import dk.aau.cs.verification.SMCTraceType;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.EngineFeature;
import net.tapaal.gui.petrinet.verification.EngineSupportOptions;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.ReadingTools;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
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
     * @param category CTL, LTL or HyperLTL for untimed nets (ignored for timed nets, where the dialog has no query types)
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
            boolean hyper = category == TAPNQuery.QueryCategory.HyperLTL;
            if (hyper) {
                // the dialog disables every search but depth first and unchecks tarjan for HyperLTL (updateSearchStrategies, refreshTarjan)
                query.setSearchOption(TAPNQuery.SearchOption.DFS);
                query.setCategory(TAPNQuery.QueryCategory.HyperLTL);
                query.setTraceList(traces(List.of(), property));
            } else {
                query.setCategory(category == TAPNQuery.QueryCategory.LTL ? TAPNQuery.QueryCategory.LTL : TAPNQuery.QueryCategory.CTL);
            }
            query.setUseSiphontrap(false);
            query.setUseQueryReduction(true);
            query.setUseStubbornReduction(true);
            query.setUseTarOption(false);
            query.setUseTarjan(!hyper);
            query.setUseExplicitSearch(explicitSearch);
            query.setTraceInOriginalNet(colored && supports(engine, EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET));
            return loadedDefaults(query);
        }

        ReductionOption engine = engine(property, net, lens, egOrAf, deadlock);
        if (engine == null) {
            throw new ToolException("no verification engine supports this query on this net ("
                + whyNotTimedEngines(required(property, net, lens, egOrAf, deadlock, false), net, lens, List.of())
                + "), so TAPAAL's query dialog would not save it either.");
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
        } else {
            query.setCategory(TAPNQueryLoader.detectCategory(property, false, false, false, false));
        }
        return loadedDefaults(query);
    }

    /**
     * A HyperLTL query's trace list after its text changed to {@code property}: the traces it had, then the traces the
     * new formula quantifies that are not among them (the query dialog adds a manually typed query's new traces to its
     * trace list and keeps the others).
     */
    static ArrayList<String> traces(List<String> old, TCTLAbstractProperty property) {
        ArrayList<String> traces = new ArrayList<>(old == null ? List.of() : old);
        for (String trace : new HyperLTLTraceNameVisitor().getTraceContext(property).getTraceNames()) {
            if (!traces.contains(trace)) traces.add(trace);
        }
        return traces;
    }

    /**
     * The dialog leaves hash table size and extrapolation unset and a timed query without a category, so they are saved
     * as "null" and "Default"; TAPAAL fills them in when it opens the file (TAPNQueryLoader: MB_16, AUTOMATIC and the
     * category it detects from the formula). A new query gets these values right away, so it is saved as a query made
     * in the dialog is once the net has been opened again, and saving and opening the net does not change it.
     */
    private static TAPNQuery loadedDefaults(TAPNQuery query) {
        query.setHashTableSize(TAPNQuery.HashTableSize.MB_16);
        query.setExtrapolationOption(TAPNQuery.ExtrapolationOption.AUTOMATIC);
        return query;
    }

    /** The engine the dialog selects for a timed net: the first that supports what the query and net need. */
    private static ReductionOption engine(TCTLAbstractProperty property, TimedArcPetriNetNetwork net, TAPNLens lens, boolean egOrAf, boolean deadlock) {
        List<ReductionOption> engines = supportingEngines(required(property, net, lens, egOrAf, deadlock, false), lens);
        return engines.isEmpty() ? null : engines.get(0);
    }

    /** What the dialog requires of an engine for a timed net (QueryDialog.rebuildReductionOptions). */
    static Set<EngineFeature> required(TCTLAbstractProperty property, TimedArcPetriNetNetwork net, TAPNLens lens,
                                               boolean egOrAf, boolean deadlock, boolean fastestTrace) {
        String text = property.toString();
        int degree = deadlock || egOrAf ? net.getHighestNetDegree() : 0;
        Set<EngineFeature> required = EnumSet.noneOf(EngineFeature.class);
        if (fastestTrace) required.add(EngineFeature.FASTEST_TRACE);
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
        return required;
    }

    /** The engines the dialog offers for a timed net, in its order (never verifytapn for stochastic nets). */
    static List<ReductionOption> supportingEngines(Set<EngineFeature> required, TAPNLens lens) {
        List<ReductionOption> result = new ArrayList<>();
        for (ReductionOption engine : ENGINES) {
            if (lens.isStochastic() && engine == ReductionOption.VerifyTAPN) continue;
            if (EngineSupportOptions.fromReductionOption(engine).areOptionsSupported(required)) result.add(engine);
        }
        return result;
    }

    /**
     * Whether TAPAAL makes a query with this property active: unless it names a place of an inactive component (as
     * TemplateExplorer does when a component is (de)activated).
     */
    static boolean derivedActive(TCTLAbstractProperty property, TimedArcPetriNetNetwork net) {
        BooleanResult result = new BooleanResult(true);
        property.accept(new ContainsPlaceWithDisabledTemplateVisitor(net), result);
        return result.result();
    }

    /**
     * The options a query with {@code current} options gets when its text changes to {@code property} in the query
     * dialog and is saved without touching the options: the dialog keeps what still applies and changes what the new
     * text rules out (QueryDialog: rebuildReductionOptions, refreshTraceOptions, refreshDiscreteOptions,
     * refreshStubbornReduction, refreshExplicitSearch, refreshSymmetryReduction, refreshOverApproximationOption,
     * refreshTraceRefinement, updateSearchStrategies and getSearchOption). The dialog also turns symmetry reduction and
     * skeleton analysis back on when their check box becomes enabled again, which depends on {@code oldProperty}. With
     * raw verification options on, the dialog adjusts no options (setEnabledReductionOptions and
     * setEnabledOptionsAccordingToCurrentReduction return early), so neither does this.
     *
     * @param query the query whose text changes (for its category and approximation, which do not change)
     * @throws ToolException when no engine supports the query on this net (the dialog refuses to save it then)
     */
    static SetQueriesCommand.Options rederive(SetQueriesCommand.Options current, TCTLAbstractProperty oldProperty, TCTLAbstractProperty property,
                                              TAPNQuery query, TimedArcPetriNetNetwork net, TAPNLens lens) throws ToolException {
        if (query.getRawVerification()) return current;
        TAPNQuery.QueryCategory category = query.getCategory();
        String text = property.toString();
        boolean egOrAf = text.contains("EG") || text.contains("AF");
        boolean deadlock = new HasDeadlockVisitor().hasDeadLock(property);
        boolean reachability = !property.hasNestedPathQuantifiers() && (property instanceof TCTLAGNode || property instanceof TCTLEFNode);
        TAPNQuery.TraceOption trace = current.trace();
        TAPNQuery.SearchOption search = current.search();

        if (!lens.isTimed()) {
            boolean ltl = category == TAPNQuery.QueryCategory.LTL;
            boolean hyper = category == TAPNQuery.QueryCategory.HyperLTL;
            if (!reachability && !ltl && !hyper) trace = TAPNQuery.TraceOption.NONE;
            if (trace == TAPNQuery.TraceOption.FASTEST) trace = TAPNQuery.TraceOption.SOME;
            boolean explicitSearch = current.explicitSearch() && supports(ReductionOption.VerifyPN, EngineFeature.EXPLICIT_SEARCH)
                && (text.contains("AG") || text.contains("EF")) && !property.hasNestedPathQuantifiers();
            boolean bfs = !ltl;
            boolean heuristic = !lens.isGame();
            boolean heuristicSelected = search == TAPNQuery.SearchOption.HEURISTIC || search == TAPNQuery.SearchOption.RANDOMHEURISTIC;
            boolean enabled = heuristicSelected ? heuristic
                : search == TAPNQuery.SearchOption.BFS ? bfs
                : search == TAPNQuery.SearchOption.DFS || search == TAPNQuery.SearchOption.RANDOM;
            if (!enabled) heuristicSelected = heuristic;
            if (hyper) {
                search = TAPNQuery.SearchOption.DFS; // the dialog's only enabled search for HyperLTL
            } else if (heuristicSelected) {
                search = !lens.isGame() && reachability && !explicitSearch ? TAPNQuery.SearchOption.RANDOMHEURISTIC : TAPNQuery.SearchOption.HEURISTIC;
            } else if (!enabled) {
                search = TAPNQuery.SearchOption.DFS;
            }
            boolean tar = current.tar() && category == TAPNQuery.QueryCategory.CTL && !lens.isGame()
                && current.reduction() == ReductionOption.VerifyPN && (text.startsWith("AG") || text.startsWith("EF"))
                && !net.hasInhibitorArcs() && !property.hasNestedPathQuantifiers();
            return new SetQueriesCommand.Options(current.reduction(), search, trace, current.timeDarts(), current.stubborn(), explicitSearch,
                current.symmetry(), current.overApproximation(), tar, current.more());
        }

        boolean fastestAllowed = !lens.isGame() && net.isNonStrict() && !deadlock
            && !(property instanceof TCTLEGNode || property instanceof TCTLAFNode);
        if (trace == TAPNQuery.TraceOption.FASTEST && !fastestAllowed) trace = lens.isGame() ? TAPNQuery.TraceOption.NONE : TAPNQuery.TraceOption.SOME;
        boolean fastest = trace == TAPNQuery.TraceOption.FASTEST;
        Set<EngineFeature> needed = required(property, net, lens, egOrAf, deadlock, fastest);
        List<ReductionOption> engines = supportingEngines(needed, lens);
        if (engines.isEmpty()) {
            throw new ToolException("no verification engine supports this query on this net (" + whyNotTimedEngines(needed, net, lens, List.of())
                + "), so TAPAAL's query dialog would not save it either.");
        }
        ReductionOption engine = engines.contains(current.reduction()) ? current.reduction() : engines.get(0);
        boolean discrete = engine == ReductionOption.VerifyDTAPN;

        if (fastest) {
            search = TAPNQuery.SearchOption.DEFAULT;
        } else {
            boolean bfs = !egOrAf || lens.isGame();
            boolean heuristic = !lens.isGame() && !(egOrAf && !discrete && engine != ReductionOption.VerifyTAPN);
            boolean enabled = switch (search) {
                case HEURISTIC, RANDOMHEURISTIC -> heuristic;
                case BFS -> bfs;
                case DFS, RANDOM -> true;
                default -> false;
            };
            if (!enabled) search = heuristic ? TAPNQuery.SearchOption.HEURISTIC : TAPNQuery.SearchOption.DFS;
        }
        boolean timeDarts = current.timeDarts();
        if (net.isNonStrict() && egOrAf) timeDarts = false;
        if (discrete && (net.hasUrgentTransitions() || fastest || lens.isGame() || deadlock && egOrAf)) timeDarts = false;
        boolean stubborn = current.stubborn();
        if (discrete && egOrAf || timeDarts) stubborn = false;

        boolean approximation = query.isOverApproximationEnabled() || query.isUnderApproximationEnabled();
        boolean symmetry = current.symmetry();
        if (symmetryForcedOff(engine, trace, approximation)) {
            symmetry = false;
        } else if (!discrete && (current.reduction() == ReductionOption.VerifyDTAPN
            || symmetryForcedOff(current.reduction(), current.trace(), approximation))) {
            symmetry = true; // the check box was disabled for the old options and is enabled now
        }
        if (discrete && deadlock && egOrAf) symmetry = false;

        String oldText = oldProperty.toString();
        boolean wasDisabled = new HasDeadlockVisitor().hasDeadLock(oldProperty) || oldText.contains("EG") || oldText.contains("AF");
        boolean overApproximation = !lens.isStochastic() && !(deadlock || egOrAf) && (wasDisabled || current.overApproximation());
        return new SetQueriesCommand.Options(engine, search, trace, timeDarts, stubborn, current.explicitSearch(),
            symmetry, overApproximation, current.tar(), current.more());
    }

    /** Whether the dialog unchecks and disables symmetry reduction for an UPPAAL engine (QueryDialog.refreshSymmetryReduction). */
    static boolean symmetryForcedOff(ReductionOption engine, TAPNQuery.TraceOption trace, boolean approximation) {
        boolean uppaal = engine == ReductionOption.COMBI || engine == ReductionOption.OPTIMIZEDSTANDARD || engine == ReductionOption.STANDARD
            || engine == ReductionOption.BROADCAST || engine == ReductionOption.DEGREE2BROADCAST;
        return uppaal && (approximation || trace == TAPNQuery.TraceOption.SOME);
    }

    static boolean supports(ReductionOption engine, EngineFeature feature) {
        return EngineSupportOptions.fromReductionOption(engine).supports(feature);
    }

    /** "verifydtapn: does not support …; verifytapn: …" for the engines verifyQueries runs on timed nets that are not in {@code offered}. */
    static String whyNotTimedEngines(Set<EngineFeature> required, TimedArcPetriNetNetwork net, TAPNLens lens, List<?> offered) {
        List<String> reasons = new ArrayList<>();
        for (ReductionOption engine : List.of(ReductionOption.VerifyDTAPN, ReductionOption.VerifyTAPN)) {
            if (offered.contains(engine) || offered.contains(engine.name().toLowerCase(Locale.ROOT))) continue;
            String why = whyNot(engine, required, net, lens);
            if (why != null) reasons.add(engine.name().toLowerCase(Locale.ROOT) + " " + why);
        }
        return String.join("; ", reasons);
    }

    /**
     * Why TAPAAL's query dialog does not offer {@code engine} for this query, net and trace (NewQuery.supportingEngines):
     * "does not support arc weights (a12 (P5 -> T4) weight 2) or urgent transitions (t9 T4)", or null if it would.
     */
    static String whyNot(ReductionOption engine, Set<EngineFeature> required, TimedArcPetriNetNetwork net, TAPNLens lens) {
        if (lens.isStochastic() && engine == ReductionOption.VerifyTAPN) return "is not used for stochastic nets";
        IdSource ids = IdSource.forNetwork(net);
        List<String> missing = new ArrayList<>();
        for (EngineFeature feature : required) {
            if (!supports(engine, feature)) missing.add(feature(feature, net, ids));
        }
        if (missing.isEmpty()) return null;
        String last = missing.remove(missing.size() - 1);
        return "does not support " + (missing.isEmpty() ? last : String.join(", ", missing) + " or " + last);
    }

    private static boolean strict(dk.aau.cs.model.tapn.TimeInterval interval) {
        return !interval.isLowerBoundNonStrict() || (!interval.isUpperBoundNonStrict() && !(interval.upperBound() instanceof dk.aau.cs.model.tapn.Bound.InfBound));
    }

        /** An engine feature in plain words, with up to two of the net's elements that need it. */
    private static String feature(EngineFeature feature, TimedArcPetriNetNetwork net, IdSource ids) {
        List<String> examples = new ArrayList<>();
        for (TimedArcPetriNet component : net.activeTemplates()) {
            switch (feature) {
                case WEIGHTS -> {
                    for (var a : component.inputArcs()) if (a.getWeight().value() != 1) examples.add(ReadingTools.describe(a, ids) + " weight " + a.getWeight().nameForSaving(true));
                    for (var a : component.outputArcs()) if (a.getWeight().value() != 1) examples.add(ReadingTools.describe(a, ids) + " weight " + a.getWeight().nameForSaving(true));
                    for (var a : component.inhibitorArcs()) if (a.getWeight().value() != 1) examples.add(ReadingTools.describe(a, ids) + " weight " + a.getWeight().nameForSaving(true));
                    for (var a : component.transportArcs()) if (a.getWeight().value() != 1) examples.add(ReadingTools.describe(a, ids) + " weight " + a.getWeight().nameForSaving(true));
                }
                case INHIBITOR_ARCS -> component.inhibitorArcs().forEach(a -> examples.add(ReadingTools.describe(a, ids)));
                case URGENT_TRANSITIONS -> component.transitions().forEach(t -> { if (t.isUrgent()) examples.add(ReadingTools.describe(t, ids)); });
                case STRICT_NETS -> { // as TimedArcPetriNet.isNonStrict
                    for (var a : component.inputArcs()) if (strict(a.interval())) examples.add(ReadingTools.describe(a, ids) + " " + a.interval());
                    for (var a : component.transportArcs()) if (strict(a.interval())) examples.add(ReadingTools.describe(a, ids) + " " + a.interval());
                    for (TimedPlace p : component.places()) {
                        if (!p.invariant().isUpperNonstrict() && !(p.invariant().upperBound() instanceof dk.aau.cs.model.tapn.Bound.InfBound)) {
                            examples.add(ReadingTools.describe(p, ids) + " invariant " + p.invariant());
                        }
                    }
                }
                default -> { }
            }
        }
        String words = switch (feature) {
            case FASTEST_TRACE -> "trace: fastest";
            case DEADLOCK_NET_DEGREE_2_EXP -> "deadlock in EF or AG queries";
            case DEADLOCK_EG_OR_AF -> "deadlock in EG or AF queries";
            case DEADLOCK_WITH_INHIB -> "deadlock on nets with inhibitor arcs";
            case WEIGHTS -> "arc weights";
            case INHIBITOR_ARCS -> "inhibitor arcs";
            case COLORED_INHIBITOR_ARCS -> "colored inhibitor arcs";
            case URGENT_TRANSITIONS -> "urgent transitions";
            case EG_OR_AF -> "EG or AF queries";
            case STRICT_NETS -> "strict intervals or invariants";
            case TIMED_NETS -> "timed nets";
            case DEADLOCK_NET_DEGREE_GREATER_THAN_2 -> "deadlock on nets of degree greater than 2 (a transition with more than 2 input or output arcs)";
            case GAMES -> "games";
            case EG_OR_AF_WITH_NET_DEGREE_GREATER_THAN_2 -> "EG or AF queries on nets of degree greater than 2 (a transition with more than 2 input or output arcs)";
            case NESTED_QUANTIFICATIONS -> "nested quantifiers";
            case COLORED -> "colored nets";
            case SMC -> "stochastic nets";
            case COLORED_PLACE_QUERIES -> "queries on the tokens of one color";
            case NONZERO_INITIAL_TOKEN_AGES -> "tokens with a non-zero initial age";
            default -> feature.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        };
        if (examples.isEmpty()) return words;
        return words + " (" + String.join(", ", examples.subList(0, Math.min(2, examples.size()))) + (examples.size() > 2 ? ", …" : "") + ")";
    }

}
