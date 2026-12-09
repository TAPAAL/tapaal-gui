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
        assertTrue(GuideTool.TOPICS.containsKey("layout") && GuideTool.TOPICS.containsKey("time"));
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

    @Test
    void anUnknownTopicListsTheTopics() {
        ToolException e = assertThrows(ToolException.class, () -> call(Map.of("topic", "colours")));
        assertEquals("There is no guide \"colours\". The topics are: " + String.join(", ", GuideTool.TOPICS.keySet()) + ".", e.getMessage());
    }

    @Test
    void theInstructionsPointToTheGuideAndKeepTheSplitRule() {
        String instructions = ToolCatalog.instructions();
        assertTrue(instructions.contains("Before you build a net or change its layout, read getGuide topic=layout."), instructions);
        assertTrue(instructions.contains("Before you model timing (ages, intervals, invariants, urgency), read getGuide topic=time."), instructions);
        assertTrue(instructions.contains("Split a net that is too large for one screen, or made of logically different parts"));
        assertTrue(instructions.contains("connected by shared places and/or shared transitions (share)"));
    }
}
