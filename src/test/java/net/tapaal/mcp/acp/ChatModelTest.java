package net.tapaal.mcp.acp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The transcript built from session updates. */
class ChatModelTest {
    private static Map<String, Object> chunk(String kind, String messageId, String text) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("sessionUpdate", kind);
        if (messageId != null) u.put("messageId", messageId);
        u.put("content", Map.of("type", "text", "text", text));
        return u;
    }

    private static List<String> texts(ChatModel model) {
        List<String> texts = new ArrayList<>();
        for (ChatModel.Item i : model.items()) texts.add(i.getClass().getSimpleName() + ":" + model.text(i));
        return texts;
    }

    @Test
    void fencesAroundAToolsOutputAreDropped() {
        assertEquals("a\nb", ChatModel.unfenced("```\na\nb\n```"));
        assertEquals("a", ChatModel.unfenced("```text\na\n```\n"));
        assertEquals("``` a ```", ChatModel.unfenced("``` a ```"), "one line: kept");
        assertEquals("plain", ChatModel.unfenced("plain"));
    }

    @Test
    void theConversationAsTextToCopy() {
        ChatModel model = new ChatModel();
        model.setAgentName("Claude Agent");
        model.setRedactor(text -> text.replace("secret", "••••"));
        model.addUserMessage("highlight the place CS");
        model.apply(chunk("agent_thought_chunk", "m1", "thinking, not copied"));
        model.apply(Map.of("sessionUpdate", "tool_call", "toolCallId", "c1", "title", "tapaal: highlight", "status", "completed"));
        model.apply(Map.of("sessionUpdate", "tool_call", "toolCallId", "c2", "title", "tapaal: setView", "status", "failed",
            "content", List.of(Map.of("type", "content", "content", Map.of("type", "text", "text", "```\nGive zoom or fit,\nnot both.\n```")))));
        model.apply(chunk("agent_message_chunk", "m2", "I highlighted CS (p8).\n\n| a | b |"));
        model.addNote(ChatModel.Note.Level.REFUSED, "Refused: Write secret.txt", null);
        assertEquals("You:\nhighlight the place CS\n\n  [✓ tapaal: highlight]\n  [✗ tapaal: setView]\n      Give zoom or fit,\n      not both.\n\n"
            + "Claude Agent:\nI highlighted CS (p8).\n\n| a | b |\n\n(TAPAAL) Refused: Write ••••.txt\n", model.asText());
    }

    @Test
    void aQuestionIsOpenUntilAnsweredAndCopiedWithItsChoicesAndAnswer() {
        ChatModel model = new ChatModel();
        model.setRedactor(text -> text.replace("secret", "••••"));
        ChatModel.Question q = model.addQuestion("Which secret layout?",
            List.of(new ChatModel.Choice("Left to right", "flow goes right"), new ChatModel.Choice("Top down", "")), false, true);
        assertEquals(List.of(q), model.openQuestions());
        assertEquals("Question:Which •••• layout?", texts(model).get(0));
        assertEquals("(Question) Which •••• layout?\n  - Left to right\n  - Top down\n", model.asText());
        int version = q.version();
        model.answered(q, "Top down");
        assertTrue(q.version() > version, "the card is drawn again");
        assertEquals("Top down", q.answer());
        assertTrue(model.openQuestions().isEmpty());
        assertEquals("(Question) Which •••• layout?\n  - Left to right\n  - Top down\nAnswer: Top down\n", model.asText());
        model.sent(List.of(q), null);
        assertTrue(q.sent());
        assertEquals("(Question) Which •••• layout?\n  - Left to right\n  - Top down\n\nYou:\nTop down\n", model.asText(),
            "once sent, the answer is the user's message");
        model.clear();
        ChatModel.Question closed = model.addQuestion("Again?", List.of(new ChatModel.Choice("Y", ""), new ChatModel.Choice("N", "")), false, false);
        model.closed(closed, "Not answered: the agent ended.");
        assertFalse(closed.open());
        assertTrue(model.openQuestions().isEmpty());
        assertTrue(model.asText().endsWith("(Question) Again?\n  - Y\n  - N\n(Not answered: the agent ended.)\n"), model.asText());
        model.clear();
        assertTrue(model.items().isEmpty());
    }

    @Test
    void chunksJoinUntilTheMessageIdOrTheKindChanges() {
        ChatModel model = new ChatModel();
        int[] changes = {0};
        model.addListener(() -> changes[0]++);
        model.apply(chunk("agent_message_chunk", null, "a"));
        model.apply(chunk("agent_message_chunk", null, "b"));
        model.apply(chunk("agent_message_chunk", "m1", "c"));
        model.apply(chunk("agent_message_chunk", "m1", "d"));
        model.apply(chunk("agent_message_chunk", "m2", "e"));
        model.apply(chunk("agent_thought_chunk", "m2", "think"));
        model.apply(chunk("agent_message_chunk", "m2", "f"));
        assertEquals(List.of("AgentMessage:ab", "AgentMessage:cd", "AgentMessage:e", "Thought:think", "AgentMessage:f"), texts(model));
        assertEquals(7, changes[0]);
    }

    @Test
    void theUsersOwnMessageIsNeverExtendedByTheAgent() {
        ChatModel model = new ChatModel();
        model.addUserMessage("hi");
        model.apply(chunk("user_message_chunk", null, "replayed"));
        model.apply(chunk("user_message_chunk", null, " too"));
        assertEquals(List.of("UserMessage:hi", "UserMessage:replayed too"), texts(model));
    }

    @Test
    void toolCallUpdatesMergeIntoTheirCall() {
        ChatModel model = new ChatModel();
        model.apply(Map.of("sessionUpdate", "tool_call", "toolCallId", "t1", "title", "Run checks", "kind", "execute", "status", "pending"));
        ChatModel.ToolCall call = model.toolCall("t1");
        int version = call.version();
        model.apply(Map.of("sessionUpdate", "tool_call_update", "toolCallId", "t1", "status", "in_progress"));
        assertEquals("in_progress", call.status());
        assertEquals("Run checks", model.text(call), "fields not in the update are kept");
        assertEquals("execute", call.kind());
        assertTrue(call.version() > version);
        model.apply(Map.of("sessionUpdate", "tool_call_update", "toolCallId", "t1",
            "content", List.of(Map.of("type", "content", "content", Map.of("type", "text", "text", "one")))));
        model.apply(Map.of("sessionUpdate", "tool_call_update", "toolCallId", "t1", "status", "failed",
            "content", List.of(Map.of("type", "content", "content", Map.of("type", "text", "text", "two")),
                Map.of("type", "diff", "path", "/a.txt", "oldText", "x", "newText", "y"),
                Map.of("type", "terminal", "terminalId", "term-1"))));
        assertEquals("two\n\nChange to /a.txt:\ny\n\n(output in terminal term-1)", model.detail(call), "content replaces");
        assertEquals("failed", call.status());
        // an update for an unknown call starts it
        model.apply(Map.of("sessionUpdate", "tool_call_update", "toolCallId", "t2", "title", "Late"));
        assertEquals(2, model.items().size());
        assertSame(call, model.items().get(0));
        assertEquals("Late", model.text(model.toolCall("t2")));
        model.clear();
        assertEquals(null, model.toolCall("t1"), "a new conversation forgets the calls");
    }

    @Test
    void thePlanIsReplacedAndUnknownUpdatesAreIgnored() {
        ChatModel model = new ChatModel();
        model.apply(Map.of("sessionUpdate", "plan", "entries", List.of(Map.of("content", "a", "priority", "high", "status", "pending"))));
        model.apply(Map.of("sessionUpdate", "plan", "entries", List.of(
            Map.of("content", "b", "priority", "low", "status", "completed"),
            Map.of("content", "c", "priority", "low", "status", "pending"))));
        assertEquals(List.of(new ChatModel.PlanEntry("b", "low", "completed"), new ChatModel.PlanEntry("c", "low", "pending")), model.plan());
        assertFalse(model.apply(Map.of("sessionUpdate", "available_commands_update", "availableCommands", List.of())));
        assertFalse(model.apply(Map.of("sessionUpdate", "brand_new_kind")));
        assertFalse(model.apply(Map.of("noKind", 1)));
        assertFalse(model.apply(null));
        assertTrue(model.items().isEmpty());
        model.clear();
        assertTrue(model.plan().isEmpty());
    }

    @Test
    void contentBlocksOtherThanTextAreNamed() {
        assertEquals("[notes.md]", ChatModel.contentText(Map.of("type", "resource_link", "uri", "file:///notes.md", "name", "notes.md")));
        assertEquals("[image]", ChatModel.contentText(Map.of("type", "image", "data", "...", "mimeType", "image/png")));
        assertEquals("body", ChatModel.contentText(Map.of("type", "resource", "resource", Map.of("uri", "x", "text", "body"))));
        assertEquals("", ChatModel.contentText("not a block"));
    }

    @Test
    void secretsAreMaskedInEverythingRead() {
        ChatModel model = new ChatModel();
        model.setRedactor(t -> t.replace("s3cret", "••"));
        model.apply(chunk("agent_message_chunk", null, "the token is s3"));
        model.apply(chunk("agent_message_chunk", null, "cret"));
        model.addNote(ChatModel.Note.Level.ERROR, "failed with s3cret", "stderr s3cret");
        model.apply(Map.of("sessionUpdate", "plan", "entries", List.of(Map.of("content", "use s3cret", "status", "pending"))));
        assertEquals("the token is ••", model.text(model.items().get(0)), "also when split across chunks");
        assertEquals("failed with ••", model.text(model.items().get(1)));
        assertEquals("stderr ••", model.detail(model.items().get(1)));
        assertEquals("use ••", model.text(model.plan().get(0)));
        // what the agent names itself, its options and login methods
        model.setAgentName("agent s3cret");
        assertEquals("agent ••", model.agentName());
        assertEquals("Allow ••", model.redact("Allow s3cret"));
        model.apply(chunk("agent_message_chunk", "m9", "hi"));
        assertTrue(model.asText().contains("agent ••:\nhi"), model.asText());
        assertFalse(model.asText().contains("s3cret"), model.asText());
    }

    @Test
    void permissionsAreOpenUntilAnswered() {
        ChatModel model = new ChatModel();
        ChatModel.Permission p = model.addPermission(1, "t1", "Fetch", "fetch", List.of(new ChatModel.Option("o", "Allow", "allow_once")));
        assertEquals(List.of(p), model.openPermissions());
        model.answered(p, "Allow");
        assertTrue(model.openPermissions().isEmpty());
        assertEquals("Allow", p.answer());
    }
}
