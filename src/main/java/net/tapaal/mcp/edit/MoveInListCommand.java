package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.Command;

import java.util.List;
import java.util.function.Supplier;

/**
 * Moves one entry of a declaration list (constants, real constants, color types, variables) to another index with the
 * network's swap of neighbours, as the constants panel's up and down buttons do one step at a time (they make no undo
 * step, so this command is the undoable version), then refreshes the panel. Undo and redo look the entry up again, so
 * they move this entry back and forth even when the user reordered the list with those buttons in between.
 */
final class MoveInListCommand implements Command {
    @FunctionalInterface
    interface Swap {
        void swap(int i, int j);
    }

    private final Supplier<? extends List<?>> list;
    private final Object element;
    private final Swap swap;
    private final Runnable refresh;
    private final int from;
    private final int to;

    MoveInListCommand(Supplier<? extends List<?>> list, Object element, Swap swap, Runnable refresh, int from, int to) {
        this.list = list;
        this.element = element;
        this.swap = swap;
        this.refresh = refresh;
        this.from = from;
        this.to = to;
    }

    private void moveTo(int target) {
        List<?> now = list.get();
        int at = -1;
        for (int i = 0; i < now.size(); i++) {
            if (now.get(i) == element) at = i;
        }
        if (at < 0) return;
        int b = Math.min(target, now.size() - 1);
        int step = at < b ? 1 : -1;
        for (int i = at; i != b; i += step) swap.swap(i, i + step);
        refresh.run();
    }

    @Override
    public void redo() {
        moveTo(to);
    }

    @Override
    public void undo() {
        moveTo(from);
    }
}
