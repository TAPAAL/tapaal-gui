package net.tapaal.mcp.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;

/**
 * Which tabs belong to which conversation of the chat panel, and the tab each conversation's tools act on (its working
 * tab), by the conversation's key in the endpoint's address. A tab belongs to at most one conversation: the one shown
 * for it, or the one whose tool opened it. A conversation that owns no tab yet (the chat while no net is open) follows
 * the selected tab. Call on the EDT.
 */
public final class ConversationTabs {
    private ConversationTabs() {}

    private static final class Entry {
        final List<PetriNetTab> tabs = new ArrayList<>();
        PetriNetTab working;
        /** The title of the conversation's last net once every tab of it was closed, else null. */
        String closed;
    }

    private static final Map<String, Entry> ENTRIES = new HashMap<>();

    /** Starts tracking the conversation {@code key}, with no tab. */
    public static void register(String key) {
        ENTRIES.putIfAbsent(key, new Entry());
    }

    /** Stops tracking the conversation {@code key}; its tabs belong to none. */
    public static void unregister(String key) {
        ENTRIES.remove(key);
    }

    /** Whether {@code key} is a conversation of the chat panel. */
    public static boolean isRegistered(String key) {
        return key != null && ENTRIES.containsKey(key);
    }

    /** The key of the conversation {@code tab} belongs to, or null. */
    public static String keyOf(PetriNetTab tab) {
        if (tab == null) return null;
        for (Map.Entry<String, Entry> e : ENTRIES.entrySet()) {
            if (e.getValue().tabs.contains(tab)) return e.getKey();
        }
        return null;
    }

    /** The tabs of the conversation {@code key}, oldest first. */
    static List<PetriNetTab> tabsOf(String key) {
        Entry e = ENTRIES.get(key);
        return e == null ? List.of() : List.copyOf(e.tabs);
    }

    /** The tab the conversation's tools act on, or null while it follows the selected tab. */
    static PetriNetTab working(String key) {
        Entry e = ENTRIES.get(key);
        return e == null ? null : e.working;
    }

    /**
     * A tab the conversation's tool opened or selected becomes its working tab; it joins the conversation when it belongs
     * to none (always for a new tab).
     */
    public static void work(String key, PetriNetTab tab) {
        Entry e = ENTRIES.get(key);
        if (e == null || tab == null) return;
        if (keyOf(tab) == null) e.tabs.add(tab);
        e.working = tab;
        e.closed = null;
    }

    /** The user selected {@code tab}: it becomes the working tab of the conversation it belongs to. */
    static void selected(PetriNetTab tab) {
        String key = keyOf(tab);
        if (key != null) ENTRIES.get(key).working = tab;
    }

    /**
     * Forgets the tabs that are not open any more. A conversation whose working tab closed works on its newest open tab;
     * one whose every tab closed refuses its calls ({@link #workingTab}).
     */
    static void retainOpen(List<PetriNetTab> open) {
        for (Entry e : ENTRIES.values()) {
            if (e.tabs.isEmpty()) continue;
            String last = (e.working != null ? e.working : e.tabs.get(e.tabs.size() - 1)).getTabTitle();
            e.tabs.removeIf(t -> !open.contains(t));
            if (e.working != null && !open.contains(e.working)) e.working = e.tabs.isEmpty() ? null : e.tabs.get(e.tabs.size() - 1);
            if (e.tabs.isEmpty()) e.closed = last;
        }
    }

    /** The conversation {@code key}, whose nets were closed, follows the selected tab again (no net is open). */
    static void followSelection(String key) {
        Entry e = ENTRIES.get(key);
        if (e != null) e.closed = null;
    }

    /**
     * The tab the tools of the conversation {@code key} act on, among the {@code open} tabs: its working tab, else (when
     * that closed and the chat has not caught up yet) its newest open tab; null while it follows the selected tab, as
     * before it has a net, or once no net is open at all (the chat then shows it as the chat of no net). Changes nothing.
     *
     * @throws ToolException when every net of the conversation was closed while others are open
     */
    public static PetriNetTab workingTab(String key, List<PetriNetTab> open) throws ToolException {
        Entry e = ENTRIES.get(key);
        if (e == null) return null;
        if (e.working != null && open.contains(e.working)) return e.working;
        for (int i = e.tabs.size() - 1; i >= 0; i--) {
            if (open.contains(e.tabs.get(i))) return e.tabs.get(i);
        }
        if (open.isEmpty() || e.tabs.isEmpty() && e.closed == null) return null;
        String name = e.closed != null ? e.closed : (e.working != null ? e.working : e.tabs.get(e.tabs.size() - 1)).getTabTitle();
        throw new ToolException("The net of this conversation (" + name + ") was closed. Ask the user to open it again, or to "
            + "continue in the chat of another net.");
    }
}
