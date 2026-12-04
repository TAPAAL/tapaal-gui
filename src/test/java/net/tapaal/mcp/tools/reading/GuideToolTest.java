package net.tapaal.mcp.tools.reading;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.Constants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        assertTrue(GuideTool.TOPICS.containsKey("layout"));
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

    @Test
    void anUnknownTopicListsTheTopics() {
        ToolException e = assertThrows(ToolException.class, () -> call(Map.of("topic", "colours")));
        assertEquals("There is no guide \"colours\". The topics are: " + String.join(", ", GuideTool.TOPICS.keySet()) + ".", e.getMessage());
    }

    @Test
    void theInstructionsPointToTheGuideAndKeepTheSplitRule() {
        String instructions = ToolCatalog.instructions();
        assertTrue(instructions.contains("Before you build a net or change its layout, read getGuide topic=layout."), instructions);
        assertTrue(instructions.contains("Split a net that is too large for one screen, or made of logically different parts"));
        assertTrue(instructions.contains("connected by shared places and/or shared transitions (share)"));
    }
}
