package net.tapaal.mcp.acp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

/**
 * The chat panel's transcript: the user's and the agent's messages, the agent's thoughts, its tool calls (by id),
 * permission requests and TAPAAL's notes, in order; the agent's plan; the agent's name and the conversation's state.
 * Built from Agent Client Protocol session updates ({@link #apply}). Not thread safe: use it on one thread (the EDT in
 * TAPAAL). Never saved. Every text read from it has the secrets masked ({@link #setRedactor}).
 */
public final class ChatModel {
    public enum State {
        STARTING("starting"), READY("ready"), WORKING("working"), STOPPED("stopped"), ERROR("error");

        private final String text;

        State(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** One entry of the transcript; {@link #version()} grows whenever it changes, so a view can redraw only it. */
    public abstract static class Item {
        private int version;

        public int version() {
            return version;
        }

        void touch() {
            version++;
        }
    }

    public static final class UserMessage extends Item {
        private final StringBuilder text = new StringBuilder();
        private final String messageId;
        /** The names of the files sent with it. */
        private final List<String> attachments;

        UserMessage(String messageId, String text) {
            this(messageId, text, List.of());
        }

        UserMessage(String messageId, String text, List<String> attachments) {
            this.messageId = messageId;
            this.text.append(text);
            this.attachments = List.copyOf(attachments);
        }

        public List<String> attachments() {
            return attachments;
        }
    }

    public static final class AgentMessage extends Item {
        private final StringBuilder text = new StringBuilder();
        private final String messageId;

        AgentMessage(String messageId) {
            this.messageId = messageId;
        }
    }

    public static final class Thought extends Item {
        private final StringBuilder text = new StringBuilder();
        private final String messageId;

        Thought(String messageId) {
            this.messageId = messageId;
        }
    }

    public static final class ToolCall extends Item {
        private final String id;
        private String title = "";
        private String kind = "other";
        private String status = "pending";
        private String content = "";

        ToolCall(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public String kind() {
            return kind;
        }

        /** pending, in_progress, completed or failed. */
        public String status() {
            return status;
        }
    }

    /** A note from TAPAAL itself: what it refused, an error, or a stop. */
    public static final class Note extends Item {
        public enum Level { INFO, REFUSED, WARNING, ERROR }

        private final Level level;
        private final String text;
        private final String detail;

        Note(Level level, String text, String detail) {
            this.level = level;
            this.text = text;
            this.detail = detail;
        }

        public Level level() {
            return level;
        }
    }

    /** One of the agent's options in a permission request. */
    public record Option(String id, String name, String kind) {
    }

    /** The agent asks to run a tool call; answered by the user with one of its options, or cancelled. */
    public static final class Permission extends Item {
        private final Object key;
        private final String toolCallId;
        private final String title;
        private final String kind;
        private final List<Option> options;
        private String answer;

        Permission(Object key, String toolCallId, String title, String kind, List<Option> options) {
            this.key = key;
            this.toolCallId = toolCallId;
            this.title = title;
            this.kind = kind;
            this.options = List.copyOf(options);
        }

        public Object key() {
            return key;
        }

        public String toolCallId() {
            return toolCallId;
        }

        public String kind() {
            return kind;
        }

        public List<Option> options() {
            return options;
        }

        /** The chosen option's name, "Cancelled", or null while it waits for the user. */
        public String answer() {
            return answer;
        }
    }

    /** One choice of a question: its label (the button) and an optional description (the button's tooltip). */
    public record Choice(String label, String description) {
    }

    /**
     * A question the agent asks with TAPAAL's askUser tool: its choices as buttons (with several to pick for
     * {@code multiSelect}), and a field to write another answer when {@code other}. The answer goes to the agent as the
     * user's next message.
     */
    public static final class Question extends Item {
        private final String question;
        private final List<Choice> choices;
        private final boolean multiSelect;
        private final boolean other;
        private String answer;
        private String note;
        private boolean sent;

        Question(String question, List<Choice> choices, boolean multiSelect, boolean other) {
            this.question = question;
            this.choices = List.copyOf(choices);
            this.multiSelect = multiSelect;
            this.other = other;
        }

        public List<Choice> choices() {
            return choices;
        }

        public boolean multiSelect() {
            return multiSelect;
        }

        public boolean other() {
            return other;
        }

        /** What the user answered, or null while the question waits for an answer. */
        public String answer() {
            return answer;
        }

        /**
         * Why the question can no longer be answered, or why its answer did not reach the agent ("Not answered: ...",
         * "Not sent: ..."); null otherwise. A question with a note is closed: it takes no answer.
         */
        public String note() {
            return note;
        }

        /** Whether the answer reached the agent: it then shows as the user's message, not on the card. */
        public boolean sent() {
            return sent;
        }

        /** Whether the question still takes an answer. */
        public boolean open() {
            return answer == null && note == null;
        }
    }

    /** How the agent lets the user log in. */
    public record AuthMethod(String id, String name, String description, boolean terminal) {
    }

    /** The agent needs the user to log in first. */
    public static final class AuthRequest extends Item {
        private final List<AuthMethod> methods;
        private boolean done;

        AuthRequest(List<AuthMethod> methods) {
            this.methods = List.copyOf(methods);
        }

        public List<AuthMethod> methods() {
            return methods;
        }

        public boolean done() {
            return done;
        }
    }

    /** An entry of the agent's plan. */
    public record PlanEntry(String content, String priority, String status) {
    }

    private final List<Item> items = new ArrayList<>();
    private final Map<String, ToolCall> toolCalls = new HashMap<>();
    private final LinkedHashSet<Permission> open = new LinkedHashSet<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private List<PlanEntry> plan = List.of();
    private State state = State.STOPPED;
    private String agentName = "";
    private UnaryOperator<String> redactor = UnaryOperator.identity();
    private int prompts;

    /** Called after every change. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    private void changed() {
        for (Runnable l : listeners) l.run();
    }

    /** Masks secrets in all text read from the model. */
    public void setRedactor(UnaryOperator<String> redactor) {
        this.redactor = redactor == null ? UnaryOperator.identity() : redactor;
        changed();
    }

    private String shown(CharSequence text) {
        return text == null ? null : redactor.apply(text.toString());
    }

    /** {@code text} (from the agent: an option's or a login method's name, say) with the secrets masked. */
    public String redact(String text) {
        return shown(text);
    }

    public List<Item> items() {
        return Collections.unmodifiableList(items);
    }

    public List<PlanEntry> plan() {
        return plan;
    }

    public State state() {
        return state;
    }

    public void setState(State state) {
        if (this.state == state) return;
        this.state = state;
        changed();
    }

    /** The agent's name as it tells it, with the secrets masked. */
    public String agentName() {
        return shown(agentName);
    }

    public void setAgentName(String name) {
        this.agentName = name == null ? "" : name;
        changed();
    }

    /** Empties the transcript and the plan, for a new conversation. */
    public void clear() {
        items.clear();
        toolCalls.clear();
        open.clear();
        plan = List.of();
        changed();
    }

    // Text of the items, secrets masked.

    /** The item's main text: a message's, a thought's, a tool call's title, a note's or a permission's title. */
    public String text(Item item) {
        if (item instanceof UserMessage m) {
            if (m.attachments.isEmpty()) return shown(m.text);
            String files = "Attached: " + String.join(", ", m.attachments);
            return shown(m.text.isEmpty() ? files : m.text + "\n\n" + files);
        }
        if (item instanceof AgentMessage m) return shown(m.text);
        if (item instanceof Thought t) return shown(t.text);
        if (item instanceof ToolCall c) return shown(c.title.isEmpty() ? "Tool call " + c.id : c.title);
        if (item instanceof Note n) return shown(n.text);
        if (item instanceof Permission p) return shown(p.title);
        if (item instanceof Question q) return shown(q.question);
        if (item instanceof AuthRequest) return "The agent asks you to log in.";
        return "";
    }

    /**
     * The conversation as plain text, to copy: each message under "You:" or the agent's name, one line per tool call
     * with its state (✓ done, ✗ failed, … running), TAPAAL's notes and the permission requests with their answers.
     * Thoughts and the contents of tool calls that did not fail are left out; a
     * failed one's content (why it failed) follows it, indented. The token never appears (the redactor applies).
     */
    public String asText() {
        StringBuilder out = new StringBuilder();
        String agent = agentName.isBlank() ? "Agent" : agentName();
        Item previous = null;
        for (Item item : items) {
            String text = text(item).strip();
            if (item instanceof UserMessage || item instanceof AgentMessage) {
                if (out.length() > 0) out.append('\n');
                out.append(item instanceof UserMessage ? "You" : agent).append(":\n").append(text).append('\n');
            } else if (item instanceof ToolCall c) {
                if (!(previous instanceof ToolCall) && out.length() > 0) out.append('\n');
                String mark = switch (c.status) {
                    case "completed" -> "✓";
                    case "failed" -> "✗";
                    case STOPPED -> "–";
                    default -> "…";
                };
                out.append("  [").append(mark).append(' ').append(text).append("]\n");
                if ("failed".equals(c.status)) {
                    // Why it failed (TAPAAL's refusal or error), indented under it; long ones cut.
                    String why = detail(c).strip();
                    if (why.length() > 2000) why = why.substring(0, 2000) + " …";
                    for (String line : why.split("\n")) {
                        if (!line.isBlank()) out.append("      ").append(line.strip()).append('\n');
                    }
                }
            } else if (item instanceof Permission p) {
                if (out.length() > 0) out.append('\n');
                out.append("(Permission) ").append(text).append(p.answer == null ? "" : ": " + shown(p.answer)).append('\n');
            } else if (item instanceof Question q) {
                if (out.length() > 0) out.append('\n');
                out.append("(Question) ").append(text);
                for (Choice c : q.choices) out.append("\n  - ").append(shown(c.label()));
                if (q.answer != null && !q.sent) out.append("\nAnswer: ").append(shown(q.answer));
                if (q.note != null) out.append("\n(").append(q.note).append(')');
                out.append('\n');
            } else if (item instanceof Note || item instanceof AuthRequest) {
                if (out.length() > 0) out.append('\n');
                out.append("(TAPAAL) ").append(text).append('\n');
            } else {
                continue; // thoughts
            }
            previous = item;
        }
        return out.toString();
    }

    /** {@code text} without the ``` fence lines some agents put around a tool's output (claude-agent-acp does). */
    static String unfenced(String text) {
        String t = text.strip();
        if (!t.startsWith("```") || !t.endsWith("```") || t.length() < 6) return text;
        int firstLine = t.indexOf('\n');
        int lastLine = t.lastIndexOf('\n');
        if (firstLine < 0 || lastLine <= firstLine) return text;
        return t.substring(firstLine + 1, lastLine);
    }

    /** The expandable part: a tool call's content, a note's detail (e.g. the agent's stderr); "" if none. */
    public String detail(Item item) {
        if (item instanceof ToolCall c) return shown(unfenced(c.content));
        if (item instanceof Note n) return n.detail == null ? "" : shown(n.detail);
        return "";
    }

    // Changes.

    public UserMessage addUserMessage(String text) {
        return addUserMessage(text, List.of());
    }

    /** The user's message, with the names of the files sent with it. */
    public UserMessage addUserMessage(String text, List<String> attachments) {
        // An id of its own, so that an agent's user_message_chunk never adds to it.
        UserMessage m = new UserMessage("tapaal-prompt-" + (++prompts), text, attachments);
        items.add(m);
        changed();
        return m;
    }

    public Note addNote(Note.Level level, String text, String detail) {
        Note n = new Note(level, text, detail);
        items.add(n);
        changed();
        return n;
    }

    public Permission addPermission(Object key, String toolCallId, String title, String kind, List<Option> options) {
        Permission p = new Permission(key, toolCallId, title, kind, options);
        items.add(p);
        open.add(p);
        changed();
        return p;
    }

    /** Records the answer to a permission request (shown on its card instead of the buttons). */
    public void answered(Permission p, String answer) {
        p.answer = answer;
        open.remove(p);
        p.touch();
        changed();
    }

    public Question addQuestion(String question, List<Choice> choices, boolean multiSelect, boolean other) {
        Question q = new Question(question, choices, multiSelect, other);
        items.add(q);
        changed();
        return q;
    }

    /** Records the answer to a question (shown on its card instead of the buttons). */
    public void answered(Question q, String answer) {
        q.answer = answer;
        q.touch();
        changed();
    }

    /**
     * The answers reached the agent: each shows as the user's message, where it was sent in the conversation (after
     * what the agent wrote after asking), and leaves the card. The messages go before {@code before} when it is given (a
     * message typed meanwhile, sent after them in the same prompt), else last.
     */
    public void sent(List<Question> questions, Item before) {
        int at = before == null ? -1 : items.indexOf(before);
        for (Question q : questions) {
            if (q.answer == null || q.sent) continue;
            q.sent = true;
            q.touch();
            UserMessage m = new UserMessage("tapaal-prompt-" + (++prompts), q.answer);
            if (at < 0) {
                items.add(m);
            } else {
                items.add(at++, m);
            }
        }
        changed();
    }

    /** Closes a question with a note saying why it takes no answer, or why its answer did not reach the agent. */
    public void closed(Question q, String note) {
        q.note = note;
        q.touch();
        changed();
    }

    /** The questions the user has not answered yet, oldest first. */
    public List<Question> openQuestions() {
        List<Question> result = new ArrayList<>();
        for (Item item : items) if (item instanceof Question q && q.open()) result.add(q);
        return result;
    }

    public AuthRequest addAuthRequest(List<AuthMethod> methods) {
        AuthRequest a = new AuthRequest(methods);
        items.add(a);
        changed();
        return a;
    }

    public void authDone(AuthRequest a) {
        a.done = true;
        a.touch();
        changed();
    }

    /** The permission requests the user has not answered yet. */
    public List<Permission> openPermissions() {
        return new ArrayList<>(open);
    }

    /** The tool call with this id, or null. */
    public ToolCall toolCall(String id) {
        return toolCalls.get(id);
    }

    /**
     * Applies a session/update notification's {@code update}. Unknown kinds are ignored.
     *
     * @return whether it was one the transcript shows
     */
    public boolean apply(Map<String, Object> update) {
        if (update == null) return false;
        Object kind = update.get("sessionUpdate");
        if (!(kind instanceof String k)) return false;
        switch (k) {
            case "agent_message_chunk" -> chunk(AgentMessage.class, update);
            case "agent_thought_chunk" -> chunk(Thought.class, update);
            case "user_message_chunk" -> chunk(UserMessage.class, update);
            case "tool_call", "tool_call_update" -> toolCallUpdate(update, k.equals("tool_call"));
            case "plan" -> plan(update);
            default -> {
                return false;
            }
        }
        changed();
        return true;
    }

    /** Appends a chunk to the last item when it is a message of the same kind and id, else starts a new one. */
    private void chunk(Class<? extends Item> type, Map<String, Object> update) {
        String text = type == UserMessage.class ? userContentText(update.get("content")) : contentText(update.get("content"));
        String messageId = update.get("messageId") instanceof String s ? s : null;
        Item last = items.isEmpty() ? null : items.get(items.size() - 1);
        if (last != null && last.getClass() == type && Objects.equals(messageId(last), messageId)) {
            textOf(last).append(text);
            last.touch();
            return;
        }
        Item fresh;
        if (type == AgentMessage.class) fresh = new AgentMessage(messageId);
        else if (type == Thought.class) fresh = new Thought(messageId);
        else fresh = new UserMessage(messageId, "");
        textOf(fresh).append(text);
        items.add(fresh);
    }

    private static String messageId(Item item) {
        if (item instanceof AgentMessage m) return m.messageId;
        if (item instanceof Thought t) return t.messageId;
        if (item instanceof UserMessage u) return u.messageId;
        return null;
    }

    private static StringBuilder textOf(Item item) {
        if (item instanceof AgentMessage m) return m.text;
        if (item instanceof Thought t) return t.text;
        return ((UserMessage) item).text;
    }

    private void toolCallUpdate(Map<String, Object> update, boolean full) {
        if (!(update.get("toolCallId") instanceof String id)) return;
        ToolCall call = toolCall(id);
        if (call == null) {
            call = new ToolCall(id);
            items.add(call);
            toolCalls.put(id, call);
        } else if (full) {
            // A tool_call for a known id replaces it.
            call.title = "";
            call.kind = "other";
            call.status = "pending";
            call.content = "";
        }
        if (update.get("title") instanceof String s) call.title = s;
        if (update.get("kind") instanceof String s) call.kind = s;
        if (update.get("status") instanceof String s) call.status = s;
        if (update.get("content") instanceof List<?> content) call.content = toolContentText(content);
        call.touch();
    }

    /**
     * Marks the tool calls that never finished (pending or running) as stopped, for a reopened conversation whose last
     * turn was cut off: they are not shown as running forever.
     */
    public void stopUnfinishedToolCalls() {
        boolean any = false;
        for (ToolCall call : toolCalls.values()) {
            if (!call.status.equals("completed") && !call.status.equals("failed") && !call.status.equals(STOPPED)) {
                call.status = STOPPED;
                call.touch();
                any = true;
            }
        }
        if (any) changed();
    }

    /** The status of a tool call that never finished, set by {@link #stopUnfinishedToolCalls}. */
    public static final String STOPPED = "stopped";

    private void plan(Map<String, Object> update) {
        List<PlanEntry> entries = new ArrayList<>();
        if (update.get("entries") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> e) {
                    entries.add(new PlanEntry(str(e.get("content")), str(e.get("priority")), str(e.get("status"))));
                }
            }
        }
        plan = List.copyOf(entries);
    }

    /** The plan entry's content, secrets masked. */
    public String text(PlanEntry entry) {
        return shown(entry.content());
    }

    private static String str(Object o) {
        return o instanceof String s ? s : "";
    }

    /** The text of a content block: text, or a short description of an image, audio or resource. */
    static String contentText(Object block) {
        if (!(block instanceof Map<?, ?> b)) return "";
        Object type = b.get("type");
        if ("text".equals(type)) return str(b.get("text"));
        if ("resource_link".equals(type)) {
            String name = str(b.get("name"));
            return "[" + (name.isEmpty() ? str(b.get("uri")) : name) + "]";
        }
        if ("resource".equals(type) && b.get("resource") instanceof Map<?, ?> r) {
            String text = str(r.get("text"));
            return text.isEmpty() ? "[" + str(r.get("uri")) + "]" : text;
        }
        if ("image".equals(type)) return "[image]";
        if ("audio".equals(type)) return "[audio]";
        return "";
    }

    /**
     * The text of a block of the user's message (a reopened conversation's): an attached file or image by its name,
     * not its whole text (as {@link #addUserMessage(String, List)} shows it).
     */
    static String userContentText(Object block) {
        if (block instanceof Map<?, ?> b && ("resource".equals(b.get("type")) || "image".equals(b.get("type")))) {
            Object resource = b.get("resource") instanceof Map<?, ?> r ? r.get("uri") : b.get("uri");
            String uri = str(resource);
            String name = uri.isEmpty() ? "image" : uri.replaceFirst("^attachment:", "");
            try {
                String path = java.net.URI.create(uri).getPath();
                if (path != null && !path.isEmpty()) name = path;
            } catch (IllegalArgumentException notAUri) {
                // its text as it is
            }
            return "\n[Attached: " + name.substring(name.lastIndexOf('/') + 1) + "]";
        }
        String text = contentText(block);
        int colon = text.indexOf(":\n`");
        if (text.startsWith(Attachment.INLINE_PREFIX) && colon > 0) {
            return "\n[Attached: " + text.substring(Attachment.INLINE_PREFIX.length(), colon) + "]"; // a file sent inside the text
        }
        return text;
    }

    /** A tool call's content as text: its text blocks, diffs as the file and new text, terminals named. */
    static String toolContentText(List<?> content) {
        StringBuilder sb = new StringBuilder();
        for (Object o : content) {
            if (!(o instanceof Map<?, ?> c)) continue;
            String part;
            Object type = c.get("type");
            if ("content".equals(type)) {
                part = contentText(c.get("content"));
            } else if ("diff".equals(type)) {
                part = "Change to " + str(c.get("path")) + ":\n" + str(c.get("newText"));
            } else if ("terminal".equals(type)) {
                part = "(output in terminal " + str(c.get("terminalId")) + ")";
            } else {
                continue;
            }
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(part);
        }
        return sb.toString();
    }
}
