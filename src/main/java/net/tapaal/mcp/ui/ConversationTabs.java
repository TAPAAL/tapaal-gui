package net.tapaal.mcp.ui;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;

/**
 * Which tab each conversation of the chat panel belongs to, by the conversation's key in the endpoint's address. A
 * conversation has one tab, fixed for its life, and its tools act on it; a tab has at most one conversation. Only the
 * conversation of no net (the chat while no net is open) has no tab, until the first net opened (by the user or by its
 * tools) becomes its tab. Call on the EDT.
 */
public final class ConversationTabs {
    private ConversationTabs() {}

    private static final class Entry {
        PetriNetTab tab;
        /** Grows whenever the conversation starts afresh under the same key (its agent started, or Reset chat). */
        int session;
        /** Whether its session began by reopening a saved conversation. */
        boolean reopened;
        /** The title of its tab once that was closed, else null. */
        String closed;
    }

    private static final Map<String, Entry> ENTRIES = new HashMap<>();

    /** The answer to a call of a conversation that has ended (a late or queued call after its tab closed). */
    public static final String ENDED = "This conversation has ended. The user can chat about a net in its own tab.";

    /**
     * Starts the conversation of {@code tab}, a net just opened by the chat conversation of the tab titled {@code from},
     * on the task {@code text}; false when it could not. Set by the chat.
     */
    public static volatile HandOver handOver = (tab, from, text) -> false;

    /** See {@link #handOver}. */
    @FunctionalInterface
    public interface HandOver {
        boolean start(pipe.gui.petrinet.PetriNetTab tab, String from, String text);
    }

    /** Starts the conversation of {@code tab} on the task {@code text}, handed over by the conversation of {@code from}. */
    public static boolean handOver(pipe.gui.petrinet.PetriNetTab tab, String from, String text) {
        return handOver.start(tab, from, text);
    }

    /** Starts tracking the conversation {@code key}, with no tab. */
    public static void register(String key) {
        ENTRIES.putIfAbsent(key, new Entry());
    }

    /** Stops tracking the conversation {@code key}. */
    public static void unregister(String key) {
        ENTRIES.remove(key);
    }

    /**
     * The conversation {@code key} started afresh: a new agent session, so what it was told before it does not know.
     * {@code reopened}: the session reopens a saved conversation, which goes on from where the net was saved.
     */
    public static void restarted(String key, boolean reopened) {
        Entry e = ENTRIES.get(key);
        if (e == null) return;
        e.session++;
        e.reopened = reopened;
    }

    /** Whether the session of the conversation {@code key} began by reopening a saved conversation. */
    public static boolean reopened(String key) {
        Entry e = ENTRIES.get(key);
        return e != null && e.reopened;
    }

    /** The conversation {@code key} with its session, which changes when it starts afresh; null for an unknown key. */
    public static String sessionOf(String key) {
        Entry e = ENTRIES.get(key);
        return e == null ? null : key + "#" + e.session;
    }

    /** Whether {@code key} is a conversation of the chat panel. */
    public static boolean isRegistered(String key) {
        return key != null && ENTRIES.containsKey(key);
    }

    /** The key of the conversation of {@code tab}, or null. */
    public static String keyOf(PetriNetTab tab) {
        if (tab == null) return null;
        for (Map.Entry<String, Entry> e : ENTRIES.entrySet()) {
            if (e.getValue().tab == tab) return e.getKey();
        }
        return null;
    }

    /** The tab of the conversation {@code key}, or null when it has none (yet, or any more). */
    public static PetriNetTab tabOf(String key) {
        Entry e = ENTRIES.get(key);
        return e == null ? null : e.tab;
    }

    /**
     * Gives the conversation {@code key} the tab {@code tab}, when the conversation has no tab and has never had one and
     * the tab has no conversation; otherwise nothing changes.
     */
    public static void adopt(String key, PetriNetTab tab) {
        Entry e = ENTRIES.get(key);
        if (e == null || tab == null || e.tab != null || e.closed != null || keyOf(tab) != null) return;
        e.tab = tab;
    }

    /**
     * The conversation {@code key} of no net takes the first of the {@code open} tabs (in tab order) that has no
     * conversation and whose net holds no saved conversation (that one is reopened in the tab's own), if any; see
     * {@link #adopt}.
     */
    static void adoptFirst(String key, List<PetriNetTab> open) {
        for (PetriNetTab tab : open) {
            if (keyOf(tab) == null && !holdsSavedConversation(tab)) {
                adopt(key, tab);
                return;
            }
        }
    }

    /**
     * Whether the net of {@code tab} was saved with a conversation of the chat: its tab gets its own conversation, which
     * reopens that one, so the conversation of no net does not take it.
     */
    public static boolean holdsSavedConversation(PetriNetTab tab) {
        return tab.network() != null && tab.network().agentConversation() != null;
    }

    /** Notes the conversations whose tab is not open any more. */
    static void retainOpen(List<PetriNetTab> open) {
        for (Entry e : ENTRIES.values()) {
            if (e.tab != null && !open.contains(e.tab)) {
                e.closed = e.tab.getTabTitle();
                e.tab = null;
            }
        }
    }

    /** Whether the tab of the conversation {@code key} was closed. */
    static boolean lostItsTab(String key) {
        Entry e = ENTRIES.get(key);
        return e != null && e.closed != null;
    }

    /**
     * The tab the tools of the conversation {@code key} act on, among the {@code open} tabs: its tab, or null while it has
     * none yet and no net is open. One of no net takes the first open tab without a conversation.
     *
     * @throws ToolException when its tab was closed, or it has none while nets are open
     */
    public static PetriNetTab workingTab(String key, List<PetriNetTab> open) throws ToolException {
        Entry e = ENTRIES.get(key);
        if (e == null) return null;
        if (e.tab != null && open.contains(e.tab)) return e.tab;
        if (e.tab == null && e.closed == null) {
            if (open.isEmpty()) return null;
            adoptFirst(key, open); // a net opened since: the first one no conversation has becomes its net
            if (e.tab != null) return e.tab;
            throw new ToolException("This conversation has no net, and the nets open in TAPAAL each have their own conversation. "
                + "Ask the user to continue in the chat of the net they mean.");
        }
        String name = e.closed != null ? e.closed : e.tab.getTabTitle();
        throw new ToolException("The net of this conversation (" + name + ") was closed, which ends this conversation. "
            + "The user can chat about another net in its own tab.");
    }
}
