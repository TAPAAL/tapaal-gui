package net.tapaal.mcp.tools.reading;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.ConstantStore;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.translations.ReductionOption;
import net.tapaal.gui.petrinet.model.ModelViolation;
import net.tapaal.gui.petrinet.verification.EngineFeature;
import net.tapaal.gui.petrinet.verification.EngineSupportOptions;
import pipe.gui.Constants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** getGuide: TAPAAL's guides for agents, read from the resources; it needs no net. */
class GuideToolTest {
    /** getGuide of a catalog whose workspace has no net open (every workspace call fails). */
    private static Tool tool() {
        return ToolCatalog.build(new Workspace() {
            @Override
            public net.tapaal.mcp.model.NetDocument selected() throws ToolException {
                throw new ToolException(ReadingTools.NO_NET);
            }

            @Override
            public net.tapaal.mcp.model.IdSource ids(net.tapaal.mcp.model.NetDocument doc) {
                throw new AssertionError("getGuide reads no net");
            }

            @Override
            public EditorContext context() throws ToolException {
                throw new ToolException(ReadingTools.NO_NET);
            }
        }).get("getGuide");
    }

    private static String call(Map<String, Object> args) throws Exception {
        return tool().handler().call(args).text();
    }

    private static String layout() throws Exception {
        return call(Map.of("topic", "layout"));
    }

    @Test
    void withoutATopicItListsTheTopicsAndNeedsNoNet() throws Exception {
        Tool tool = tool();
        assertEquals("reading", tool.group());
        assertEquals(ThreadMark.ENGINE, tool.mark(), "it does not need the event thread");
        assertFalse(ToolCatalog.NEED_THE_NET_SHOWN.contains("getGuide"));
        String topics = String.join(", ", GuideTool.TOPICS.keySet().stream().map(t -> "\"" + t + "\"").toList());
        assertTrue(tool.inputSchemaJson().contains("\"enum\": [" + topics + "]"), tool.inputSchemaJson());
        String list = call(Map.of());
        assertTrue(list.startsWith("TAPAAL's guides (getGuide topic=<topic>):\n"), list);
        GuideTool.TOPICS.forEach((topic, about) -> assertTrue(list.contains("- " + topic + ": " + about + "\n"), list));
        assertTrue(GuideTool.TOPICS.containsKey("layout") && GuideTool.TOPICS.containsKey("time") && GuideTool.TOPICS.containsKey("queries")
            && GuideTool.TOPICS.containsKey("colors"));
    }

    @Test
    void everyTopicHasItsGuide() throws Exception {
        for (String topic : GuideTool.TOPICS.keySet()) {
            String text = call(Map.of("topic", topic));
            assertTrue(text.startsWith("# ") && text.strip().length() > 2, topic + " is a markdown guide with a title");
        }
    }

    @Test
    void theGuidesNumbersAreTapaals() throws Exception {
        String text = flat(layout());
        int size = Constants.PLACE_TRANSITION_HEIGHT;
        assertNear(text, "place or transition is", size);
        assertNear(text, "centre", size / 2);
        assertNear(text, "grid", size / 2); // Grid starts at half an element
        assertTrue(text.contains("(" + Constants.DEFAULT_OFFSET_X + ", " + Constants.DEFAULT_OFFSET_Y + ")"), "name label offset");
        assertNear(text, "between columns", layoutConstant("LAYER_GAP"));
        assertNear(text, "rows", layoutConstant("ROW_GAP"));
        assertNear(text, "margin", layoutConstant("MARGIN"));
        assertNear(text, "apart", layoutConstant("MIN_DISTANCE"));
        assertNear(text, "angle", 45);
        assertTrue(angleRefusal(30).contains("multiple of 45"), "editNet turns transitions in steps of 45");
        assertEquals("", angleRefusal(45), "45 is a step");
        assertEquals(15, layoutConstant("GRID"));
        assertNear(text, "between a name label and its element", layoutConstant("LABEL_GAP"));
        assertNear(text, "touches", constant("net.tapaal.mcp.edit.LayoutWarnings", "LABEL_TOUCH"));
        assertNear(text, "at most about", layoutConstant("MAX_LABEL_GAP"));
        assertNear(text, "never over", constant("net.tapaal.mcp.edit.LayoutWarnings", "LABEL_FAR"));
        assertNear(text, "beside its arc", layoutConstant("ARC_LABEL_CLEARANCE"));
        assertNear(text, "a label on the right a gap", layoutConstant("RIGHT_LABEL_GAP"));
        assertNear(text, "from its arc", constant("net.tapaal.mcp.edit.LayoutWarnings", "ARC_LABEL_FAR"));
        var touch = Class.forName("net.tapaal.mcp.edit.LayoutWarnings").getDeclaredField("ARC_LABEL_TOUCH");
        touch.setAccessible(true);
        assertTrue(text.contains("never touching it (its text closer than " + touch.getDouble(null) + " pixels"), "arc label touch");
    }

    /** {@code text} with every run of white space (line breaks and indents included) as one space. */
    private static String flat(String text) {
        return text.replaceAll("\\s+", " ");
    }

    /** Asserts that {@code number} is said within a sentence of {@code keyword}, so that the guide may be reworded. */
    private static void assertNear(String flat, String keyword, int number) {
        String k = java.util.regex.Pattern.quote(keyword);
        String n = "(?<![0-9.])" + number + "(?![0-9])";
        var near = java.util.regex.Pattern.compile("(?i)" + k + "[^.]{0,120}?" + n + "|" + n + "[^.]{0,120}?" + k);
        assertTrue(near.matcher(flat).find(), number + " near \"" + keyword + "\"");
    }

    /** editNet's refusal of turning a transition to {@code angle}, or "" when it is taken. */
    @SuppressWarnings("unchecked")
    private static String angleRefusal(int angle) throws Exception {
        pipe.gui.petrinet.PetriNetTab tab = net.tapaal.mcp.edit.TestTabs.load("intro-example.tapn");
        Map<String, Object> args = (Map<String, Object>) net.tapaal.mcp.json.Json.parse(
            "{\"operations\": [{\"op\": \"update\", \"target\": \"T0\", \"angle\": " + angle + "}]}");
        return net.tapaal.mcp.edit.TestTabs.onEdt(() -> {
            try {
                var result = ToolCatalog.build(net.tapaal.mcp.edit.TestTabs.workspace(tab)).get("editNet").handler().call(args);
                return result.isError() ? result.text() : "";
            } catch (ToolException refused) {
                return refused.getMessage();
            }
        });
    }

    /** A constant of improveLayout's layered layout. */
    private static int layoutConstant(String name) throws Exception {
        return constant("net.tapaal.mcp.edit.LayeredLayout", name);
    }

    /** An int constant of the class {@code className}. */
    private static int constant(String className, String name) throws Exception {
        var field = Class.forName(className).getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    /** Every interval and invariant written in the time guide's code spans, parsed by TAPAAL's own parsers. */
    @Test
    void theTimeGuidesIntervalsAndInvariantsParse() throws Exception {
        String text = call(Map.of("topic", "time"));
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        var intervalLike = java.util.regex.Pattern.compile("[\\[(][^,\\[\\]()]*,[^,\\[\\]()]*[\\])]");
        var invariantLike = java.util.regex.Pattern.compile("(<=|<)\\s*\\w+");
        List<String> intervals = new java.util.ArrayList<>(), invariants = new java.util.ArrayList<>();
        while (span.find()) {
            String code = span.group(1).strip();
            if (intervalLike.matcher(code).matches()) intervals.add(code);
            else if (invariantLike.matcher(code).matches()) invariants.add(code);
        }
        assertTrue(intervals.size() >= 5 && invariants.size() >= 3, "the guide gives examples: " + intervals + " " + invariants);
        // the names in the examples are constants, all with the same value, so [a,b] and [d,d] are not empty
        ConstantStore constants = new ConstantStore();
        var word = java.util.regex.Pattern.compile("[A-Za-z_]\\w*").matcher(String.join(" ", intervals) + " " + String.join(" ", invariants));
        while (word.find()) {
            if (!word.group().equals("inf") && !constants.containsConstantByName(word.group())) constants.add(new Constant(word.group(), 5));
        }
        for (String interval : intervals) {
            try {
                assertNotNull(TimeInterval.parse(interval, constants), interval);
            } catch (RuntimeException e) {
                throw new AssertionError("TAPAAL does not take the interval " + interval + ": " + e.getMessage(), e);
            }
        }
        for (String invariant : invariants) {
            try {
                assertNotNull(TimeInvariant.parse(invariant, constants), invariant);
            } catch (RuntimeException e) {
                throw new AssertionError("TAPAAL does not take the invariant " + invariant + ": " + e.getMessage(), e);
            }
        }
    }

    /** The time guide's rules on syntax, urgency and engines, as TAPAAL has them. */
    @Test
    void theTimeGuidesRulesAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "time")));
        ConstantStore none = new ConstantStore();
        // the default interval, and inf only as an open upper bound
        assertTrue(text.contains("`" + TimeInterval.ZERO_INF + "`"), "the default interval");
        assertThrows(RuntimeException.class, () -> TimeInterval.parse("[0,inf]", none));
        assertThrows(RuntimeException.class, () -> TimeInterval.parse("(5,5]", none), "an empty interval");
        // no strict invariant at 0 and no closed one at inf: TAPAAL's parser gives no invariant for them
        assertEquals(null, TimeInvariant.parse("< 0", none));
        assertEquals(null, TimeInvariant.parse("<= inf", none));
        // the problem TAPAAL reports for an urgent transition with a timed incoming arc, as editNet's answers give it
        String urgent = ModelViolation.UrgentTransitionNeedsUntimedPreset.getErrorMessage().replace("\u221e", "inf");
        assertTrue(text.contains(urgent), urgent);
        // the engines and what each does not take
        String discrete = ReductionOption.VerifyDTAPN.name().toLowerCase(java.util.Locale.ROOT);
        String continuous = ReductionOption.VerifyTAPN.name().toLowerCase(java.util.Locale.ROOT);
        assertTrue(text.contains(discrete) && text.contains(continuous), "the engines' names");
        var dtapn = EngineSupportOptions.fromReductionOption(ReductionOption.VerifyDTAPN);
        var tapn = EngineSupportOptions.fromReductionOption(ReductionOption.VerifyTAPN);
        assertFalse(dtapn.supports(EngineFeature.STRICT_NETS), "verifydtapn takes no strict bounds");
        assertTrue(tapn.supports(EngineFeature.STRICT_NETS));
        for (EngineFeature feature : List.of(EngineFeature.WEIGHTS, EngineFeature.URGENT_TRANSITIONS, EngineFeature.EG_OR_AF,
                EngineFeature.FASTEST_TRACE, EngineFeature.DEADLOCK_NET_DEGREE_2_EXP, EngineFeature.DEADLOCK_EG_OR_AF,
                EngineFeature.DEADLOCK_WITH_INHIB, EngineFeature.DEADLOCK_NET_DEGREE_GREATER_THAN_2)) {
            assertTrue(dtapn.supports(feature), "verifydtapn takes " + feature);
            assertFalse(tapn.supports(feature), "verifytapn does not take " + feature);
        }
    }

    /**
     * Every query and proposition written in the queries guide's code spans, parsed by TAPAAL's own query parsers; the
     * examples marked "Wrong:" are refused by all of them (or, in HyperLTL, by TAPAAL's check of the quantifiers).
     */
    @Test
    void theQueriesGuidesExamplesParse() throws Exception {
        String text = flat(call(Map.of("topic", "queries")));
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        var hyper = java.util.regex.Pattern.compile("[AE] T\\d+ \\(.*");
        var query = java.util.regex.Pattern.compile("(EF|AG|EG|AF|EX|AX|[AEFG]) .+");
        var proposition = java.util.regex.Pattern.compile(".*\\w\\)? (<=|>=|!=|==|<|>|=) \\w.*");
        List<String> right = new java.util.ArrayList<>(), wrong = new java.util.ArrayList<>(), props = new java.util.ArrayList<>();
        int hyperCount = 0;
        while (span.find()) {
            String code = span.group(1).strip();
            boolean isWrong = text.substring(Math.max(0, span.start() - 8), span.start()).contains("Wrong:");
            if (hyper.matcher(code).matches() || query.matcher(code).matches()) {
                if (hyper.matcher(code).matches()) hyperCount++;
                (isWrong ? wrong : right).add(code);
            } else if (proposition.matcher(code).matches()) {
                props.add(code);
            }
        }
        assertTrue(right.size() >= 20 && wrong.size() >= 2 && props.size() >= 4 && hyperCount >= 3,
            "the guide gives examples: " + right + " " + wrong + " " + props);
        for (String q : right) assertTrue(acceptedBy(q) != null, "no TAPAAL parser takes the guide's query " + q);
        for (String q : wrong) assertEquals(null, acceptedBy(q), "TAPAAL takes the guide's wrong example " + q);
        for (String p : props) {
            assertTrue(acceptedBy("EF " + (p.startsWith("!") || p.startsWith("not") ? p : "(" + p + ")")) != null,
                "no TAPAAL parser takes the guide's proposition " + p);
        }
    }

    /** The parser that takes {@code query} ("ctl", "timed", "ltl", "hyper", "smc"), HyperLTL with TAPAAL's quantifier check, or null. */
    private static String acceptedBy(String query) {
        if (query.matches("[AE] T\\d+ \\(.*")) {
            try {
                var parsed = dk.aau.cs.TCTL.HyperLTLParsing.TAPAALHyperLTLQueryParser.parse(query);
                return new dk.aau.cs.TCTL.visitors.HyperLTLTraceNameVisitor().getTraceContext(parsed).getResult() ? "hyper" : null;
            } catch (Throwable e) {
                return null;
            }
        }
        Map<String, java.util.concurrent.Callable<Object>> parsers = new java.util.LinkedHashMap<>();
        parsers.put("ctl", () -> dk.aau.cs.TCTL.CTLParsing.TAPAALCTLQueryParser.parse(query));
        parsers.put("timed", () -> dk.aau.cs.TCTL.Parsing.TAPAALQueryParser.parse(query));
        parsers.put("ltl", () -> dk.aau.cs.TCTL.LTLParsing.TAPAALLTLQueryParser.parse(query));
        parsers.put("smc", () -> dk.aau.cs.TCTL.SMCParsing.TAPAALSMCQueryParser.parse(query));
        for (var parser : parsers.entrySet()) {
            try {
                if (parser.getValue().call() != null) return parser.getKey();
            } catch (Throwable refused) {
                // the next parser
            }
        }
        return null;
    }

    /** The queries guide's rules on syntax, engines, traces and extra tokens, as TAPAAL has them. */
    @Test
    void theQueriesGuidesRulesAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "queries")));
        // no implication in any query kind
        assertEquals(null, acceptedBy("EF (Sender.Buf >= 1 -> Sender.Ack = 1)"));
        assertEquals(null, acceptedBy("A G (Sender.Buf >= 1 -> F Sender.Ack = 1)"));
        assertEquals(null, acceptedBy("A T1 (A T2 (G (T1.Sender.Buf = 1 -> T2.Sender.Buf = 1)))"));
        // a negation needs parentheses in CTL and timed queries
        assertThrows(Throwable.class, () -> dk.aau.cs.TCTL.CTLParsing.TAPAALCTLQueryParser.parse("EF !deadlock"));
        assertThrows(Throwable.class, () -> dk.aau.cs.TCTL.Parsing.TAPAALQueryParser.parse("EF !deadlock"));
        // LTL reads deadlock as a transition's name
        assertFalse(new dk.aau.cs.TCTL.visitors.HasDeadlockVisitor().hasDeadLock(
            dk.aau.cs.TCTL.LTLParsing.TAPAALLTLQueryParser.parse("A G !(deadlock)")));
        // HyperLTL: A and E do not alternate
        var mixed = new dk.aau.cs.TCTL.visitors.HyperLTLTraceNameVisitor().getTraceContext(
            dk.aau.cs.TCTL.HyperLTLParsing.TAPAALHyperLTLQueryParser.parse("A T1 (E T2 (G (T1.Low.Out = T2.Low.Out)))"));
        assertTrue(!mixed.getResult() && mixed.hasAlternatingQuantifiers());
        // engines: verifypn for untimed nets and untimed games, verifydtapn for SMC and timed games, verifytapn neither
        String pn = ReductionOption.VerifyPN.name().toLowerCase(java.util.Locale.ROOT);
        String dtapn = ReductionOption.VerifyDTAPN.name().toLowerCase(java.util.Locale.ROOT);
        assertTrue(text.contains("| untimed | CTL (default), LTL, HyperLTL: `category` in `editQueries` | " + pn + ", the only one |"));
        assertTrue(text.contains("| stochastic | SMC: `F` or `G` and a proposition | " + dtapn + ", the only one |"));
        assertTrue(text.contains("| game, timed | `AG` and `AF`, no nesting | " + dtapn + " |"));
        var verifypn = EngineSupportOptions.fromReductionOption(ReductionOption.VerifyPN);
        var verifydtapn = EngineSupportOptions.fromReductionOption(ReductionOption.VerifyDTAPN);
        var verifytapn = EngineSupportOptions.fromReductionOption(ReductionOption.VerifyTAPN);
        assertTrue(verifypn.supports(EngineFeature.GAMES) && verifydtapn.supports(EngineFeature.GAMES) && !verifytapn.supports(EngineFeature.GAMES));
        assertTrue(verifydtapn.supports(EngineFeature.SMC) && !verifytapn.supports(EngineFeature.SMC) && !verifypn.supports(EngineFeature.SMC));
        assertFalse(verifytapn.supports(EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET), "verifytapn gives traces on the unfolded net");
        assertTrue(verifypn.supports(EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET) && verifydtapn.supports(EngineFeature.UNFOLDED_TRACE_IN_ORIGINAL_NET));
        // a new query's extra tokens
        assertNear(text, "A new query gets", constant("net.tapaal.mcp.edit.NewQuery", "DEFAULT_CAPACITY"));
        // which queries offer a trace, as getQueryOptions shows it
        String reason = "only for EF and AG queries without nested quantifiers, and LTL queries";
        assertTrue(text.contains("(\"" + reason + "\")"), "the guide quotes the reason");
        pipe.gui.petrinet.PetriNetTab untimed = net.tapaal.mcp.edit.TestTabs.load("two-phase-locking.tapn");
        String added = callOn(untimed, "editQueries", "{\"operations\": ["
            + "{\"op\": \"add\", \"as\": \"ef\", \"text\": \"EF comp1.haveA = 1\"}, "
            + "{\"op\": \"add\", \"as\": \"nested\", \"text\": \"AG (EF comp1.haveA = 1)\"}, "
            + "{\"op\": \"add\", \"as\": \"until\", \"text\": \"E (comp1.haveA = 0 U comp1.haveA = 1)\"}, "
            + "{\"op\": \"add\", \"as\": \"ltl\", \"category\": \"LTL\", \"text\": \"E (comp1.haveA = 0 U comp1.haveA = 1)\"}, "
            + "{\"op\": \"add\", \"as\": \"hyper\", \"category\": \"HyperLTL\", \"text\": \"A T1 (A T2 (G (T1.comp1.haveA = T2.comp1.haveA)))\"}]}");
        var ids = java.util.regex.Pattern.compile("Added query (q\\d+) ").matcher(added);
        List<String> uids = new java.util.ArrayList<>();
        while (ids.find()) uids.add(ids.group(1));
        assertEquals(5, uids.size(), added);
        assertTrue(options(untimed, uids.get(0)).contains("trace: none (none | some)"), "EF offers a trace");
        assertTrue(options(untimed, uids.get(1)).contains("trace: none (fixed: " + reason + ")"), "nested CTL gives none");
        assertTrue(options(untimed, uids.get(2)).contains("trace: none (fixed: " + reason + ")"), "CTL until gives none");
        assertTrue(options(untimed, uids.get(3)).contains("trace: none (none | some)"), "LTL until offers a trace");
        assertTrue(options(untimed, uids.get(4)).contains("trace: none (none | some)"), "HyperLTL offers a trace");
        assertTrue(options(untimed, uids.get(4)).contains("search: dfs (fixed: HyperLTL queries use depth first search)"));
        assertTrue(options(untimed, uids.get(0)).contains("capacity: 4 "), "a new query's extra tokens");
        // a timed EG query offers a trace too
        pipe.gui.petrinet.PetriNetTab timed = net.tapaal.mcp.edit.TestTabs.load("producer-consumer.tapn");
        String eg = options(timed, "Avoid Garbage");
        assertTrue(eg.matches("(?s).*\\ntrace: \\w+ \\(none \\| some.*"), eg);
    }

    /** A timed colored net with the guide's declarations (and Id, i from its patterns), a component Network and its places. */
    private static pipe.gui.petrinet.PetriNetTab colorsNet() throws Exception {
        pipe.gui.petrinet.PetriNetTab tab = net.tapaal.mcp.edit.TestTabs.load("cpn-packet.tapn");
        callOn(tab, "editNet", "{\"operations\": ["
            + "{\"op\": \"addColorType\", \"name\": \"Col\", \"colors\": [\"red\", \"green\", \"blue\"]},"
            + "{\"op\": \"addColorType\", \"name\": \"Num\", \"range\": [1, 4]},"
            + "{\"op\": \"addColorType\", \"name\": \"Pair\", \"product\": [\"Col\", \"Num\"]},"
            + "{\"op\": \"addColorType\", \"name\": \"Id\", \"range\": [1, 5]},"
            + "{\"op\": \"addVariable\", \"name\": \"x\", \"type\": \"Col\"},"
            + "{\"op\": \"addVariable\", \"name\": \"y\", \"type\": \"Col\"},"
            + "{\"op\": \"addVariable\", \"name\": \"n\", \"type\": \"Num\"},"
            + "{\"op\": \"addVariable\", \"name\": \"i\", \"type\": \"Id\"},"
            + "{\"op\": \"addComponent\", \"name\": \"Network\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Network\", \"name\": \"Queue\", \"type\": \"Col\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Network\", \"name\": \"Store\", \"type\": \"Pair\"},"
            + "{\"op\": \"addPlace\", \"component\": \"Network\", \"name\": \"Count\", \"type\": \"Num\"},"
            + "{\"op\": \"addTransition\", \"component\": \"Network\", \"name\": \"Step\"}]}");
        return tab;
    }

    /** Whether {@code text} parses as an arc expression (or "in -> out" of a transport arc) for one of the net's color types. */
    private static boolean parsesAsExpression(String text, dk.aau.cs.model.tapn.TimedArcPetriNetNetwork network) {
        for (dk.aau.cs.model.CPN.ColorType type : network.colorTypes()) {
            try {
                if (text.contains("->")) {
                    String[] sides = text.split("->");
                    dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser.parseNumberOfExpression(sides[0].strip(), type, network);
                    dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser.parseNumberOfExpression(sides[1].strip(), type, network);
                } else {
                    dk.aau.cs.model.CPN.ArcExpressionParser.ArcExpressionParser.parse(text.replaceAll("@\\d+", ""), type, network);
                }
                return true;
            } catch (Throwable refused) {
                // the next type
            }
        }
        return false;
    }

    private static boolean guardIsValid(String text, dk.aau.cs.model.tapn.TimedArcPetriNetNetwork network) {
        try {
            dk.aau.cs.model.CPN.GuardExpressionParser.GuardExpressionParser.parse(text, network).validateAndInferColorType();
            return true;
        } catch (Throwable refused) {
            return false;
        }
    }

    @Test
    void theColorsGuidesExamplesParse() throws Exception {
        String text = flat(call(Map.of("topic", "colors")));
        pipe.gui.petrinet.PetriNetTab tab = colorsNet();
        var network = tab.network();
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        var quoted = java.util.regex.Pattern.compile("\"([^\"]*'[^\"]*)\"");
        var guard = java.util.regex.Pattern.compile("(not|!)?\\(?[a-z][\\w+]* ?(==|!=|<=|>=|=|<|>) ?[\\w(].*");
        List<String> expressions = new java.util.ArrayList<>(), guards = new java.util.ArrayList<>(), wrong = new java.util.ArrayList<>();
        while (span.find()) {
            String code = span.group(1).strip();
            boolean isWrong = text.substring(Math.max(0, span.start() - 8), span.start()).contains("Wrong:")
                || text.substring(span.end(), Math.min(text.length(), span.end() + 12)).contains("is refused");
            if (code.contains("...") || code.contains("number'") || code.endsWith("'") || code.startsWith("EF ")) continue;
            List<String> candidates = new java.util.ArrayList<>();
            var inner = quoted.matcher(code);
            while (inner.find()) candidates.add(inner.group(1));
            if (candidates.isEmpty() && !code.contains(":")) candidates.add(code);
            for (String c : candidates) {
                if (c.contains("'")) (isWrong ? wrong : expressions).add(c);
                else if (guard.matcher(c).matches()) (isWrong ? wrong : guards).add(c);
                else if (isWrong) wrong.add(c);
            }
        }
        assertTrue(expressions.size() >= 25 && guards.size() >= 8 && wrong.size() >= 3, "the guide gives examples: " + expressions + " " + guards + " " + wrong);
        for (String e : expressions) assertTrue(parsesAsExpression(e, network), "no color type takes the guide's expression " + e);
        for (String g : guards) assertTrue(guardIsValid(g, network), "TAPAAL refuses the guide's guard " + g);
        for (String w : wrong) {
            if (w.contains("'")) continue; // a wrong use of a valid expression (an inhibitor arc's 3'red), checked by the rules test
            assertFalse(guardIsValid(w, network) || parsesAsExpression(w, network), "TAPAAL takes the guide's wrong example " + w);
        }
        // its queries, and its markings with ages
        callOn(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"text\": \"EF Network.Queue.red >= 2\"}, "
            + "{\"op\": \"add\", \"text\": \"EF Network.Store.(red, 3) >= 1\"}, {\"op\": \"add\", \"text\": \"EF Network.Queue >= 2\"}]}");
        assertTrue(text.contains("`EF Network.Queue.red >= 2`, `EF Network.Store.(red, 3) >= 1`") && text.contains("`EF Network.Queue >= 2`"));
        callOn(tab, "editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Queue\", \"marking\": \"1'red@2 + 2'red + 1'blue\"}, "
            + "{\"op\": \"update\", \"target\": \"Store\", \"marking\": \"1'(red, Num.all)\"}, {\"op\": \"update\", \"target\": \"Count\", \"marking\": \"3'2\"}]}");
    }

    /** The colors guide's rules, as editNet has them. */
    @Test
    void theColorsGuidesRulesAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "colors")));
        pipe.gui.petrinet.PetriNetTab tab = colorsNet();
        // no weight on other arcs, a bare variable is no expression
        assertTrue(refusal(tab, "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Queue\", \"to\": \"Step\", \"weight\": 2}")
            .contains(net.tapaal.mcp.edit.EditNet.COLORED_WEIGHT));
        assertTrue(text.contains("so `editNet` refuses `weight` on input, output and transport arcs"));
        assertTrue(refusal(tab, "{\"op\": \"addArc\", \"kind\": \"input\", \"from\": \"Queue\", \"to\": \"Step\", \"expression\": \"x\"}")
            .contains("is not valid for place Queue"));
        // an inhibitor arc's 2'red is weight 2 and color red; an arc without an expression gets the first color
        String added = callOn(tab, "editNet", "{\"operations\": [{\"op\": \"addArc\", \"kind\": \"inhibitor\", \"from\": \"Queue\", "
            + "\"to\": \"Step\", \"expression\": \"2'red\"}, {\"op\": \"addArc\", \"kind\": \"output\", \"from\": \"Step\", \"to\": \"Count\"}]}");
        assertTrue(added.contains("weight 2 expression 2'red"), added);
        assertTrue(text.contains("`expression: \"2'red\"`: the transition is blocked while the place has 2 or more red tokens. `editNet` keeps this as weight 2"));
        assertTrue(callOn(tab, "getComponent", "{\"component\": \"Network\"}").contains("Step -> Count  expr 1'1"));
        assertTrue(text.contains("An arc added without one gets `1'` and the first color of the place's type"));
        // a variable cannot take a color's name, nor range over a product
        assertTrue(refusal(tab, "{\"op\": \"addVariable\", \"name\": \"red\", \"type\": \"Col\"}").contains("already the name of a color"));
        assertTrue(text.contains("`addVariable` refuses the variable `red`"));
        assertTrue(refusal(tab, "{\"op\": \"addVariable\", \"name\": \"p\", \"type\": \"Pair\"}").contains("product"));
        assertTrue(text.contains("It cannot range over a product"));
        // ranges may overlap
        callOn(tab, "editNet", "{\"operations\": [{\"op\": \"addColorType\", \"name\": \"High\", \"range\": [3, 6]}]}");
        // ++ and -- wrap around (the engines step in the declared order)
        var num = tab.network().getColorTypeByName("Num");
        assertEquals("1", num.successorTo(num.getColorByName("4"), 1).getColorName());
        assertTrue(text.contains("`1--` is 4 in `Num`"));
    }

    /** The refusal of one editNet operation on {@code tab}. */
    @SuppressWarnings("unchecked")
    private static String refusal(pipe.gui.petrinet.PetriNetTab tab, String operation) throws Exception {
        Map<String, Object> args = (Map<String, Object>) net.tapaal.mcp.json.Json.parse("{\"operations\": [" + operation + "]}");
        return net.tapaal.mcp.edit.TestTabs.onEdt(() -> {
            var result = ToolCatalog.build(net.tapaal.mcp.edit.TestTabs.workspace(tab)).get("editNet").handler().call(args);
            assertTrue(result.isError(), result.text());
            return result.text();
        });
    }

    private static String options(pipe.gui.petrinet.PetriNetTab tab, String query) throws Exception {
        return callOn(tab, "getQueryOptions", "{\"query\": \"" + query + "\"}");
    }

    /** The answer of the tool {@code name} on {@code tab}; fails when it is an error. */
    @SuppressWarnings("unchecked")
    private static String callOn(pipe.gui.petrinet.PetriNetTab tab, String name, String json) throws Exception {
        Map<String, Object> args = (Map<String, Object>) net.tapaal.mcp.json.Json.parse(json);
        return net.tapaal.mcp.edit.TestTabs.onEdt(() -> {
            var result = ToolCatalog.build(net.tapaal.mcp.edit.TestTabs.workspace(tab)).get(name).handler().call(args);
            assertFalse(result.isError(), result.text());
            return result.text();
        });
    }

    /** The workflows guide's queries parse, and the tools, topics, example nets and messages it quotes are TAPAAL's. */
    @Test
    void theWorkflowsGuidesToolsTopicsExamplesAndMessagesAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "workflows")));
        var tools = ToolCatalog.build().all().stream().map(Tool::name).collect(java.util.stream.Collectors.toSet());
        var examples = java.util.Arrays.stream(new java.io.File("src/main/resources/Example nets").list())
            .map(f -> f.replace(".tapn", "")).collect(java.util.stream.Collectors.toSet());
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        int nets = 0;
        while (span.find()) {
            String code = span.group(1).strip();
            if (code.matches("(EF|AG|EG|AF) .*")) assertTrue(acceptedBy(code) != null, "no TAPAAL parser takes " + code);
            else if (code.matches("[a-z]+[A-Z][A-Za-z]*") && !List.of("extraTokens", "minimumDuration", "maximumDuration",
                "strongSoundness", "runId").contains(code)) assertTrue(tools.contains(code), "not a tool: " + code);
            else if (code.matches("[a-z]+(-[a-z]+)+")) { assertTrue(examples.contains(code), "not an example net: " + code); nets++; }
        }
        assertTrue(nets >= 5, "the guide names the workflow example nets");
        var topic = java.util.regex.Pattern.compile("topic=(\\w+)").matcher(text);
        while (topic.find()) assertTrue(GuideTool.TOPICS.containsKey(topic.group(1)), topic.group(1));
        // the reasons the guide quotes are TAPAAL's own words (WorkflowDialog)
        for (String reason : List.of(net.tapaal.gui.petrinet.dialog.WorkflowDialog.RESULT_ERROR_NONFINAL_REACHED,
                net.tapaal.gui.petrinet.dialog.WorkflowDialog.RESULT_ERROR_DEADLOCK,
                net.tapaal.gui.petrinet.dialog.WorkflowDialog.RESULT_ERROR_NO_TRACE_TO_FINAL,
                net.tapaal.gui.petrinet.dialog.WorkflowDialog.RESULT_ERROR_CYCLE,
                net.tapaal.gui.petrinet.dialog.WorkflowDialog.RESULT_ERROR_TIME)) {
            assertTrue(text.contains("\"" + reason + "\""), "the guide quotes " + reason);
        }
        // the shapes WorkflowGuideEngineTest checks with verifydtapn
        assertTrue(text.contains("the sequence is strongly sound with a minimum of 3 and a maximum of 9"), text);
        assertTrue(text.contains("**Resources (a clerk, a machine) cannot be in the initial marking.**"), text);
    }

    /** The stochastic guide's queries, tools, topics, example nets and numbers are TAPAAL's. */
    @Test
    void theStochasticGuidesQueriesToolsTopicsExamplesAndNumbersAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "stochastic")));
        var keysField = net.tapaal.mcp.edit.QueryOptionsTools.class.getDeclaredField("ALL_KEYS");
        keysField.setAccessible(true);
        @SuppressWarnings("unchecked") List<String> optionKeys = (List<String>) keysField.get(null);
        var tools = ToolCatalog.build().all().stream().map(Tool::name).collect(java.util.stream.Collectors.toSet());
        var examples = java.util.Arrays.stream(new java.io.File("src/main/resources/Example nets").list())
            .map(f -> f.replace(".tapn", "")).collect(java.util.stream.Collectors.toSet());
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        List<String> queries = new java.util.ArrayList<>();
        java.util.Set<String> named = new java.util.TreeSet<>(), nets = new java.util.TreeSet<>();
        while (span.find()) {
            String code = span.group(1).strip();
            if (code.matches("[FG] \\w+\\.\\w+ .*")) queries.add(code);
            else if (code.matches("[a-z]+[A-Z][A-Za-z]*") && !List.of("addTransition", "addConstant", "notSatisfied").contains(code)) {
                assertTrue(tools.contains(code), "the guide names a tool TAPAAL does not have: " + code);
                named.add(code);
            } else if (code.matches("[a-z]+(-[a-z]+)+")) {
                assertTrue(examples.contains(code), "the guide names an example net TAPAAL does not ship: " + code);
                nets.add(code);
            } else if (code.startsWith("smc.")) {
                assertTrue(optionKeys.contains(code), "not a query option: " + code);
            }
        }
        assertTrue(queries.size() >= 3, "the guide gives SMC queries: " + queries);
        for (String q : queries) assertEquals("smc", acceptedBy(q), "the SMC parser takes " + q);
        assertTrue(named.containsAll(List.of("newNet", "convertNet", "editNet", "editQueries", "setQueryOptions", "verifyQueries",
            "getTrace", "startSimulation")), named.toString());
        assertTrue(nets.containsAll(List.of("stochastic-consumer-producer", "fair-coin-from-unfair", "euler-number")), nets.toString());
        assertTrue(text.contains("`fireflies`") && examples.contains("fireflies"), "fireflies, a name without a hyphen");
        var topic = java.util.regex.Pattern.compile("topic=(\\w+)").matcher(text);
        while (topic.find()) assertTrue(GuideTool.TOPICS.containsKey(topic.group(1)), topic.group(1));
        // TAPAAL's defaults for a new SMC query and a new transition
        var smc = dk.aau.cs.verification.SMCSettings.Default();
        assertTrue(text.contains("an estimate with precision " + trim(smc.estimationIntervalWidth) + " and confidence "
            + trim(smc.confidence) + ", a time bound of " + smc.timeBound + " and no step bound"), text);
        assertEquals(Integer.MAX_VALUE, smc.stepBound);
        assertEquals(1.0, ((dk.aau.cs.model.tapn.SMCConstantDistribution) dk.aau.cs.model.tapn.SMCDistribution.defaultDistribution()).value);
        assertTrue(text.contains("**A new transition has the distribution constant 1**"), text);
        assertEquals(0.0, ((dk.aau.cs.model.tapn.SMCConstantDistribution) dk.aau.cs.model.tapn.SMCDistribution.urgent()).value);
        // the number of runs: ln(2 / (1 - confidence)) / (2 * precision^2), rounded up as verifydtapn does (738 and 18,445)
        assertEquals(738, (int) Math.ceil(Math.log(2 / (1 - 0.95)) / (2 * 0.05 * 0.05)));
        assertEquals(18445, (int) Math.ceil(Math.log(2 / (1 - 0.95)) / (2 * 0.01 * 0.01)));
        assertTrue(text.contains("738 for precision 0.05 and confidence 0.95, 18,445 for precision 0.01"), text);
        // the example nets' weights
        String coin = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/main/resources/Example nets/fair-coin-from-unfair.tapn")));
        assertTrue(coin.contains("<constant name=\"headprob\" value=\"7\"/>") && coin.contains("<constant name=\"tailprob\" value=\"3\"/>"));
        assertTrue(text.contains("`headprob` = 7 and `tailprob` = 3"), text);
        // the run rules StochasticGuideEngineTest checks with verifydtapn
        for (String rule : List.of("**A transition samples its delay when it becomes enabled**", "**Enabled transitions race:**",
                "**A transition that is disabled forgets its delay**", "**A transition fires one at a time.**",
                "**Weights only break ties:**", "**Invariants do not make a transition fire.**")) {
            assertTrue(text.contains(rule), rule);
        }
    }

    /** The games guide's queries parse, the tools, topics and example nets it names exist, and its rules are TAPAAL's. */
    @Test
    void theGamesGuidesQueriesToolsTopicsAndExamplesAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "games")));
        var tools = ToolCatalog.build().all().stream().map(Tool::name).collect(java.util.stream.Collectors.toSet());
        var examples = java.util.Arrays.stream(new java.io.File("src/main/resources/Example nets").list())
            .map(f -> f.replace(".tapn", "")).collect(java.util.stream.Collectors.toSet());
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        var query = java.util.regex.Pattern.compile("(AG|AF) .*(<=|>=|=|deadlock).*");
        List<String> queries = new java.util.ArrayList<>();
        java.util.Set<String> named = new java.util.TreeSet<>(), nets = new java.util.TreeSet<>();
        while (span.find()) {
            String code = span.group(1).strip();
            if (query.matcher(code).matches()) queries.add(code);
            else if (examples.contains(code)) nets.add(code);
            else if (code.matches("[a-z]+[A-Z][A-Za-z]*") && !List.of("addTransition").contains(code)) {
                assertTrue(tools.contains(code), "the guide names a tool TAPAAL does not have: " + code);
                named.add(code);
            } else if (code.matches("[a-z]+(-[a-z]+)+")) {
                fail("the guide names an example net TAPAAL does not ship: " + code);
            }
        }
        assertTrue(queries.size() >= 3, "the guide gives game queries: " + queries);
        for (String q : queries) assertEquals("ctl", acceptedBy(q), "TAPAAL's parser takes " + q);
        assertTrue(named.containsAll(List.of("newNet", "convertNet", "editNet", "getModel", "editQueries", "getQueryOptions",
            "startSimulation", "openNet", "unfoldNet")), named.toString());
        assertEquals(java.util.Set.of("game-harddisk", "untimedGame"), nets);
        var topic = java.util.regex.Pattern.compile("topic=(\\w+)").matcher(text);
        while (topic.find()) assertTrue(GuideTool.TOPICS.containsKey(topic.group(1)), topic.group(1));
        // the example games' queries and constant, as the guide quotes them
        String disk = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/main/resources/Example nets/game-harddisk.tapn")));
        assertTrue(disk.contains("name=\"Never Fail\"") && disk.contains("query=\"AG stream_requests.Fail &lt;= 0\"")
            && disk.contains("<constant name=\"D\" value=\"17\"/>") && disk.contains("set to 16 or lower"));
        assertTrue(text.contains("`Never Fail`, `AG stream_requests.Fail <= 0`, is satisfied for `D` = 17 and not for `D` = 16"), text);
        String switches = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/main/resources/Example nets/untimedGame.tapn")));
        assertTrue(switches.contains("name=\"Is p4 visited\"")
            && switches.contains("query=\"AG (!(deadlock) or injection_components.p4_visited &gt;= 1)\""));
        // TAPAAL's own words for games
        assertTrue(text.contains("(\"games are verified without a trace\")"), text);
        assertTrue(text.contains("every transition is controllable at first") && text.contains("`getModel` marks it `uncontrollable`"), text);
        // the rules GameGuideEngineTest checks with verifydtapn and verifypn
        for (String rule : List.of("**The environment may move first at any moment.**",
                "**The environment must move only when the controller can do nothing.**",
                "**The controller must move when it can and time cannot pass.**",
                "**An environment that can fire again and again without time passing keeps the controller from ever moving.**",
                "**A game that stops satisfies `AG` and loses `AF`.**")) {
            assertTrue(text.contains(rule), rule);
        }
    }

    private static String trim(float f) {
        return new java.math.BigDecimal(Float.toString(f)).stripTrailingZeros().toPlainString();
    }

    /** The modelling guide's queries parse, the tools, topics and example nets it names exist. */
    @Test
    void theModellingGuidesQueriesToolsTopicsAndExamplesAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "modelling")));
        var tools = ToolCatalog.build().all().stream().map(Tool::name).collect(java.util.stream.Collectors.toSet());
        var examples = java.util.Arrays.stream(new java.io.File("src/main/resources/Example nets").list())
            .map(f -> f.replace(".tapn", "")).collect(java.util.stream.Collectors.toSet());
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        var query = java.util.regex.Pattern.compile("(EF|AG|EG|AF|[AE] [FG]) .*(<=|>=|=|deadlock).*");
        List<String> queries = new java.util.ArrayList<>();
        java.util.Set<String> named = new java.util.TreeSet<>(), nets = new java.util.TreeSet<>();
        while (span.find()) {
            String code = span.group(1).strip();
            if (query.matcher(code).matches()) queries.add(code);
            else if (code.matches("[a-z]+[A-Z][A-Za-z]*") && !List.of("sharedName", "addPlace", "addTransition").contains(code)) {
                assertTrue(tools.contains(code), "the guide names a tool TAPAAL does not have: " + code);
                named.add(code);
            } else if (code.matches("[a-z]+(-[a-z]+)+")) {
                assertTrue(examples.contains(code), "the guide names an example net TAPAAL does not ship: " + code);
                nets.add(code);
            }
        }
        assertTrue(queries.size() >= 6, "the guide gives queries: " + queries);
        for (String q : queries) assertTrue(acceptedBy(q) != null, "no TAPAAL parser takes the guide's query " + q);
        assertTrue(named.containsAll(List.of("convertNet", "newNet", "editNet", "mergeComponents", "checkSyntax", "randomSteps", "askUser")), named.toString());
        assertTrue(nets.size() >= 3, "the guide points to example nets: " + nets);
        var topic = java.util.regex.Pattern.compile("topic=(\\w+)").matcher(text);
        while (topic.find()) assertTrue(GuideTool.TOPICS.containsKey(topic.group(1)), topic.group(1));
        // the blocks ModellingPatternsEngineTest checks with verifypn
        assertTrue(text.contains("`AG Mutex.CS_A + Mutex.CS_B <= 1`") && text.contains("`AG Buffer.Items <= 3`"), text);
        assertTrue(text.contains("A **shared transition** fires in every active component it appears in at the same moment"), text);
        // "will happen again" is LTL with a trace, "can" is CTL without: ModellingPatternsEngineTest's starvation trace
        assertTrue(text.contains("\"It will happen again\" is LTL, not CTL: `A G F Shop.Working1 = 1`"), text);
        assertTrue(text.contains("Read `getGuide topic=queries` before you write the queries"), text);
        for (String op : List.of("F", "G", "X", "U", "A", "E")) {
            assertEquals(null, acceptedBy("A G F " + op + ".P = 1"), "an LTL query cannot name a component " + op);
            assertTrue(text.contains("`" + op + "`"), "the guide warns about the name " + op);
        }
    }

    /** The debugging guide's queries parse, the tools it names exist, and the topics it points to are TAPAAL's. */
    @Test
    void theDebuggingGuidesQueriesToolsAndTopicsAreTapaals() throws Exception {
        String text = flat(call(Map.of("topic", "debugging")));
        var tools = ToolCatalog.build().all().stream().map(Tool::name).collect(java.util.stream.Collectors.toSet());
        var span = java.util.regex.Pattern.compile("`([^`]+)`").matcher(text);
        var query = java.util.regex.Pattern.compile("(EF|AG|EG|AF|[AE] [FG]) .*(<=|>=|=|deadlock).*|EF \\w+\\.\\w+");
        List<String> queries = new java.util.ArrayList<>();
        java.util.Set<String> named = new java.util.TreeSet<>();
        while (span.find()) {
            String code = span.group(1).strip();
            if (query.matcher(code).matches()) {
                queries.add(code);
            } else if (code.matches("[a-z]+[A-Z][A-Za-z]*") && !code.equals("tokenChoice")) { // tokenChoice: startSimulation's
                assertTrue(tools.contains(code), "the guide names a tool TAPAAL does not have: " + code);
                named.add(code);
            }
        }
        assertTrue(queries.size() >= 8, "the guide gives queries: " + queries);
        for (String q : queries) assertTrue(acceptedBy(q) != null, "no TAPAAL parser takes the guide's query " + q);
        for (String t : List.of("getContext", "checkSyntax", "getTrace", "setQueryOptions", "checkBoundedness", "startSimulation",
                "fire", "getSimulationState", "stopSimulation", "stopVerification", "highlight", "setView", "askUser")) {
            assertTrue(named.contains(t) || text.contains("`" + t + "`"), "the guide names " + t);
        }
        var topic = java.util.regex.Pattern.compile("topic=(\\w+)").matcher(text);
        int topics = 0;
        while (topic.find()) {
            assertTrue(GuideTool.TOPICS.containsKey(topic.group(1)), "the guide points to a topic that is not there: " + topic.group(1));
            topics++;
        }
        assertTrue(topics >= 4, "the guide points to the other guides");
        // the deadlock examples: a time-lock and a dead token, as TimedDeadlockEngineTest checks with verifydtapn
        assertTrue(text.contains("no transition can fire now **or after any delay**"), text);
        assertTrue(text.contains("invariant `<= 3` whose only output arc has the interval `[5,10]`"), text);
        assertTrue(text.contains("An invariant on the place (here `<= 10`)"), text);
        // from trials: confirm a cause before reporting it, several fixes go in askUser, vacuous safety
        assertTrue(text.contains("**Confirm a cause before you report it**, with a query or the simulator"), text);
        assertTrue(text.contains("When there is more than one fix, offer them with `askUser`"), text);
        assertTrue(text.contains("A safety property may hold only because the situation it guards never happens"), text);
        // checks of verifyQueries leave the net alone (CheckQueriesEngineTest)
        assertTrue(text.contains("Check with `checks` of `verifyQueries`"), text);
        assertTrue(text.contains("nothing is added to the user's net"), text);
    }

    @Test
    void anUnknownTopicListsTheTopics() {
        ToolException e = assertThrows(ToolException.class, () -> call(Map.of("topic", "colours")));
        assertEquals("There is no guide \"colours\". The topics are: " + String.join(", ", GuideTool.TOPICS.keySet()) + ".", e.getMessage());
    }

    @Test
    void theInstructionsPointToTheGuidesAndKeepTheSplitRule() {
        String instructions = ToolCatalog.instructions();
        assertTrue(instructions.length() <= ToolCatalog.MAX_INSTRUCTIONS,
            "Claude Code drops what comes after about 4,000 characters: " + instructions.length());
        // the guides come early, well within what every client keeps
        assertTrue(instructions.indexOf(GuideTool.WHEN_TO_READ) >= 0 && instructions.indexOf(GuideTool.WHEN_TO_READ) < 600, instructions);
        for (String topic : GuideTool.TOPICS.keySet()) assertTrue(GuideTool.WHEN_TO_READ.contains("topic=" + topic), topic);
        assertTrue(GuideTool.WHEN_TO_READ.contains("topic=debugging first, before any other tool, when the user asks why something "
            + "happens or does not happen in the net, what is wrong with it, or what a net, a result or a trace means"));
        assertTrue(instructions.contains("Split a net too large for one screen, or made of logically different parts"));
        assertTrue(instructions.contains("connected by shared places and/or shared transitions (share)"));
    }
}
