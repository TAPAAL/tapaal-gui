package net.tapaal.mcp.edit;

import dk.aau.cs.Messenger;
import dk.aau.cs.TCTL.TCTLAFNode;
import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.TCTLEGNode;
import dk.aau.cs.TCTL.visitors.HasDeadlockVisitor;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.SMCSettings;
import dk.aau.cs.verification.SMCTraceType;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerificationArguments;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.EngineFeature;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.TAPNQuery.SearchOption;
import net.tapaal.gui.petrinet.verification.TAPNQuery.TraceOption;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import pipe.gui.petrinet.PetriNetTab;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The getQueryOptions and setQueryOptions tools: a query's verification options as TAPAAL's query dialog (advanced view)
 * offers them for the net's type, the query and the other options, and changing them with the dialog's rules. Like
 * {@link NewQuery}, this restates the dialog's rules (QueryDialog: refreshTraceOptions, rebuildReductionOptions,
 * updateSearchStrategies, refreshSymmetryReduction, refreshStubbornReduction, refreshDiscreteOptions,
 * refreshOverApproximationOption, refreshTraceRefinement, refreshTarjan, refreshExplicitSearch, refreshColoredReduction,
 * updateSiphonTrap, setVerificationOptionsEnabled, getTimedQuery and getUntimedQuery); keep them in step when the dialog
 * changes. With raw verification options on, the dialog disables its other options; so does this.
 */
public final class QueryOptionsTools {
    static final String GROUP = "verifying";
    private static final String RAW_REASON = "not used while raw verification options are on";
    private static final List<String> ON_OFF = List.of("on", "off");
    /** For composing the net to count its tokens: the composer's notes (e.g. orphan transitions) are not for this. */
    private static final Messenger SILENT = new Messenger() {
        @Override public void displayInfoMessage(String message) { }
        @Override public void displayInfoMessage(String message, String title) { }
        @Override public void displayErrorMessage(String message) { }
        @Override public void displayErrorMessage(String message, String title) { }
        @Override public void displayWrappedErrorMessage(String message, String title) { }
    };
    /** Keys whose change makes others change or (un)available: applied first, in this order. */
    private static final List<String> FIRST = List.of("raw", "rawOptions", "trace", "engine", "approximation", "explicit",
        "tarjan", "timeDarts", "smc.type", "smc.maxGranularity", "discreteInclusion");

    static final String GET_DESCRIPTION = "Shows the verification options of one query of the selected net, as TAPAAL's "
        + "query dialog (advanced view) offers them for this net type, query and engine: only the options that apply, one per "
        + "line, as \"key: value (allowed values)\" or \"key: value (fixed: why)\". The keys are what setQueryOptions takes "
        + "(e.g. engine, search, trace, capacity, symmetry, gcd, approximation, stubborn, explicit, smc.confidence). For a query "
        + "of a stochastic net it then lists the SMC observations, as \"name\": expression. Use it before verifyQueries to "
        + "choose engine, search strategy and trace (trace: some gives a trace, e.g. a counterexample).";

    static final String SET_DESCRIPTION = "Sets verification options of one query, all or none, as ONE undo step, with the "
        + "rules of TAPAAL's query dialog: an unknown key, a value that is not allowed or an option fixed by another choice "
        + "refuses the call, with the allowed values or the reason. Changing one option adjusts the options that depend on "
        + "it, as the dialog does (e.g. engine may change search). Keys and values as getQueryOptions shows them; on/off "
        + "options also take true/false. Answer: \"Net: name\", one line listing every option that changed (dependent "
        + "changes with their reason), one line per observation change, then the net's problems. Use it before verifyQueries, e.g. {\"trace\": \"some\"} "
        + "for a trace or {\"engine\": \"verifydtapn\"}. On a stochastic net, observations adds, changes and deletes the query's SMC "
        + "observations (named expressions the engine records during a run) with the rules of TAPAAL's observation dialog: a "
        + "name of words separated by single spaces, unique in the query, and an expression over " + SmcObservations.SYNTAX
        + "; e.g. [{\"op\": \"add\", \"name\": \"Stock\", \"expression\": \"TAPN1.Store\"}]. Options and observations "
        + "change together as one undo step. With engine verifytapn, discreteInclusion: on uses discrete inclusion, for the "
        + "places inclusionPlaces gives: \"all\", \"none\" or an array of places (ids, names or Component.Name), e.g. "
        + "{\"discreteInclusion\": true, \"inclusionPlaces\": [\"p3\", \"Sender.P0\"]}. As in TAPAAL, a net saved with "
        + "discreteInclusion off keeps no inclusion places: they load as none.";

    static final String GET_SCHEMA = "{\"type\": \"object\", \"properties\": {\"query\": {\"type\": \"string\", "
        + "\"description\": \"The query: id (q3) or name.\"}}, \"required\": [\"query\"], \"additionalProperties\": false}";

    static final String SET_SCHEMA = "{\"type\": \"object\", \"properties\": {\"query\": {\"type\": \"string\", "
        + "\"description\": \"The query: id (q3) or name.\"}, \"options\": {\"type\": \"object\", \"additionalProperties\": true, "
        + "\"description\": \"Option key → new value, e.g. {\\\"engine\\\": \\\"verifydtapn\\\", \\\"search\\\": \\\"dfs\\\", "
        + "\\\"gcd\\\": \\\"off\\\"}; keys as getQueryOptions shows them.\"}, " + SmcObservations.SCHEMA + "}, "
        + "\"required\": [\"query\"], \"additionalProperties\": false}";

    private QueryOptionsTools() {}

    public static List<Tool> all(Workspace workspace) {
        return List.of(
            new Tool("getQueryOptions", GROUP, GET_DESCRIPTION, GET_SCHEMA, ThreadMark.EDT, args -> {
                NetDocument doc = workspace.selected();
                TAPNQuery query;
                try {
                    query = resolve(doc, workspace.ids(doc), (String) args.get("query"));
                } catch (ToolException e) {
                    throw new ToolException(ReadingTools.header(doc) + e.getMessage());
                }
                return ToolResult.ok(ReadingTools.header(doc) + describe(query, workspace.ids(doc).ofQuery(query), doc));
            }),
            new Tool("setQueryOptions", GROUP, SET_DESCRIPTION, SET_SCHEMA, ThreadMark.EDT, args -> {
                PetriNetTab tab = workspace.selectedTab();
                Map<?, ?> options = args.get("options") instanceof Map<?, ?> map ? map : Map.of();
                Object given = args.get("observations");
                List<?> observations = given instanceof List<?> list ? list : List.of();
                return EditTransaction.run(tab, tx -> {
                    if (given != null && !(given instanceof List<?>)) {
                        throw new ToolException("observations must be an array of operations, like [{\"op\": \"add\", "
                            + "\"name\": \"Stock\", \"expression\": \"TAPN1.Store\"}].");
                    }
                    set(tx, (String) args.get("query"), options, observations);
                });
            }));
    }

    private static TAPNQuery resolve(NetDocument doc, net.tapaal.mcp.model.IdSource ids, String ref) throws ToolException {
        return (TAPNQuery) new ElementResolver(doc, ids).resolve(ref, ElementResolver.Kind.QUERY).element();
    }

    // ---------------------------------------------------------------- the query and net the rules depend on

    private static final class Ctx {
        final TCTLAbstractProperty property;
        final String text;
        final boolean egOrAf;
        final boolean deadlock;
        final boolean reachability;
        final TAPNQuery.QueryCategory category;
        final NetDocument doc;
        final TimedArcPetriNetNetwork net;
        final TAPNLens lens;
        final IdSource ids;
        private Integer tokens;
        /** The places of inactive components left out of inclusionPlaces in this call, as "p78 Medium.Buffer". */
        final List<String> droppedInclusionPlaces = new ArrayList<>();

        Ctx(TAPNQuery query, NetDocument doc) {
            this.property = query.getProperty();
            this.text = property.toString();
            this.egOrAf = text.contains("EG") || text.contains("AF");
            this.deadlock = new HasDeadlockVisitor().hasDeadLock(property);
            this.reachability = !property.hasNestedPathQuantifiers() && (property instanceof TCTLAGNode || property instanceof TCTLEFNode);
            this.category = query.getCategory();
            this.doc = doc;
            this.net = doc.network();
            this.lens = doc.lens();
            this.ids = IdSource.forNetwork(net);
        }

        boolean ltl() { return category == TAPNQuery.QueryCategory.LTL; }
        boolean hyper() { return category == TAPNQuery.QueryCategory.HyperLTL; }
        boolean ctl() { return !ltl() && !hyper(); }

        List<ReductionOption> engines(boolean fastest) {
            return NewQuery.supportingEngines(NewQuery.required(property, net, lens, egOrAf, deadlock, fastest), lens);
        }

        boolean fastestAllowed() {
            return !lens.isGame() && net.isNonStrict() && !deadlock && !(property instanceof TCTLEGNode || property instanceof TCTLAFNode);
        }

        boolean canUseExplicitSearch() {
            return NewQuery.supports(ReductionOption.VerifyPN, EngineFeature.EXPLICIT_SEARCH)
                && (text.contains("AG") || text.contains("EF")) && !property.hasNestedPathQuantifiers();
        }

        boolean tarSupported(TAPNQuery s) {
            return ctl() && !lens.isGame() && s.getReductionOption() == ReductionOption.VerifyPN
                && (text.startsWith("AG") || text.startsWith("EF")) && !net.hasInhibitorArcs() && !property.hasNestedPathQuantifiers();
        }

        /** The tokens of the composed net, which the dialog subtracts from a raw k-bound to get the capacity. */
        int tokens() {
            if (tokens == null) {
                tokens = new TAPNComposer(SILENT, false).transformModel(net).value1().getNumberOfTokensInNet();
            }
            return tokens;
        }

        String kind() {
            if (lens.isStochastic()) return "stochastic net";
            String type = lens.isTimed() ? (lens.isGame() ? "timed game" : "timed net") : (lens.isGame() ? "untimed game" : "untimed net");
            if (lens.isColored()) type = "colored " + type;
            return lens.isTimed() ? type : type + ", " + (hyper() ? "HyperLTL" : ltl() ? "LTL" : "CTL") + " query";
        }
    }

    // ---------------------------------------------------------------- the options and their values

    /**
     * One option as the dialog shows it now.
     *
     * @param values the allowed values, or null for a number or text ({@code range} says which)
     * @param fixed  why it cannot be changed now, or null
     * @param note   why some values are missing, or null
     */
    private record Spec(String key, String value, List<String> values, String range, String fixed, String note) {
        String line() {
            if (fixed != null) return key + ": " + value + " (fixed: " + fixed + ")";
            String allowed = values != null ? String.join(" | ", values) : range;
            return key + ": " + value + " (" + allowed + (note == null ? "" : "; " + note) + ")";
        }
    }

    private static String engineName(ReductionOption engine) {
        return engine == null ? "none" : engine.name().toLowerCase(Locale.ROOT);
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private static String bound(int bound) {
        return bound == Integer.MAX_VALUE ? "unbounded" : String.valueOf(bound);
    }

    private static boolean discrete(TAPNQuery s) {
        return s.getReductionOption() == ReductionOption.VerifyDTAPN;
    }

    private static boolean uppaal(ReductionOption engine) {
        return engine == ReductionOption.COMBI || engine == ReductionOption.OPTIMIZEDSTANDARD || engine == ReductionOption.STANDARD
            || engine == ReductionOption.BROADCAST || engine == ReductionOption.DEGREE2BROADCAST;
    }

    private static boolean approximation(TAPNQuery s) {
        return s.isOverApproximationEnabled() || s.isUnderApproximationEnabled();
    }

    /** The value of {@code key} as getQueryOptions shows it. */
    private static String value(String key, TAPNQuery s, Ctx c) {
        SMCSettings smc = s.getSmcSettings() == null ? SMCSettings.Default() : s.getSmcSettings();
        return switch (key) {
            case "engine" -> engineName(s.getReductionOption());
            case "raw" -> onOff(s.getRawVerification());
            case "rawOptions" -> "\"" + (s.getRawVerificationPrompt() == null ? "" : s.getRawVerificationPrompt().strip()) + "\"";
            case "trace" -> s.getTraceOption() == null ? "none" : s.getTraceOption().name().toLowerCase(Locale.ROOT);
            case "search" -> s.getSearchOption() == null ? "default" : switch (s.getSearchOption()) {
                case HEURISTIC, RANDOMHEURISTIC -> "heuristic";
                default -> s.getSearchOption().name().toLowerCase(Locale.ROOT);
            };
            case "capacity" -> String.valueOf(s.getCapacity());
            case "approximation" -> s.isOverApproximationEnabled() ? "over" : s.isUnderApproximationEnabled() ? "under" : "none";
            case "approximationDenominator" -> String.valueOf(s.approximationDenominator());
            case "symmetry" -> onOff(s.useSymmetry());
            case "skeleton" -> onOff(s.useOverApproximation());
            case "discreteInclusion" -> onOff(s.discreteInclusion());
            case "inclusionPlaces" -> inclusionPlaces(SetQueriesCommand.Inclusion.of(s), c);
            case "timeDarts" -> onOff(s.useTimeDarts());
            case "stubborn" -> onOff(s.isStubbornReductionEnabled());
            case "gcd" -> onOff(s.useGCD());
            case "pTrie" -> onOff(s.usePTrie());
            case "traceNet" -> s.traceInOriginalNet() ? "original" : "unfolded";
            case "explicit" -> onOff(s.useExplicitSearch());
            case "tarjan" -> onOff(s.isTarjan());
            case "netReductions" -> onOff(s.useReduction());
            case "coloredReductions" -> onOff(s.useColoredReduction());
            case "queryReduction" -> onOff(s.isQueryReductionEnabled());
            case "tar" -> onOff(s.isTarOptionEnabled());
            case "siphonTrap" -> onOff(s.isSiphontrapEnabled());
            case "partitioning" -> onOff(s.usePartitioning());
            case "colorFixpoint" -> onOff(s.useColorFixpoint());
            case "symmetricVars" -> onOff(s.useSymmetricVars());
            case "smc.type" -> s.getVerificationType().name().toLowerCase(Locale.ROOT);
            case "smc.timeBound" -> bound(smc.timeBound);
            case "smc.stepBound" -> bound(smc.stepBound);
            case "smc.confidence" -> Float.toString(smc.confidence);
            case "smc.precision" -> Float.toString(smc.estimationIntervalWidth);
            case "smc.falsePositives" -> Float.toString(smc.falsePositives);
            case "smc.falseNegatives" -> Float.toString(smc.falseNegatives);
            case "smc.indifference" -> Float.toString(smc.indifferenceWidth);
            case "smc.probability" -> Float.toString(smc.geqThan);
            case "smc.traces" -> String.valueOf(s.getNumberOfTraces());
            case "smc.traceType" -> traceTypeName(s.getSmcTraceType());
            case "smc.numericPrecision" -> String.valueOf(smc.getNumericPrecision());
            case "smc.seed" -> smc.getSmcSeed().map(Long::toUnsignedString).orElse("none");
            case "smc.parallel" -> onOff(s.isParallel());
            case "smc.granularity" -> String.valueOf(s.getGranularity());
            case "smc.maxGranularity" -> onOff(s.isMaxGranularity());
            default -> throw new IllegalArgumentException(key);
        };
    }

    private static String traceTypeName(SMCTraceType type) {
        String name = type == null ? SMCTraceType.ANY : type.toString();
        return name.equals(SMCTraceType.SATISFIED) ? "satisfied" : name.equals(SMCTraceType.NOT_SATISFIED) ? "notSatisfied" : "any";
    }

    /** The options the dialog shows for the query with options {@code s}, in the dialog's order. */
    private static List<Spec> specs(TAPNQuery s, Ctx c) {
        List<Spec> out = new ArrayList<>();
        Specs b = new Specs(out, s, c);
        ReductionOption engine = s.getReductionOption();
        TAPNLens lens = c.lens;
        if (!lens.isTimed()) {
            b.fixed("engine", "the only engine for untimed nets");
        } else if (lens.isStochastic()) {
            b.fixed("engine", "the only engine for stochastic nets; TAPAAL does not use verifytapn for them");
        } else {
            List<String> engines = new ArrayList<>();
            List<String> uppaal = new ArrayList<>();
            for (ReductionOption e : c.engines(s.getTraceOption() == TraceOption.FASTEST)) {
                engines.add(engineName(e));
                if (uppaal(e)) uppaal.add(engineName(e));
            }
            if (engines.isEmpty()) {
                b.fixed("engine", "no engine supports this query on this net: " + whyNotTimedEngines(s, c, engines));
            } else {
                String notOffered = whyNotTimedEngines(s, c, engines);
                b.choice("engine", engines, "only the engines that support this query, net and trace"
                    + (uppaal.isEmpty() ? "" : "; " + String.join(", ", uppaal) + (uppaal.size() == 1 ? " is an UPPAAL engine" : " are UPPAAL engines")
                    + " (not run by verifyQueries)") + (notOffered.isEmpty() ? "" : "; not offered: " + notOffered));
            }
        }
        boolean rawEngine = engine == ReductionOption.VerifyTAPN || engine == ReductionOption.VerifyDTAPN || engine == ReductionOption.VerifyPN;
        if (rawEngine) {
            b.choice("raw", ON_OFF, null);
            if (s.getRawVerification()) b.range("rawOptions", "the engine's command-line options, e.g. \"--k-bound 5 --search-strategy DFS\"");
        }

        if (!lens.isTimed()) {
            untimedSpecs(b, s, c);
        } else if (lens.isStochastic()) {
            smcSpecs(b, s, c);
        } else {
            timedSpecs(b, s, c);
        }
        if (lens.isColored() && !NewQuery.supports(engine, EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET)) {
            // as the dialog, which hides the choice for this engine but keeps it for the next one
            b.fixed("traceNet", "not available with " + engineName(engine) + ", which shows traces on the unfolded net; the choice "
                + "applies again with an engine that supports it");
        } else if (lens.isColored()) {
            if (!lens.isTimed() && s.useExplicitSearch()) {
                b.fixed("traceNet", "explicit search shows traces in the original net");
            } else {
                b.choice("traceNet", List.of("original", "unfolded"), null);
            }
        }

        if (s.getRawVerification()) {
            for (int i = 0; i < out.size(); i++) {
                Spec spec = out.get(i);
                if (!spec.key().equals("raw") && !spec.key().equals("rawOptions")) {
                    out.set(i, new Spec(spec.key(), spec.value(), spec.values(), spec.range(), RAW_REASON, null));
                }
            }
        }
        return out;
    }

    private static void timedSpecs(Specs b, TAPNQuery s, Ctx c) {
        ReductionOption engine = s.getReductionOption();
        boolean game = c.lens.isGame();
        boolean fastest = s.getTraceOption() == TraceOption.FASTEST;
        boolean discrete = discrete(s);
        if (game) {
            b.fixed("trace", "games are verified without a trace");
        } else if (c.fastestAllowed()) {
            b.choice("trace", List.of("none", "some", "fastest"), null);
        } else {
            b.choice("trace", List.of("none", "some"), "fastest: only for nets without strict intervals and queries without deadlock, EG or AF");
        }
        if (fastest) {
            b.fixed("search", "trace: fastest uses its own search");
        } else {
            boolean bfs = !c.egOrAf || game;
            boolean heuristic = !game && !(c.egOrAf && !discrete && engine != ReductionOption.VerifyTAPN);
            List<String> values = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            if (heuristic) values.add("heuristic");
            else notes.add(game ? "heuristic: not for games" : "heuristic: not for EG or AF queries with " + engineName(engine));
            if (bfs) values.add("bfs");
            else notes.add("bfs: not for EG or AF queries");
            values.add("dfs");
            values.add("random");
            b.choice("search", values, notes.isEmpty() ? null : String.join(", ", notes));
        }
        b.range("capacity", "integer ≥ 0: extra tokens beyond those in the net (k-bound)");
        if (game) {
            b.fixed("approximation", "not for games");
        } else if (fastest) {
            b.fixed("approximation", "not with trace: fastest");
        } else {
            b.choice("approximation", List.of("none", "over", "under"), null);
            if (approximation(s)) b.range("approximationDenominator", "integer ≥ 2");
        }
        if (discrete) {
            b.fixed("symmetry", "not settable with verifydtapn");
        } else if (uppaal(engine) && (approximation(s) || s.getTraceOption() == TraceOption.SOME)) {
            b.fixed("symmetry", "not with over/under-approximation or trace: some on " + engineName(engine));
        } else {
            b.choice("symmetry", ON_OFF, null);
        }
        if (c.deadlock || c.egOrAf) {
            b.fixed("skeleton", "not for queries with deadlock, EG or AF");
        } else {
            b.choice("skeleton", ON_OFF, null);
        }
        if (engine == ReductionOption.VerifyTAPN) {
            b.choice("discreteInclusion", ON_OFF, null);
            if (s.discreteInclusion()) b.range("inclusionPlaces", INCLUSION_RANGE);
            else b.fixed("inclusionPlaces", "discreteInclusion is off; TAPAAL's query dialog chooses inclusion places only with it on");
        }
        if (discrete) {
            String timeDarts = c.net.isNonStrict() && c.egOrAf ? "not for EG or AF queries on nets without strict intervals"
                : c.net.hasUrgentTransitions() ? "not with urgent transitions"
                : fastest ? "not with trace: fastest"
                : game ? "not for games"
                : c.deadlock && c.egOrAf ? "not for EG or AF queries with deadlock" : null;
            if (timeDarts != null) b.fixed("timeDarts", timeDarts);
            else b.choice("timeDarts", ON_OFF, null);
            if (c.egOrAf) b.fixed("stubborn", "not for EG or AF queries with verifydtapn");
            else if (s.useTimeDarts()) b.fixed("stubborn", "not with timeDarts: on");
            else b.choice("stubborn", ON_OFF, null);
            if (c.deadlock || c.egOrAf || game) b.fixed("gcd", game ? "not for games" : "not for queries with deadlock, EG or AF");
            else b.choice("gcd", ON_OFF, null);
            b.choice("pTrie", ON_OFF, null);
        }
    }

    private static void untimedSpecs(Specs b, TAPNQuery s, Ctx c) {
        boolean game = c.lens.isGame();
        boolean colored = c.lens.isColored();
        boolean explicit = s.useExplicitSearch();
        if (game) {
            b.fixed("trace", "games are verified without a trace");
        } else if (c.reachability || c.ltl() || c.hyper()) {
            b.choice("trace", List.of("none", "some"), null);
        } else {
            b.fixed("trace", "only for EF and AG queries without nested quantifiers, and LTL queries");
        }
        if (colored && !game) {
            if (c.canUseExplicitSearch()) b.choice("explicit", ON_OFF, null);
            else b.fixed("explicit", "only for EF and AG queries without nested quantifiers");
        }
        if (c.ltl()) b.choice("tarjan", ON_OFF, null);
        else if (c.hyper()) b.fixed("tarjan", "not for HyperLTL queries");
        if (c.hyper()) {
            b.fixed("search", "HyperLTL queries use depth first search");
        } else {
            List<String> values = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            if (!game) values.add("heuristic");
            else notes.add("heuristic: not for games");
            if (!c.ltl()) values.add("bfs");
            else notes.add("bfs: not for LTL queries");
            values.add("dfs");
            if (c.ltl() && !s.isTarjan() && s.getTraceOption() == TraceOption.SOME) notes.add("random: not for LTL with trace: some and tarjan: off");
            else values.add("random");
            b.choice("search", values, notes.isEmpty() ? null : String.join(", ", notes));
        }
        b.range("capacity", "integer ≥ 0: extra tokens beyond those in the net (k-bound)");
        if (game) b.fixed("netReductions", "not for games");
        else b.choice("netReductions", ON_OFF, null);
        if (colored) {
            if (game) b.fixed("coloredReductions", "not for games");
            else if (s.getTraceOption() == TraceOption.SOME) b.fixed("coloredReductions", "not with trace: some");
            else b.choice("coloredReductions", ON_OFF, null);
        }
        b.choice("queryReduction", ON_OFF, null);
        b.choice("stubborn", ON_OFF, null);
        if (c.tarSupported(s)) b.choice("tar", ON_OFF, null);
        else b.fixed("tar", "only for CTL EF and AG queries without nested quantifiers on nets without inhibitor arcs, not games");
        if (c.ctl() && !game) b.choice("siphonTrap", ON_OFF, null);
        else b.fixed("siphonTrap", game ? "not for games" : "only for CTL queries");
        if (colored) {
            for (String key : List.of("partitioning", "colorFixpoint", "symmetricVars")) {
                if (explicit) b.fixed(key, "not with explicit search");
                else b.choice(key, ON_OFF, null);
            }
        }
    }

    private static void smcSpecs(Specs b, TAPNQuery s, Ctx c) {
        SMCSettings smc = s.getSmcSettings();
        String probability = "number between 0 and 1 (exclusive)";
        b.choice("smc.type", List.of("quantitative", "qualitative", "simulate"), null);
        b.range("smc.timeBound", "integer ≥ 1 or unbounded (maximum accumulated delay of a run; not both bounds unbounded)");
        b.range("smc.stepBound", "integer ≥ 1 or unbounded (maximum transition firings of a run; not both bounds unbounded)");
        switch (s.getVerificationType()) {
            case QUANTITATIVE -> {
                b.range("smc.confidence", probability);
                b.range("smc.precision", probability + ": the estimate is ± this");
            }
            case QUALITATIVE -> {
                b.range("smc.falsePositives", probability);
                b.range("smc.falseNegatives", probability);
                b.range("smc.indifference", probability + ": indifference region width");
                b.range("smc.probability", probability + ": checks whether the property holds with probability ≥ this");
            }
            case SIMULATE -> {
                b.range("smc.traces", "integer ≥ 1: number of runs to show");
                b.choice("smc.traceType", List.of("any", "satisfied", "notSatisfied"), null);
            }
        }
        b.range("smc.numericPrecision", "integer from 1 to 18: digits after the decimal point when sampling");
        b.range("smc.seed", "unsigned 64-bit integer, or none for a random seed");
        b.choice("smc.parallel", ON_OFF, null);
        b.choice("smc.maxGranularity", ON_OFF, null);
        if (!s.isMaxGranularity()) b.range("smc.granularity", "integer ≥ 1: granularity of observations");
        if (smc == null) throw new IllegalStateException("stochastic query without SMC settings");
    }

    /** Adds specs with the current value of their key. */
    private record Specs(List<Spec> out, TAPNQuery s, Ctx c) {
        void fixed(String key, String reason) { out.add(new Spec(key, value(key, s, c), null, null, reason, null)); }
        void choice(String key, List<String> values, String note) { out.add(new Spec(key, value(key, s, c), values, null, null, note)); }
        void range(String key, String range) { out.add(new Spec(key, value(key, s, c), null, range, null, null)); }
    }

    /** Every option key, in the order changes are listed. */
    private static final List<String> ALL_KEYS = List.of("engine", "raw", "rawOptions", "trace", "search", "capacity", "approximation",
        "approximationDenominator", "symmetry", "skeleton", "discreteInclusion", "inclusionPlaces", "timeDarts", "stubborn", "gcd", "pTrie", "traceNet",
        "explicit", "tarjan", "netReductions", "coloredReductions", "queryReduction", "tar", "siphonTrap", "partitioning",
        "colorFixpoint", "symmetricVars", "smc.type", "smc.timeBound", "smc.stepBound", "smc.confidence", "smc.precision",
        "smc.falsePositives", "smc.falseNegatives", "smc.indifference", "smc.probability", "smc.traces", "smc.traceType",
        "smc.numericPrecision", "smc.seed", "smc.parallel", "smc.granularity", "smc.maxGranularity");

    // ---------------------------------------------------------------- getQueryOptions

    /** A copy of {@code query}'s options to work on (the query itself is changed only through SetQueriesCommand). */
    private static TAPNQuery scratch(TAPNQuery query, SetQueriesCommand.Options options) {
        TAPNQuery s = new TAPNQuery(query.getName(), query.getCapacity(), query.getProperty(), query.getTraceOption(),
            query.getSearchOption(), query.getReductionOption(), false, false, false, false, false, false,
            query.getHashTableSize(), query.getExtrapolationOption(), query.inclusionPlaces(), false, false, 0,
            false, false, false, query.isColored(), false, false, "");
        s.setCategory(query.getCategory());
        options.applyTo(s, false); // the observations are not options, and the live ones must not change
        return s;
    }

    static String describe(TAPNQuery query, String uid, NetDocument doc) {
        Ctx c = new Ctx(query, doc);
        TAPNQuery s = scratch(query, SetQueriesCommand.Options.of(query));
        StringBuilder out = new StringBuilder("Query " + uid + " \"" + query.getName() + "\": " + c.text + " (" + c.kind() + ")\n");
        List<String> unused = new ArrayList<>();
        for (Spec spec : specs(s, c)) {
            if (RAW_REASON.equals(spec.fixed())) unused.add(spec.key() + " " + spec.value());
            else out.append(spec.line()).append('\n');
        }
        if (!unused.isEmpty()) {
            out.append("Not used while raw is on (set raw: off to change them): ").append(String.join(", ", unused)).append('\n');
        }
        if (c.lens.isStochastic()) out.append(SmcObservations.describe(query));
        return out.toString();
    }

    // ---------------------------------------------------------------- setQueryOptions

    private static void set(EditTransaction tx, String ref, Map<?, ?> requested, List<?> observationOps) throws ToolException {
        NetDocument doc = tx.document();
        TAPNQuery query = resolve(doc, tx.ids(), ref);
        String uid = tx.ids().ofQuery(query);
        if (requested.isEmpty() && observationOps.isEmpty()) {
            throw new ToolException("options is empty; give at least one option, e.g. {\"trace\": \"some\"}, or observations.");
        }
        if (!observationOps.isEmpty() && !doc.lens().isStochastic()) {
            throw new ToolException("observations are only for queries of stochastic nets (SMC); query " + uid + " \""
                + query.getName() + "\" is on a net that is not stochastic (" + net.tapaal.mcp.model.NetSummary.netType(doc.lens()) + ").");
        }
        Ctx c = new Ctx(query, doc);
        SetQueriesCommand.Options before = SetQueriesCommand.Options.of(query);
        TAPNQuery s = scratch(query, before);

        applyAll(s, c, requested, "query " + uid, before.more().raw());

        // the scratch query has no observations of its own: the query's are kept unless observationOps change them
        SetQueriesCommand.Options after = SetQueriesCommand.Options.of(s).withObservations(before.more().smc().observations());
        boolean optionsChanged = !after.equals(before);
        String label = "query " + uid + " \"" + query.getName() + "\"";
        List<String> observationLines = new ArrayList<>();
        if (!observationOps.isEmpty()) {
            after = after.withObservations(SmcObservations.apply(observationOps, before.more().smc().observations(), doc, label, observationLines));
        }
        if (after.equals(before)) {
            tx.changed("Query " + uid + " \"" + query.getName() + "\" already had these options.");
            droppedNote(tx, c);
            return;
        }
        List<String> changes = changes(scratch(query, before), s, c, requested.keySet());
        List<SetQueriesCommand.State> was = new ArrayList<>();
        List<SetQueriesCommand.State> will = new ArrayList<>();
        for (TAPNQuery q : doc.queries()) {
            SetQueriesCommand.State state = SetQueriesCommand.State.of(q);
            was.add(state);
            will.add(q == query ? new SetQueriesCommand.State(q, state.name(), state.property(), state.active(), after) : state);
        }
        tx.execute(new SetQueriesCommand(tx.tab(), was, will));
        if (optionsChanged || !changes.isEmpty()) {
            tx.changed("Changed " + label + ": " + (changes.isEmpty() ? "no shown option changed, but its stored options are now as TAPAAL's query dialog saves them"
                : String.join("; ", changes)) + ".");
        }
        observationLines.forEach(tx::changed);
        droppedNote(tx, c);
    }

    /**
     * Applies the {@code requested} options to the scratch query {@code s} one by one with the dialog's rules, each
     * followed by the changes it makes to the options that depend on it; refused as setQueryOptions refuses them.
     * {@code who} names the query in refusals ("query q3"); {@code wasRaw} is whether raw options were on before.
     */
    private static void applyAll(TAPNQuery s, Ctx c, Map<?, ?> requested, String who, boolean wasRaw) throws ToolException {
        List<String> keys = new ArrayList<>();
        for (Object key : requested.keySet()) keys.add(String.valueOf(key));
        List<String> order = new ArrayList<>(FIRST);
        for (Spec spec : specs(s, c)) order.add(spec.key());
        keys.sort((a, b) -> Integer.compare(rank(order, a), rank(order, b)));

        Map<String, String> expected = new java.util.LinkedHashMap<>();
        for (String key : keys) {
            List<Spec> specs = specs(s, c);
            Spec spec = specs.stream().filter(x -> x.key().equals(key)).findFirst().orElse(null);
            List<String> valid = specs.stream().filter(x -> x.fixed() == null).map(Spec::key).toList();
            if (spec == null) {
                if (!ALL_KEYS.contains(key)) {
                    throw new ToolException("`" + key + "` is not an option. The options " + who + " can change now are "
                        + String.join(", ", valid) + ".");
                }
                throw new ToolException("`" + key + "` does not apply to " + who + " with its options"
                    + (keys.size() > 1 ? " (after the other changes of this call)" : "") + " on this " + c.kind()
                    + "; the options it can change now are " + String.join(", ", valid) + ".");
            }
            SetQueriesCommand.Options previous = SetQueriesCommand.Options.of(s);
            apply(spec, requested.get(key), s, c);
            expected.put(key, value(key, s, c));
            adjust(previous, s, c);
        }
        if (s.getRawVerification() && !wasRaw && !requested.containsKey("rawOptions")) {
            throw new ToolException("raw: on needs rawOptions, the engine's command-line options (e.g. \"--k-bound 5 --search-strategy DFS\").");
        }
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            String now = value(entry.getKey(), s, c);
            if (!now.equals(entry.getValue())) {
                Spec spec = specs(s, c).stream().filter(x -> x.key().equals(entry.getKey())).findFirst().orElse(null);
                String why = spec == null ? "" : spec.fixed() != null ? " (" + spec.fixed() + ")" : spec.note() != null ? " (" + spec.note() + ")" : "";
                throw new ToolException("`" + entry.getKey() + "` " + entry.getValue() + " does not go with the other options of this call: "
                    + "TAPAAL's query dialog changes it to " + now + why + ".");
            }
        }
    }

    /**
     * A new query for a one-off check of verifyQueries: the options TAPAAL's query dialog gives a new query with this
     * text, then {@code requested} applied as setQueryOptions applies them. The net is not changed. {@code name} names
     * it in refusals and answers. Call on the EDT.
     */
    static TAPNQuery checkQuery(NetDocument doc, String name, TCTLAbstractProperty property, TAPNQuery.QueryCategory category,
                                Map<?, ?> requested) throws ToolException {
        TAPNQuery query = NewQuery.create(name, property, category, doc.network(), doc.lens());
        query.setActive(NewQuery.derivedActive(property, doc.network()));
        if (requested.isEmpty()) return query;
        Ctx c = new Ctx(query, doc);
        SetQueriesCommand.Options before = SetQueriesCommand.Options.of(query);
        TAPNQuery s = scratch(query, before);
        applyAll(s, c, requested, name, before.more().raw());
        SetQueriesCommand.Options.of(s).withObservations(before.more().smc().observations()).applyTo(query, false);
        return query;
    }

    private static void droppedNote(EditTransaction tx, Ctx c) {
        if (c.droppedInclusionPlaces.isEmpty()) return;
        tx.changed("Note: left out of inclusionPlaces, as TAPAAL's query dialog does, the places of inactive components: "
            + String.join(", ", c.droppedInclusionPlaces) + ".");
    }

    private static int rank(List<String> order, String key) {
        int i = order.indexOf(key);
        return i < 0 ? order.size() : i;
    }

    /** Every option whose value differs, the requested ones first; the others with why they changed. */
    private static List<String> changes(TAPNQuery before, TAPNQuery after, Ctx c, Set<?> requested) {
        Set<String> keys = new LinkedHashSet<>();
        List<Spec> afterSpecs = specs(after, c);
        for (Spec spec : specs(before, c)) keys.add(spec.key());
        for (Spec spec : afterSpecs) keys.add(spec.key());
        keys.addAll(ALL_KEYS);
        List<String> direct = new ArrayList<>();
        List<String> dependent = new ArrayList<>();
        for (String key : keys) {
            String from = value(key, before, c);
            String to = value(key, after, c);
            if (from.equals(to)) continue;
            String line = key + " " + from + " → " + to;
            if (requested.contains(key)) {
                direct.add(line);
                continue;
            }
            Spec spec = afterSpecs.stream().filter(x -> x.key().equals(key)).findFirst().orElse(null);
            String why;
            if (key.equals("capacity") && after.getRawVerification()) why = "the k-bound of rawOptions minus the net's tokens, as the dialog computes it";
            else if (key.equals("capacity")) why = "the dialog's capacity again, as raw is off";
            else if (spec == null) why = "not used with these options";
            else if (spec.fixed() != null) why = spec.fixed();
            else if (spec.note() != null) why = spec.note();
            else why = "as TAPAAL's query dialog does";
            dependent.add(line + " (" + why + ")");
        }
        direct.addAll(dependent);
        return direct;
    }

    // ---------------------------------------------------------------- parsing and applying one option

    private static void apply(Spec spec, Object raw, TAPNQuery s, Ctx c) throws ToolException {
        String key = spec.key();
        if (key.equals("inclusionPlaces")) {
            SetQueriesCommand.Inclusion inclusion = inclusion(raw, c);
            if (spec.fixed() != null && !inclusion.equals(SetQueriesCommand.Inclusion.of(s))) {
                throw new ToolException("`" + key + "` is " + spec.value() + " and cannot be changed now: " + spec.fixed() + ".");
            }
            inclusion.applyTo(s);
            return;
        }
        String text = raw == null ? "" : raw instanceof Double d && d == Math.rint(d) && !d.isInfinite() ? String.valueOf(d.longValue()) : String.valueOf(raw).strip();
        if (key.equals("engine") && spec.values() != null && spec.fixed() == null) {
            ReductionOption wanted = null;
            for (ReductionOption option : ReductionOption.values()) {
                if (engineName(option).equalsIgnoreCase(text)) wanted = option;
            }
            String why = wanted == null || spec.values().contains(engineName(wanted)) ? null : whyNot(wanted, s, c);
            if (why != null) {
                throw new ToolException("`engine` cannot be " + engineName(wanted) + ": " + engineName(wanted) + " " + why
                    + ". The engines for this query, net and trace are " + String.join(", ", spec.values()) + ".");
            }
        }
        if (spec.values() != null) {
            String value = choose(key, text, raw, spec);
            if (spec.fixed() != null) {
                if (!value.equals(spec.value())) throw new ToolException("`" + key + "` is " + spec.value() + " and cannot be changed now: " + spec.fixed() + ".");
                return;
            }
            applyChoice(key, value, s, c);
            return;
        }
        if (spec.fixed() != null) {
            String given = raw instanceof Boolean bool ? onOff(bool) : text;
            if (!given.equalsIgnoreCase(spec.value()) && !("\"" + given + "\"").equals(spec.value())) {
                throw new ToolException("`" + key + "` is " + spec.value() + " and cannot be changed now: " + spec.fixed() + ".");
            }
            return;
        }
        SMCSettings smc = s.getSmcSettings();
        switch (key) {
            case "rawOptions" -> {
                if (text.isEmpty()) throw new ToolException("`rawOptions` cannot be empty; set raw: off to use the dialog's options.");
                String refusal = net.tapaal.mcp.verify.RawOptions.refusal(text);
                if (refusal != null) throw new ToolException("`rawOptions`: " + refusal + ".");
                s.setRawVerificationPrompt(text);
                rawCapacity(s, c);
            }
            case "capacity" -> {
                int n = integer(key, text, 0, Integer.MAX_VALUE, spec.range());
                s.setCapacity(n);
                if (c.lens.isTimed()) s.setOldCapacity(n);
            }
            case "approximationDenominator" -> s.setApproximationDenominator(integer(key, text, 2, Integer.MAX_VALUE, spec.range()));
            case "smc.timeBound", "smc.stepBound" -> {
                boolean time = key.equals("smc.timeBound");
                int n = text.equalsIgnoreCase("unbounded") ? Integer.MAX_VALUE : integer(key, text, 1, Integer.MAX_VALUE - 1, spec.range());
                int other = time ? smc.stepBound : smc.timeBound;
                if (n == Integer.MAX_VALUE && other == Integer.MAX_VALUE) {
                    throw new ToolException("`" + key + "` cannot be unbounded while " + (time ? "smc.stepBound" : "smc.timeBound") + " is unbounded; bound one of them.");
                }
                if (time) smc.timeBound = n;
                else smc.stepBound = n;
            }
            case "smc.confidence" -> smc.confidence = probability(key, text);
            case "smc.precision" -> smc.estimationIntervalWidth = probability(key, text);
            case "smc.falsePositives" -> smc.falsePositives = probability(key, text);
            case "smc.falseNegatives" -> smc.falseNegatives = probability(key, text);
            case "smc.indifference" -> smc.indifferenceWidth = probability(key, text);
            case "smc.probability" -> smc.geqThan = probability(key, text);
            case "smc.traces" -> s.setNumberOfTraces(integer(key, text, 1, Integer.MAX_VALUE, spec.range()));
            case "smc.numericPrecision" -> smc.setNumericPrecision(integer(key, text, 1, 18, spec.range()));
            case "smc.granularity" -> s.setGranularity(integer(key, text, 1, Integer.MAX_VALUE, spec.range()));
            case "smc.seed" -> {
                if (text.equalsIgnoreCase("none") || text.isEmpty()) {
                    smc.setSmcSeed(Optional.empty());
                } else {
                    try {
                        smc.setSmcSeed(Optional.of(Long.parseUnsignedLong(text)));
                    } catch (NumberFormatException e) {
                        throw new ToolException("`smc.seed` must be " + spec.range() + "; `" + text + "` is not.");
                    }
                }
            }
            default -> throw new IllegalStateException(key);
        }
    }

    private static final String INCLUSION_RANGE = "all (every place, TAPAAL's \"Use all places for inclusion checking\"), none, or "
        + "an array of places (ids like p3, names, or Component.Name): the shared places and the places of active components (places of "
        + "inactive components are left out, as TAPAAL's dialog does, with a note)";

    /**
     * "all", "none" or "[p3 Sender.P0, p9 Medium]": the inclusion places with their ids, in the dialog's order. A place
     * the list names that is not in the net (left there by older TAPAAL versions, which did not update the list when a
     * place was shared, unshared or deleted as a shared place) is shown by name as no longer in the net.
     */
    private static String inclusionPlaces(SetQueriesCommand.Inclusion inclusion, Ctx c) {
        if (inclusion.all()) return "all";
        if (inclusion.places().isEmpty()) return "none";
        List<String> places = new ArrayList<>();
        for (TimedPlace p : inclusion.places()) {
            if (p == null) {
                places.add("? (no longer in the net)");
                continue;
            }
            String uid;
            try {
                uid = c.ids.of(p);
            } catch (IllegalArgumentException e) { // not a place of the net any more
                uid = null;
            }
            // a local place taken out of its component (shared, deleted) has no component any more
            String former = p instanceof LocalTimedPlace local && local.model() == null ? "former local place " : "";
            places.add(uid == null ? former + p + " (no longer in the net)" : uid + " " + p);
        }
        return "[" + String.join(", ", places) + "]";
    }

    /**
     * The inclusion places {@code raw} gives: "all", "none" or an array of places, which must be places the dialog lists
     * (ChooseInclusionPlacesDialog: the shared places, then the other places of the active components); in its order.
     */
    private static SetQueriesCommand.Inclusion inclusion(Object raw, Ctx c) throws ToolException {
        if (raw instanceof String text && text.strip().equalsIgnoreCase("all")) return new SetQueriesCommand.Inclusion(true, List.of());
        if (raw instanceof String text && text.strip().equalsIgnoreCase("none")) return new SetQueriesCommand.Inclusion(false, List.of());
        if (!(raw instanceof List<?> refs)) {
            throw new ToolException("`inclusionPlaces` takes \"all\", \"none\" or an array of places, e.g. [\"p3\", \"Sender.P0\"]; `"
                + raw + "` is none of them.");
        }
        if (refs.isEmpty()) return new SetQueriesCommand.Inclusion(false, List.of());
        ElementResolver resolver = new ElementResolver(c.doc, c.ids);
        Set<TimedPlace> chosen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Object ref : refs) {
            if (!(ref instanceof String name)) throw new ToolException("`inclusionPlaces` lists places by id or name; `" + ref + "` is not one.");
            TimedPlace place;
            try {
                place = (TimedPlace) resolver.resolve(name, ElementResolver.Kind.PLACE).element();
            } catch (ToolException e) {
                throw new ToolException("inclusionPlaces: " + e.getMessage());
            }
            // the dialog lists only these and drops a chosen place of a component made inactive since
            if (!place.isShared() && place instanceof LocalTimedPlace local && !local.model().isActive()) {
                String dropped = c.ids.of(place) + " " + place;
                if (!c.droppedInclusionPlaces.contains(dropped)) c.droppedInclusionPlaces.add(dropped);
                continue;
            }
            chosen.add(place);
        }
        List<TimedPlace> ordered = new ArrayList<>();
        for (TimedPlace p : inclusionCandidates(c.net)) {
            if (chosen.contains(p)) ordered.add(p);
        }
        return new SetQueriesCommand.Inclusion(false, java.util.Collections.unmodifiableList(ordered));
    }

    /** The places ChooseInclusionPlacesDialog lists, in its order. */
    private static List<TimedPlace> inclusionCandidates(TimedArcPetriNetNetwork net) {
        List<TimedPlace> out = new ArrayList<>();
        List<TimedPlace> shared = new ArrayList<>(net.sharedPlaces());
        shared.sort((p1, p2) -> p1.name().compareToIgnoreCase(p2.name()));
        out.addAll(shared);
        for (TimedArcPetriNet component : net.activeTemplates()) {
            List<TimedPlace> places = new ArrayList<>(component.places());
            places.sort((p1, p2) -> p1.name().compareToIgnoreCase(p2.name()));
            for (TimedPlace p : places) {
                if (!p.isShared()) out.add(p);
            }
        }
        return out;
    }

    private static String choose(String key, String text, Object raw, Spec spec) throws ToolException {
        if (raw instanceof Boolean bool && spec.values().equals(ON_OFF)) return onOff(bool);
        String t = text.equalsIgnoreCase("true") && spec.values().equals(ON_OFF) ? "on"
            : text.equalsIgnoreCase("false") && spec.values().equals(ON_OFF) ? "off" : text;
        for (String value : spec.values()) {
            if (value.equalsIgnoreCase(t)) return value;
        }
        if (spec.fixed() != null && spec.value().equalsIgnoreCase(t)) return spec.value();
        if (spec.fixed() != null) throw new ToolException("`" + key + "` is " + spec.value() + " and cannot be changed now: " + spec.fixed() + ".");
        throw new ToolException("`" + key + "` cannot be `" + text + "`; it takes " + String.join(", ", spec.values())
            + (spec.note() == null ? "" : " (" + spec.note() + ")") + ".");
    }

    private static void applyChoice(String key, String value, TAPNQuery s, Ctx c) {
        boolean on = value.equals("on");
        switch (key) {
            case "engine" -> s.setReductionOption(ReductionOption.valueOf(engineEnum(value)));
            case "raw" -> {
                if (on == s.getRawVerification()) return;
                int spinner = s.getOldCapacity() != null ? s.getOldCapacity() : s.getCapacity();
                s.setRawVerification(on);
                if (on) {
                    if (c.lens.isTimed()) s.setOldCapacity(spinner);
                    rawCapacity(s, c);
                } else {
                    s.setCapacity(spinner);
                    if (c.lens.isTimed()) s.setOldCapacity(spinner);
                }
            }
            case "trace" -> s.setTraceOption(TraceOption.valueOf(value.toUpperCase(Locale.ROOT)));
            case "search" -> s.setSearchOption(value.equals("heuristic") ? SearchOption.HEURISTIC : SearchOption.valueOf(value.toUpperCase(Locale.ROOT)));
            case "approximation" -> {
                s.setUseOverApproximationEnabled(value.equals("over"));
                s.setUseUnderApproximationEnabled(value.equals("under"));
            }
            case "symmetry" -> s.setUseSymmetry(on);
            case "skeleton" -> s.setUseOverApproximation(on);
            case "discreteInclusion" -> s.setDiscreteInclusion(on);
            case "timeDarts" -> s.setUseTimeDarts(on);
            case "stubborn" -> s.setUseStubbornReduction(on);
            case "gcd" -> s.setUseGCD(on);
            case "pTrie" -> s.setUsePTrie(on);
            case "traceNet" -> s.setTraceInOriginalNet(value.equals("original"));
            case "explicit" -> {
                s.setUseExplicitSearch(on);
                if (on) s.setTraceInOriginalNet(true);
            }
            case "tarjan" -> s.setUseTarjan(on);
            case "netReductions" -> s.setUseReduction(on);
            case "coloredReductions" -> s.setUseColoredReduction(on);
            case "queryReduction" -> s.setUseQueryReduction(on);
            case "tar" -> s.setUseTarOption(on);
            case "siphonTrap" -> s.setUseSiphontrap(on);
            case "partitioning" -> s.setUsePartitioning(on);
            case "colorFixpoint" -> s.setUseColorFixpoint(on);
            case "symmetricVars" -> s.setUseSymmetricVars(on);
            case "smc.type" -> {
                TAPNQuery.VerificationType type = TAPNQuery.VerificationType.valueOf(value.toUpperCase(Locale.ROOT));
                s.setVerificationType(type);
                s.getSmcSettings().compareToFloat = type == TAPNQuery.VerificationType.QUALITATIVE;
            }
            case "smc.traceType" -> s.setSmcTraceType(new SMCTraceType(value.equals("satisfied") ? SMCTraceType.SATISFIED
                : value.equals("notSatisfied") ? SMCTraceType.NOT_SATISFIED : SMCTraceType.ANY));
            case "smc.parallel" -> s.setParallel(on);
            case "smc.maxGranularity" -> s.setMaxGranularity(on);
            default -> throw new IllegalStateException(key);
        }
    }

    private static String engineEnum(String name) {
        for (ReductionOption option : ReductionOption.values()) {
            if (engineName(option).equals(name)) return option.name();
        }
        throw new IllegalArgumentException(name);
    }

    /** The capacity the dialog saves with raw options on: their k-bound minus the net's tokens (QueryDialog.getQuery). */
    private static void rawCapacity(TAPNQuery s, Ctx c) {
        int tokens = c.tokens();
        s.setCapacity(VerificationArguments.getKBound(s.getRawVerificationPrompt()).orElse(tokens) - tokens);
    }

    private static int integer(String key, String text, int min, int max, String range) throws ToolException {
        try {
            long n = Long.parseLong(text);
            if (n >= min && n <= max) return (int) n;
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new ToolException("`" + key + "` must be " + range + "; `" + text + "` is not.");
    }

    private static float probability(String key, String text) throws ToolException {
        try {
            float p = Float.parseFloat(text);
            if (p > 0 && p < 1) return p;
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new ToolException("`" + key + "` must be a number between 0 and 1 (exclusive); `" + text + "` is not.");
    }

    // ---------------------------------------------------------------- why an engine is not offered

    private static Set<EngineFeature> required(TAPNQuery s, Ctx c) {
        return NewQuery.required(c.property, c.net, c.lens, c.egOrAf, c.deadlock, s.getTraceOption() == TraceOption.FASTEST);
    }

    private static String whyNot(ReductionOption engine, TAPNQuery s, Ctx c) {
        return NewQuery.whyNot(engine, required(s, c), c.net, c.lens);
    }

    private static String whyNotTimedEngines(TAPNQuery s, Ctx c, List<?> offered) {
        return NewQuery.whyNotTimedEngines(required(s, c), c.net, c.lens, offered);
    }

    // ---------------------------------------------------------------- the dialog's dependent adjustments

    /**
     * Changes what the dialog changes after one option changed from {@code previous}: options the new choice rules out,
     * and symmetry reduction turned back on when its check box becomes enabled again. With raw options on, nothing.
     */
    private static void adjust(SetQueriesCommand.Options previous, TAPNQuery s, Ctx c) throws ToolException {
        if (s.getRawVerification()) return;
        if (!c.lens.isTimed()) {
            adjustUntimed(s, c);
        } else if (c.lens.isStochastic()) {
            s.setReductionOption(ReductionOption.VerifyDTAPN);
            s.setUseGCD(false);
            s.setUseOverApproximation(false);
        } else {
            adjustTimed(previous, s, c);
        }
        // The dialog also saves the colored-only options as off for other nets; they are left as they are there, unused.
        // traceNet stays as chosen when the engine changes: an engine without the feature ignores it (Verifier reads it
        // only for verifydtapn and verifypn), and the next engine that has it uses the choice again, as in the dialog,
        // whose radio buttons keep it. It is saved as chosen, so that it applies again after a reload.
    }

    private static void adjustTimed(SetQueriesCommand.Options previous, TAPNQuery s, Ctx c) throws ToolException {
        boolean game = c.lens.isGame();
        if (s.getTraceOption() == TraceOption.FASTEST && !c.fastestAllowed()) s.setTraceOption(game ? TraceOption.NONE : TraceOption.SOME);
        boolean fastest = s.getTraceOption() == TraceOption.FASTEST;
        List<ReductionOption> engines = c.engines(fastest);
        if (engines.isEmpty()) {
            throw new ToolException("no verification engine supports this query on this net with these options (" + whyNotTimedEngines(s, c, engines)
                + "), so TAPAAL's query dialog would not save it.");
        }
        if (!engines.contains(s.getReductionOption())) s.setReductionOption(engines.get(0));
        ReductionOption engine = s.getReductionOption();
        boolean discrete = engine == ReductionOption.VerifyDTAPN;
        if (c.net.isNonStrict() && c.egOrAf) s.setUseTimeDarts(false);

        // refreshSymmetryReduction
        boolean approximation = approximation(s);
        if (!discrete && engine != ReductionOption.VerifyPN) {
            if (uppaal(engine) && (approximation || s.getTraceOption() == TraceOption.SOME)) {
                s.setUseSymmetry(false);
            } else if (symmetryDisabled(previous, c)) {
                s.setUseSymmetry(true);
            }
        }
        // refreshStubbornReduction
        if (s.useTimeDarts()) s.setUseStubbornReduction(false);
        // refreshDiscreteOptions
        if (discrete) {
            if (c.net.hasUrgentTransitions() || fastest || game) s.setUseTimeDarts(false);
            if (c.deadlock || c.egOrAf || game) s.setUseGCD(false);
            if (c.deadlock && c.egOrAf) {
                s.setUseTimeDarts(false);
                s.setUseSymmetry(false);
            }
            if (c.egOrAf) s.setUseStubbornReduction(false);
        }
        // refreshOverApproximationOption
        if (c.deadlock || c.egOrAf) s.setUseOverApproximation(false);
        if (fastest) {
            s.setUseOverApproximationEnabled(false);
            s.setUseUnderApproximationEnabled(false);
        }
        // getTimedQuery saves discrete inclusion only for verifytapn
        if (engine != ReductionOption.VerifyTAPN) s.setDiscreteInclusion(false);
        // updateSearchStrategies and getSearchOption
        if (fastest) {
            s.setSearchOption(SearchOption.DEFAULT);
        } else {
            boolean bfs = !c.egOrAf || game;
            boolean heuristic = !game && !(c.egOrAf && !discrete && engine != ReductionOption.VerifyTAPN);
            SearchOption search = s.getSearchOption() == SearchOption.RANDOMHEURISTIC ? SearchOption.HEURISTIC : s.getSearchOption();
            boolean enabled = search != null && switch (search) {
                case HEURISTIC -> heuristic;
                case BFS -> bfs;
                case DFS, RANDOM -> true;
                default -> false;
            };
            s.setSearchOption(enabled ? search : heuristic ? SearchOption.HEURISTIC : SearchOption.DFS);
        }
    }

    /** Whether the dialog's symmetry check box was disabled for the {@code previous} options (QueryDialog.refreshSymmetryReduction). */
    private static boolean symmetryDisabled(SetQueriesCommand.Options previous, Ctx c) {
        ReductionOption engine = previous.reduction();
        boolean approximation = previous.more().overApproximationEnabled() || previous.more().underApproximationEnabled();
        return engine == ReductionOption.VerifyDTAPN || engine == ReductionOption.VerifyPN
            || NewQuery.symmetryForcedOff(engine, previous.trace(), approximation);
    }

    private static void adjustUntimed(TAPNQuery s, Ctx c) {
        boolean game = c.lens.isGame();
        boolean colored = c.lens.isColored();
        s.setReductionOption(ReductionOption.VerifyPN);
        // refreshTraceOptions
        boolean traceAllowed = c.reachability || c.ltl() || c.hyper();
        if (!game && !traceAllowed) s.setTraceOption(TraceOption.NONE);
        if (s.getTraceOption() == TraceOption.FASTEST) s.setTraceOption(!game && traceAllowed ? TraceOption.SOME : TraceOption.NONE);
        // refreshTraceRefinement, refreshTarjan, refreshExplicitSearch, refreshColoredReduction, updateSiphonTrap
        if (!c.tarSupported(s)) s.setUseTarOption(false);
        if (c.hyper()) s.setUseTarjan(false);
        boolean explicit = colored && !game && c.canUseExplicitSearch() && s.useExplicitSearch();
        s.setUseExplicitSearch(explicit);
        if (explicit) s.setTraceInOriginalNet(true);
        if (s.getTraceOption() == TraceOption.SOME || game) s.setUseColoredReduction(false);
        if (!c.ctl() || game) s.setUseSiphontrap(false);
        if (game) s.setUseReduction(false);
        // updateSearchStrategies and getSearchOption
        boolean heuristic = !game && !c.hyper();
        boolean bfs = !c.ltl() && !c.hyper();
        boolean random = !c.hyper() && !(c.ltl() && !s.isTarjan() && s.getTraceOption() == TraceOption.SOME);
        SearchOption search = s.getSearchOption() == null ? SearchOption.RANDOM : s.getSearchOption();
        boolean enabled = switch (search) {
            case HEURISTIC, RANDOMHEURISTIC -> heuristic;
            case BFS -> bfs;
            case DFS -> true;
            default -> random;
        };
        boolean heuristicSelected = enabled ? search == SearchOption.HEURISTIC || search == SearchOption.RANDOMHEURISTIC : heuristic;
        if (heuristicSelected) {
            s.setSearchOption(!game && c.reachability && !explicit ? SearchOption.RANDOMHEURISTIC : SearchOption.HEURISTIC);
        } else if (!enabled) {
            s.setSearchOption(SearchOption.DFS);
        } else if (search != SearchOption.BFS && search != SearchOption.DFS) {
            s.setSearchOption(SearchOption.RANDOM);
        }
    }
}
