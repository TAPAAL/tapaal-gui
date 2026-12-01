package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.Command;

/**
 * Moves one entry of a declaration list (constants, real constants, color types, variables) from one index to another
 * with the network's swap of neighbours, as the constants panel's up and down buttons do one step at a time (they make
 * no undo step, so this command is the undoable version), then refreshes the panel.
 */
final class MoveInListCommand implements Command {
    @FunctionalInterface
    interface Swap {
        void swap(int i, int j);
    }

    private final Swap swap;
    private final Runnable refresh;
    private final int from;
    private final int to;

    MoveInListCommand(Swap swap, Runnable refresh, int from, int to) {
        this.swap = swap;
        this.refresh = refresh;
        this.from = from;
        this.to = to;
    }

    private void move(int a, int b) {
        int step = a < b ? 1 : -1;
        for (int i = a; i != b; i += step) swap.swap(i, i + step);
        refresh.run();
    }

    @Override
    public void redo() {
        move(from, to);
    }

    @Override
    public void undo() {
        move(to, from);
    }
}
