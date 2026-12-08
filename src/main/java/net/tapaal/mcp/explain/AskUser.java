package net.tapaal.mcp.explain;

import net.tapaal.mcp.acp.ChatModel.Choice;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * askUser: a question with choices as buttons in TAPAAL's chat panel. The tool answers at once; the user's choice
 * reaches the agent as the user's next message, so the agent ends its turn after asking. Only a conversation of the chat
 * panel can ask: an agent in a terminal or another client has no panel to show the buttons in, and asks in text.
 */
public final class AskUser {
    private AskUser() {}

    public static final int MIN_CHOICES = 2;
    public static final int MAX_CHOICES = 6;
    public static final int MAX_QUESTION = 500;
    public static final int MAX_LABEL = 60;
    public static final int MAX_DESCRIPTION = 200;

    /** What an agent with no chat panel is told. */
    public static final String NO_PANEL = "askUser works only in TAPAAL's chat panel, which shows the choices as buttons. "
        + "Ask the user in your answer instead, and list the choices.";

    /** The answer to a question asked: the agent ends its turn and waits for the user's next message. */
    public static final String ASKED = "The question is shown in TAPAAL's chat with its choices as buttons. Stop here: end "
        + "your turn without writing any text. The user already sees the question; text you write now appears below it and "
        + "only repeats it, or reads as a new question after the user has answered. The answer arrives as the user's next "
        + "message: Answer to \"<question>\": <answer>.";

    /** Shows a question in a chat conversation. */
    public interface Chat {
        /**
         * Shows the question in the conversation {@code key}.
         *
         * @return whether it was shown: false when {@code key} is no conversation of the chat panel
         */
        boolean ask(String key, String question, List<Choice> choices, boolean multiSelect, boolean other);
    }

    /** Set by the chat panel when it is first opened; until then no conversation exists to ask in. */
    public static Chat chat = (key, question, choices, multiSelect, other) -> false;

    public static Tool tool() {
        return new Tool("askUser", HighlightTools.GROUP,
            "Asks the user a question with " + MIN_CHOICES + " to " + MAX_CHOICES + " choices, shown as buttons in TAPAAL's chat "
                + "panel, when you need the user to decide before you go on (which of several ways to change the net, which "
                + "query to verify, ...). Prefer it to asking in text when the answer is one of a few choices. Put everything the "
                + "user needs to decide in the question itself, and do not announce or repeat the question in text, before or "
                + "after the call. The tool answers at once: then end your turn without writing any text, since the user's "
                + "answer comes as their next message: Answer to \"<question>\": <answer>. With multiSelect the user may pick several choices "
                + "(given as their labels in double quotes, comma-separated, like \"Red\", \"Blue, light\"); with other (default true) the user may also write an answer of their own. Ask one "
                + "question per call. Works only in TAPAAL's chat panel; elsewhere ask in text.",
            "{\"type\": \"object\", \"properties\": {"
                + "\"question\": {\"type\": \"string\", \"description\": \"The question, one or two sentences, at most "
                + MAX_QUESTION + " characters; name elements by their names, never by ids.\"}, "
                + "\"choices\": {\"type\": \"array\", \"minItems\": " + MIN_CHOICES + ", \"maxItems\": " + MAX_CHOICES + ", \"items\": "
                + "{\"type\": \"object\", \"properties\": {"
                + "\"label\": {\"type\": \"string\", \"description\": \"The button's text, a few words, at most " + MAX_LABEL + " characters.\"}, "
                + "\"description\": {\"type\": \"string\", \"description\": \"Optional: what the choice means, shown as the button's tooltip; at most "
                + MAX_DESCRIPTION + " characters.\"}}, "
                + "\"required\": [\"label\"], \"additionalProperties\": false}}, "
                + "\"multiSelect\": {\"type\": \"boolean\", \"default\": false, \"description\": \"Whether the user may pick several choices.\"}, "
                + "\"other\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Whether the user may also write an answer of their own.\"}}, "
                + "\"required\": [\"question\", \"choices\"], \"additionalProperties\": false}",
            ThreadMark.EDT,
            AskUser::call);
    }

    @SuppressWarnings("unchecked")
    private static ToolResult call(Map<String, Object> args) throws ToolException {
        if (!(args.get("question") instanceof String text) || !(args.get("choices") instanceof List<?> given)) {
            throw new ToolException("Give question and choices.");
        }
        String question = text.strip();
        if (question.isEmpty()) throw new ToolException("`question` is empty; write the question.");
        if (question.length() > MAX_QUESTION) {
            throw new ToolException("`question` has " + question.length() + " characters; keep it to at most " + MAX_QUESTION + ".");
        }
        List<Choice> choices = new ArrayList<>();
        Set<String> labels = new HashSet<>();
        for (Object o : given) {
            Map<String, Object> choice = (Map<String, Object>) o;
            String label = ((String) choice.get("label")).strip();
            String description = choice.get("description") instanceof String d ? d.strip() : "";
            if (label.isEmpty()) throw new ToolException("A choice has an empty label; give each choice a few words.");
            if (label.length() > MAX_LABEL) {
                throw new ToolException("The label \"" + label + "\" has " + label.length() + " characters; keep labels to at most "
                    + MAX_LABEL + " and put the rest in description.");
            }
            if (description.length() > MAX_DESCRIPTION) {
                throw new ToolException("The description of \"" + label + "\" has " + description.length()
                    + " characters; keep it to at most " + MAX_DESCRIPTION + ".");
            }
            if (!labels.add(label.toLowerCase(java.util.Locale.ROOT))) {
                throw new ToolException("Two choices are labelled \"" + label + "\"; give each choice its own label.");
            }
            choices.add(new Choice(label, description));
        }
        boolean multiSelect = Boolean.TRUE.equals(args.get("multiSelect"));
        boolean other = !Boolean.FALSE.equals(args.get("other"));
        String key = OnEdt.conversation();
        if (key == null || !chat.ask(key, question, choices, multiSelect, other)) throw new ToolException(NO_PANEL);
        return ToolResult.ok(ASKED);
    }
}
