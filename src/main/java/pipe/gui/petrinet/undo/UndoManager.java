/*
 * UndoManager.java
 */
package pipe.gui.petrinet.undo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.helpers.Reference.MutableReference;
import net.tapaal.helpers.Reference.Reference;
import net.tapaal.gui.GuiFrameActions;
import pipe.gui.Constants;
import pipe.gui.petrinet.PetriNetTab;

/**
 * Class to handle undo & redo functionality
 * 
 * @author pere
 */
public class UndoManager {

    private static final int UNDO_BUFFER_CAPACITY = Constants.DEFAULT_BUFFER_CAPACITY;
    private final PetriNetTab tab;

    // Normal mode undo stack
    private int normalIndexOfNextAdd = 0;
    private int normalSizeOfBuffer = 0;
    private int normalStartOfBuffer = 0;
    private int normalUndoneEdits = 0;
    private final ArrayList<ArrayList<Command>> normalEdits = new ArrayList<ArrayList<Command>>(UNDO_BUFFER_CAPACITY);

    // Animation mode undo stack
    private int animIndexOfNextAdd = 0;
    private int animSizeOfBuffer = 0;
    private int animStartOfBuffer = 0;
    private int animUndoneEdits = 0;
    private final ArrayList<ArrayList<Command>> animEdits = new ArrayList<ArrayList<Command>>(UNDO_BUFFER_CAPACITY);

    /** Counts the changes of the editor's undo history (undo, redo, a new step), so a caller can tell whether it changed. */
    private int editorModifications = 0;

    private Reference<GuiFrameActions> app = new MutableReference<>();

    /** Told, once per batch of changes and after the current event, that the history may have changed (undo, redo, a new step). */
    private final List<Runnable> changeListeners = new ArrayList<>();
    private boolean changeNoticePending = false;

    /** Runs {@code listener} on the EDT after the undo history may have changed: a new step, an undo or a redo. */
    public void addChangeListener(Runnable listener) {
        changeListeners.add(listener);
    }

    private void changed() {
        if (changeListeners.isEmpty() || changeNoticePending) return;
        changeNoticePending = true;
        javax.swing.SwingUtilities.invokeLater(() -> {
            changeNoticePending = false;
            for (Runnable listener : List.copyOf(changeListeners)) listener.run();
        });
    }

    public void setApp(Reference<GuiFrameActions> app) {
        this.app = app;

        // Undo/Redo is enabled based on undo/redo manager
        setUndoRedoStatus();
    }

    /**
     * Creates a new instance of UndoManager
     */
    public UndoManager(PetriNetTab tab) {
        this.tab = tab;

        // Initialize the buffers
        for (int i = 0; i < UNDO_BUFFER_CAPACITY; i++) {
            normalEdits.add(null);
            animEdits.add(null);
        }
    }

    private int getIndexOfNextAdd() {
        return tab != null && tab.isInAnimationMode() ? animIndexOfNextAdd : normalIndexOfNextAdd;
    }

    private void setIndexOfNextAdd(int value) {
        if (tab != null && tab.isInAnimationMode()) {
            animIndexOfNextAdd = value;
        } else {
            normalIndexOfNextAdd = value;
        }
    }

    private int getSizeOfBuffer() {
        return tab != null && tab.isInAnimationMode() ? animSizeOfBuffer : normalSizeOfBuffer;
    }

    private void setSizeOfBuffer(int value) {
        if (tab != null && tab.isInAnimationMode()) {
            animSizeOfBuffer = value;
        } else {
            normalSizeOfBuffer = value;
        }
    }

    private int getStartOfBuffer() {
        return tab != null && tab.isInAnimationMode() ? animStartOfBuffer : normalStartOfBuffer;
    }

    private void setStartOfBuffer(int value) {
        if (tab != null && tab.isInAnimationMode()) {
            animStartOfBuffer = value;
        } else {
            normalStartOfBuffer = value;
        }
    }

    private int getUndoneEdits() {
        return tab != null && tab.isInAnimationMode() ? animUndoneEdits : normalUndoneEdits;
    }

    private void setUndoneEdits(int value) {
        if (tab != null && tab.isInAnimationMode()) {
            animUndoneEdits = value;
        } else {
            normalUndoneEdits = value;
        }
    }

    private ArrayList<ArrayList<Command>> getEdits() {
        return tab != null && tab.isInAnimationMode() ? animEdits : normalEdits;
    }

    public void redo() {
        if (getUndoneEdits() > 0) {
            for (Command command : getEdits().get(getIndexOfNextAdd())) {
                command.redo();
            }

            setIndexOfNextAdd((getIndexOfNextAdd() + 1) % UNDO_BUFFER_CAPACITY);
            setSizeOfBuffer(getSizeOfBuffer() + 1);
            setUndoneEdits(getUndoneEdits() - 1);
            modified();
        }

        setUndoRedoStatus();
    }

    public void setUndoRedoStatus() {
        changed();
        boolean canUndo = getSizeOfBuffer() != 0;
        app.ifPresent(a -> a.setUndoActionEnabled(canUndo));
        
        boolean canRedo = getUndoneEdits() != 0;
        app.ifPresent(a -> a.setRedoActionEnabled(canRedo));
    }

    /** How often the editor's undo history has changed (undo, redo, a new step); unchanged while only the animation's changes. */
    public int editorModificationCount() {
        return editorModifications;
    }

    private void modified() {
        if (tab == null || !tab.isInAnimationMode()) editorModifications++;
    }

    /** Number of undo steps that undo() can take, in the current mode (editor or animation). */
    public int undoableCount() {
        return getSizeOfBuffer();
    }

    /** Number of undone steps that redo() can take again, in the current mode (editor or animation). */
    public int redoableCount() {
        return getUndoneEdits();
    }

    /** The commands of the step undo() would undo next, in the current mode; empty when there is none. */
    public List<Command> nextUndoStep() {
        if (getSizeOfBuffer() == 0 || getEdits().get(currentIndex()) == null) return List.of();
        return Collections.unmodifiableList(getEdits().get(currentIndex()));
    }

    /** The commands of the step redo() would redo next, in the current mode; empty when there is none. */
    public List<Command> nextRedoStep() {
        if (getUndoneEdits() == 0 || getEdits().get(getIndexOfNextAdd()) == null) return List.of();
        return Collections.unmodifiableList(getEdits().get(getIndexOfNextAdd()));
    }

    public void undo() {
        if (getSizeOfBuffer() > 0) {
            int indexOfNextAdd = getIndexOfNextAdd();
            if (--indexOfNextAdd < 0) {
                indexOfNextAdd += UNDO_BUFFER_CAPACITY;
            }
            setIndexOfNextAdd(indexOfNextAdd);
            setSizeOfBuffer(getSizeOfBuffer() - 1);
            setUndoneEdits(getUndoneEdits() + 1);

            // The currentEdit to undo (reverse order)
            ArrayList<Command> currentEdit = getEdits().get(indexOfNextAdd);
            
            for (int i = currentEdit.size() - 1; i >= 0; i--) {
                currentEdit.get(i).undo();
            }
            modified();
        }

        setUndoRedoStatus();
    }

    public void clear() {
        if (tab != null && tab.isInAnimationMode()) {
            animIndexOfNextAdd = 0;
            animSizeOfBuffer = 0;
            animStartOfBuffer = 0;
            animUndoneEdits = 0;
        } else {
            normalIndexOfNextAdd = 0;
            normalSizeOfBuffer = 0;
            normalStartOfBuffer = 0;
            normalUndoneEdits = 0;
        }

        setUndoRedoStatus();
    }

    public void undoAll() {
        if (getSizeOfBuffer() > 0) {
            int indexOfNextAdd = getIndexOfNextAdd();
            int originalBufferSize = getSizeOfBuffer();
            
            setIndexOfNextAdd(0);
            setSizeOfBuffer(0);
            setUndoneEdits(getUndoneEdits() + originalBufferSize);

            // The currentEdit to undo (reverse order)
            for (int i = indexOfNextAdd - 1; i >= 0; i--) {
                ArrayList<Command> currentEdit = getEdits().get(i);
                for (int j = currentEdit.size() - 1; j >= 0; j--) {
                    currentEdit.get(j).undo();
                }
            }
            modified();
        }

        setUndoRedoStatus();
    }

    public void newEdit() {
        ArrayList<Command> lastEdit = getEdits().get(currentIndex());
        if ((lastEdit != null) && (lastEdit.isEmpty())) {
            return;
        }

        setUndoneEdits(0);
        modified();

        //XXX this is properly not the place to set net changed, can be null as also used in batch processor undo/redo
        if (tab != null) {
            tab.setNetChanged(true);
        }

        ArrayList<Command> compoundEdit = new ArrayList<Command>();
        getEdits().set(getIndexOfNextAdd(), compoundEdit);
        setIndexOfNextAdd((getIndexOfNextAdd() + 1) % UNDO_BUFFER_CAPACITY);
        if (getSizeOfBuffer() < UNDO_BUFFER_CAPACITY) {
            setSizeOfBuffer(getSizeOfBuffer() + 1);
        } else {
            setStartOfBuffer((getStartOfBuffer() + 1) % UNDO_BUFFER_CAPACITY);
        }

        setUndoRedoStatus();
    }

    public void addEdit(Command undoableEdit) {
        ArrayList<Command> compoundEdit = getEdits().get(currentIndex());
        compoundEdit.add(undoableEdit);
        changed();
        // debug();
    }

    public void addNewEdit(Command undoableEdit) {
        newEdit(); // mark for a new "transaction"
        addEdit(undoableEdit);
    }

    private int currentIndex() {
        int lastAdd = getIndexOfNextAdd() - 1;
        if (lastAdd < 0) {
            lastAdd += UNDO_BUFFER_CAPACITY;
        }
        return lastAdd;
    }

    public void removeCurrentEdit() {
        if (getSizeOfBuffer() > 0 && currentIndex() >= 0 && currentIndex() < getEdits().size()) {
            getEdits().set(currentIndex(), null);
            setSizeOfBuffer(getSizeOfBuffer() - 1);
            setIndexOfNextAdd(getIndexOfNextAdd() - 1);
        }
        setUndoRedoStatus();
    }

    public void undoAndRemoveCurrentEdit() {
        int currentIdx = currentIndex();
    
        undo();
    
        getEdits().set(currentIdx, null);
        if (getUndoneEdits() > 0) {
            setUndoneEdits(getUndoneEdits() - 1);
        }
        
        setUndoRedoStatus();
    }

    public boolean currentEditIsEmpty() {
        return getEdits().get(currentIndex()).isEmpty();
    }
}
