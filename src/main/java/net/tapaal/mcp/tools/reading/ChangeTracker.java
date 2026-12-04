package net.tapaal.mcp.tools.reading;

import net.tapaal.mcp.model.NetSnapshot;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.workspace.AgentTabs;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the user changed since getContext last reported it. Before every tool call the server calls {@link #collect}
 * (the user's changes since the last call are kept, per tab), and after an EDT tool call that may edit
 * {@link #snapshot} (so the agent's own edits are never reported; a reading tool cannot edit, so the snapshot
 * {@link #collect} took before it still holds); getContext adds {@link #report}, which hands out and forgets the kept changes
 * of the selected tab and of opening, closing and selecting tabs. Tabs are held weakly, so closed tabs are not kept
 * alive. Call on the EDT.
 */
public final class ChangeTracker {
    public static final String NO_CHANGES = "No changes by the user since your last call.";
    public static final String CHANGES = "Changes by the user since your last call:";
    private static final Pattern MOVED = Pattern.compile("moved (\\d+) elements?");

    private record TabState(WeakReference<Object> key, String name, boolean selected, NetSnapshot snapshot, List<String> pending) {
    }

    /** The open tabs at the last snapshot; null before the first one. */
    private List<TabState> tabs;
    /** Tabs opened, closed or selected by the user and not reported yet. */
    private final List<String> pendingTabs = new ArrayList<>();
    /** True from the first snapshot until the first report, which then has nothing to compare with. */
    private boolean noBaseline;
    /** How many tab snapshots were built (for tests of the cost per call). */
    private int snapshotsBuilt;

    /** Takes a snapshot of every open tab, dropping nothing that was collected but not reported. */
    public synchronized void snapshot(Workspace ws) {
        List<Workspace.OpenTab> open = ws.openTabs();
        List<NetSnapshot> snapshots = new ArrayList<>();
        for (Workspace.OpenTab tab : open) snapshots.add(build(ws, tab));
        install(open, snapshots);
    }

    /** Makes {@code snapshots} (one per tab of {@code open}) the baseline, keeping the tabs' pending changes. */
    private void install(List<Workspace.OpenTab> open, List<NetSnapshot> snapshots) {
        List<TabState> next = new ArrayList<>();
        for (int i = 0; i < open.size(); i++) {
            Workspace.OpenTab tab = open.get(i);
            TabState old = tabs == null ? null : state(tab.key());
            next.add(new TabState(new WeakReference<>(tab.key()), tab.document().name(), tab.selected(), snapshots.get(i),
                old == null ? new ArrayList<>() : old.pending()));
        }
        if (tabs == null) noBaseline = true;
        tabs = next;
    }

    private NetSnapshot build(Workspace ws, Workspace.OpenTab tab) {
        snapshotsBuilt++;
        return NetSnapshot.of(tab.document(), ws.ids(tab.document()));
    }

    synchronized int snapshotsBuilt() {
        return snapshotsBuilt;
    }

    /**
     * Keeps what the user changed since the last snapshot (in every tab, and opened, closed and selected tabs), then
     * takes a new snapshot. Call before every tool call, and after a call that does not run on the EDT (the user may
     * have edited meanwhile; such tools must not edit the net).
     */
    public synchronized void collect(Workspace ws) {
        if (tabs == null) {
            snapshot(ws);
            return;
        }
        List<Workspace.OpenTab> open = ws.openTabs();
        List<NetSnapshot> snapshots = new ArrayList<>();
        for (Workspace.OpenTab tab : open) {
            NetSnapshot now = build(ws, tab);
            snapshots.add(now);
            TabState before = state(tab.key());
            if (before == null) {
                // a tab an agent tool made while no call ran (unfoldNet's, when the run ends) is not the user's
                if (!AgentTabs.madeByAgent(tab.key())) pendingTabs.add("opened tab " + tab.document().name());
            } else {
                before.pending().addAll(now.allChangesSince(before.snapshot()));
            }
        }
        for (TabState state : tabs) {
            Object key = state.key().get();
            if (key == null || open.stream().noneMatch(t -> t.key() == key)) pendingTabs.add("closed tab " + state.name());
        }
        Workspace.OpenTab selected = open.stream().filter(Workspace.OpenTab::selected).findFirst().orElse(null);
        TabState wasSelected = tabs.stream().filter(TabState::selected).findFirst().orElse(null);
        boolean selectedByAgent = selected != null && state(selected.key()) == null && AgentTabs.madeByAgent(selected.key());
        if (selected != null && wasSelected != null && wasSelected.key().get() != selected.key() && !selectedByAgent) {
            pendingTabs.add("selected tab changed from " + wasSelected.name() + " to " + selected.document().name());
        }
        install(open, snapshots);
    }

    /**
     * The user's changes not reported yet: opened and closed tabs, a change of the selected tab, the changes in the
     * selected tab, and how many changes other tabs have. Empty on the first report when nothing was collected;
     * otherwise ends with a newline.
     */
    public synchronized String report(Workspace ws) {
        collect(ws);
        List<String> lines = new ArrayList<>(pendingTabs);
        pendingTabs.clear();
        List<String> others = new ArrayList<>();
        List<Workspace.OpenTab> open = ws.openTabs();
        Object actedOn = actedOn(ws, open);
        for (Workspace.OpenTab tab : open) {
            TabState state = state(tab.key());
            if (state == null || state.pending().isEmpty()) continue;
            if (actedOn != null ? tab.key() == actedOn : tab.selected()) {
                lines.addAll(NetSnapshot.cap(mergeMoves(state.pending())));
                state.pending().clear();
            } else {
                int n = mergeMoves(state.pending()).size();
                others.add("tab " + state.name() + " (" + n + (n == 1 ? " change" : " changes") + ")");
            }
        }
        boolean first = noBaseline;
        noBaseline = false;
        if (!others.isEmpty()) {
            // a chat conversation works on its own net: other tabs' changes are not its business unless the user says so
            lines.add("also changed by the user: " + String.join(", ", others) + (net.tapaal.mcp.tools.OnEdt.conversation() == null
                ? "; select a tab to see its changes" : "; a tab's changes are listed when you work on it"));
        }
        if (lines.isEmpty()) return first ? "" : NO_CHANGES + "\n";
        StringBuilder out = new StringBuilder(CHANGES).append('\n');
        for (String line : lines) out.append("  ").append(line).append('\n');
        return out.toString();
    }

    /**
     * The key of the open tab the tools act on when it is not the selected one (a chat conversation's net while the user
     * looks at another), whose changes are then the ones reported in full; else null.
     */
    private static Object actedOn(Workspace ws, List<Workspace.OpenTab> open) {
        try {
            Object tab = ws.selectedTab();
            return open.stream().anyMatch(t -> t.key() == tab && !t.selected()) ? tab : null;
        } catch (ToolException noTab) {
            return null;
        }
    }

    /** The lines with all "moved N elements" lines added up into one, at the place of the first. */
    private static List<String> mergeMoves(List<String> lines) {
        List<String> result = new ArrayList<>();
        int moved = 0;
        int at = -1;
        for (String line : lines) {
            Matcher m = MOVED.matcher(line);
            if (m.matches()) {
                if (at < 0) at = result.size();
                moved += Integer.parseInt(m.group(1));
            } else {
                result.add(line);
            }
        }
        if (at >= 0) result.add(at, "moved " + moved + (moved == 1 ? " element" : " elements"));
        return result;
    }

    private TabState state(Object key) {
        for (TabState state : tabs) {
            if (state.key().get() == key) return state;
        }
        return null;
    }
}
