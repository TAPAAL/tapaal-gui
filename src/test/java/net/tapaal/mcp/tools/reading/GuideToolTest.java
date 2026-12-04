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
        assertTrue(tool.inputSchemaJson().contains("\"enum\": [\"layout\"]"), tool.inputSchemaJson());
        String list = call(Map.of());
        assertTrue(list.startsWith("TAPAAL's guides (getGuide topic=<topic>):\n- layout: how to draw a net in TAPAAL"), list);
    }

    @Test
    void everyTopicHasItsGuide() throws Exception {
        for (String topic : GuideTool.TOPICS.keySet()) {
            String text = call(Map.of("topic", topic));
            assertTrue(text.startsWith("# "), topic + " is a markdown guide with a title");
        }
    }

    @Test
    void layoutIsTheResourceWithItsSectionsAndTheSplitRule() throws Exception {
        String text = layout();
        try (var in = GuideToolTest.class.getClassLoader().getResourceAsStream("net/tapaal/mcp/guides/layout.md")) {
            assertEquals(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), text, "the file as it is");
        }
        assertFalse(text.contains("\r"), "LF line endings");
        // the plan's sections, by number, whatever their wording
        List<String> headings = text.lines().filter(l -> l.startsWith("## ")).toList();
        for (int n = 1; n <= 11; n++) {
            String number = "## " + n + ". ";
            assertTrue(headings.stream().anyMatch(h -> h.startsWith(number)), "section " + n + " in " + headings);
        }
        assertTrue(headings.stream().anyMatch(h -> h.toLowerCase(java.util.Locale.ROOT).contains("split")), "the split rule: " + headings);
        String flat = flat(text);
        assertTrue(flat.contains("shared place") && flat.contains("shared transition"), "split into components joined by shared elements");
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
        assertEquals(15, layoutConstant("GRID"));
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

    /** A constant of improveLayout's layered layout. */
    private static int layoutConstant(String name) throws Exception {
        var field = Class.forName("net.tapaal.mcp.edit.LayeredLayout").getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    @Test
    void anUnknownTopicListsTheTopics() {
        ToolException e = assertThrows(ToolException.class, () -> call(Map.of("topic", "colours")));
        assertEquals("There is no guide \"colours\". The topics are: layout.", e.getMessage());
    }

    @Test
    void theInstructionsPointToTheGuideAndKeepTheSplitRule() {
        String instructions = ToolCatalog.instructions();
        assertTrue(instructions.contains("Before you build a net or change its layout, read getGuide topic=layout."), instructions);
        assertTrue(instructions.contains("Split a net that is too large for one screen, or made of logically different parts"));
        assertTrue(instructions.contains("connected by shared places and/or shared transitions (share)"));
    }
}
