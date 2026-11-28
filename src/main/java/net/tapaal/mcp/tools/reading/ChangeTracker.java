package net.tapaal.mcp.tools.reading;

import net.tapaal.mcp.model.NetSnapshot;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * What the user changed since the agent's last call. The server calls {@link #snapshot} on the EDT after every tool
 * call, so the agent's own edits are never reported; getContext adds {@link #report}. Tabs are held weakly, so closed
 * tabs are not kept alive. Call on the EDT.
 */
public final class ChangeTracker {
    public static final String NO_CHANGES = "No changes by the user since your last call.";
    public static final String CHANGES = "Changes by the user since your last call:";

    private record TabState(WeakReference<Object> key, String name, boolean selected, NetSnapshot snapshot) {
    }

    /** The open tabs at the last snapshot; null before the first one. */
    private List<TabState> tabs;

    /** Takes a snapshot of every open tab. */
    public synchronized void snapshot(Workspace ws) {
        List<TabState> next = new ArrayList<>();
        for (Workspace.OpenTab tab : ws.openTabs()) {
            next.add(new TabState(new WeakReference<>(tab.key()), tab.document().name(), tab.selected(),
                NetSnapshot.of(tab.document(), ws.ids(tab.document()))));
        }
        tabs = next;
    }

    /**
     * The user's changes since the last snapshot: opened and closed tabs, a change of the selected tab, and the
     * changes in the selected tab. Empty before the first snapshot; otherwise ends with a newline.
     */
    public synchronized String report(Workspace ws) {
        if (tabs == null) return "";
        List<Workspace.OpenTab> open = ws.openTabs();
        List<String> lines = new ArrayList<>();
        for (Workspace.OpenTab tab : open) {
            if (state(tab.key()) == null) lines.add("opened tab " + tab.document().name());
        }
        for (TabState state : tabs) {
            Object key = state.key().get();
            if (key == null || open.stream().noneMatch(t -> t.key() == key)) lines.add("closed tab " + state.name());
        }
        Workspace.OpenTab selected = open.stream().filter(Workspace.OpenTab::selected).findFirst().orElse(null);
        TabState wasSelected = tabs.stream().filter(TabState::selected).findFirst().orElse(null);
        if (selected != null && wasSelected != null && wasSelected.key().get() != selected.key()) {
            lines.add("selected tab changed from " + wasSelected.name() + " to " + selected.document().name());
        }
        TabState before = selected == null ? null : state(selected.key());
        if (before != null) {
            lines.addAll(NetSnapshot.of(selected.document(), ws.ids(selected.document())).changesSince(before.snapshot()));
        }
        if (lines.isEmpty()) return NO_CHANGES + "\n";
        StringBuilder out = new StringBuilder(CHANGES).append('\n');
        for (String line : lines) out.append("  ").append(line).append('\n');
        return out.toString();
    }

    private TabState state(Object key) {
        for (TabState state : tabs) {
            if (state.key().get() == key) return state;
        }
        return null;
    }
}
