package net.tapaal.mcp.explain;

import net.tapaal.mcp.acp.ChatModel.Choice;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** askUser: checks its arguments and hands the question to the chat conversation that called it. */
class AskUserTest {
    private record Asked(String key, String question, List<Choice> choices, boolean multiSelect, boolean other) {
    }

    private final List<Asked> asked = new ArrayList<>();
    private final AskUser.Chat previous = AskUser.chat;

    @AfterEach
    void restore() {
        AskUser.chat = previous;
    }

    /** The chat panel stand-in: knows only the conversation "conv1". */
    private void fakeChat() {
        AskUser.chat = (key, question, choices, multiSelect, other) -> {
            if (!"conv1".equals(key)) return false;
            asked.add(new Asked(key, question, choices, multiSelect, other));
            return true;
        };
    }

    /** Calls askUser as the server does (arguments validated against its schema), in the conversation {@code key}. */
    @SuppressWarnings("unchecked")
    private static ToolResult call(String key, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build().get("askUser");
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(tool.inputSchemaJson()), args));
        return key == null ? tool.handler().call(args) : OnEdt.inConversation(key, () -> tool.handler().call(args));
    }

    private static final String TWO = "{\"question\": \"Which layout?\", \"choices\": [{\"label\": \"Left to right\", "
        + "\"description\": \"The flow goes right\"}, {\"label\": \"Top down\"}]}";

    @Test
    void aChatConversationsQuestionIsShownAndTheAgentIsToldToEndItsTurn() throws Exception {
        fakeChat();
        ToolResult result = call("conv1", TWO);
        assertFalse(result.isError(), result.text());
        assertEquals(AskUser.ASKED, result.text());
        assertEquals(List.of(new Asked("conv1", "Which layout?",
            List.of(new Choice("Left to right", "The flow goes right"), new Choice("Top down", "")), false, true)), asked);

        call("conv1", "{\"question\": \" Pick \", \"choices\": [{\"label\": \"a\"}, {\"label\": \"b\"}], \"multiSelect\": true, \"other\": false}");
        assertEquals(new Asked("conv1", "Pick", List.of(new Choice("a", ""), new Choice("b", "")), true, false), asked.get(1));
    }

    @Test
    void anAgentWithoutTheChatPanelIsToldToAskInText() throws Exception {
        fakeChat();
        ToolException none = assertThrows(ToolException.class, () -> call(null, TWO));
        assertEquals(AskUser.NO_PANEL, none.getMessage());
        ToolException unknown = assertThrows(ToolException.class, () -> call("other-key", TWO));
        assertEquals(AskUser.NO_PANEL, unknown.getMessage());
        assertTrue(asked.isEmpty());
    }

    @Test
    void badQuestionsAreRefusedBeforeAnythingIsShown() throws Exception {
        fakeChat();
        String sameLabels = "{\"question\": \"Q\", \"choices\": [{\"label\": \"Yes\"}, {\"label\": \"yes \"}]}";
        assertEquals("Two choices are labelled \"yes\"; give each choice its own label.",
            assertThrows(ToolException.class, () -> call("conv1", sameLabels)).getMessage());
        String longLabel = "{\"question\": \"Q\", \"choices\": [{\"label\": \"" + "x".repeat(AskUser.MAX_LABEL + 1) + "\"}, {\"label\": \"b\"}]}";
        assertTrue(assertThrows(ToolException.class, () -> call("conv1", longLabel)).getMessage().contains("put the rest in description"));
        String empty = "{\"question\": \"  \", \"choices\": [{\"label\": \"a\"}, {\"label\": \"b\"}]}";
        assertEquals("`question` is empty; write the question.", assertThrows(ToolException.class, () -> call("conv1", empty)).getMessage());
        String longQuestion = "{\"question\": \"" + "q".repeat(AskUser.MAX_QUESTION + 1) + "\", \"choices\": [{\"label\": \"a\"}, {\"label\": \"b\"}]}";
        assertThrows(ToolException.class, () -> call("conv1", longQuestion));
        assertTrue(asked.isEmpty());

        // the schema itself: at least two and at most six choices
        Tool tool = ToolCatalog.build().get("askUser");
        @SuppressWarnings("unchecked")
        Map<String, Object> schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertFalse(JsonSchema.validateArguments(schema, Map.of("question", "Q", "choices", List.of(Map.of("label", "a")))).isEmpty());
        List<Object> seven = new ArrayList<>();
        for (int i = 0; i < 7; i++) seven.add(Map.of("label", "c" + i));
        assertFalse(JsonSchema.validateArguments(schema, Map.of("question", "Q", "choices", seven)).isEmpty());
    }

    @Test
    void itRunsWhileTAPAALShowsADialogAndIsInTheInstructions() {
        assertTrue(ToolCatalog.READS_ONLY.contains("askUser"), "it changes neither the net nor the window");
        assertTrue(ToolCatalog.instructions().contains("askUser"));
        assertTrue(ToolCatalog.instructions().contains("end your turn without writing any text"));
        assertTrue(AskUser.ASKED.contains("end your turn without writing any text"));
        assertFalse(AskUser.ASKED.contains("\\"), "no escaped quotes in what the agent reads: " + AskUser.ASKED);
    }
}
