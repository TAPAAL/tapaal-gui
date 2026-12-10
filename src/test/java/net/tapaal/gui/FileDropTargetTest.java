package net.tapaal.gui;

import org.junit.jupiter.api.Test;

import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.InvalidDnDOperationException;
import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The window's drop target opens dropped .tapn files and refuses any other drag instead of failing. */
class FileDropTargetTest {
    private static List<File> filesOf(Transferable transferable) {
        return FileDropTarget.filesOf(transferable, new String[]{"tapn"});
    }

    private static Transferable files(List<File> files) {
        return new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[]{DataFlavor.javaFileListFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return DataFlavor.javaFileListFlavor.equals(flavor);
            }

            @Override
            public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
                return files;
            }
        };
    }

    @Test
    void draggedTextIsRefusedWithoutAnException() {
        // what a Swing text drag offers: text, no file list (it threw UnsupportedFlavorException on every mouse move)
        assertEquals(List.of(), filesOf(new StringSelection("[2,4]")));
    }

    @Test
    void onlyTapnFilesAreTaken() {
        File net = new File("/tmp/net.tapn");
        assertEquals(List.of(net), filesOf(files(List.of(net, new File("/tmp/notes.txt")))));
        assertEquals(List.of(), filesOf(files(List.of(new File("/tmp/model.pnml")))));
    }

    @Test
    void aFileListThatCannotBeReadIsRefused() {
        Transferable broken = new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[]{DataFlavor.javaFileListFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return true;
            }

            @Override
            public Object getTransferData(DataFlavor flavor) throws IOException {
                throw new IOException("the drag source went away");
            }
        };
        assertEquals(List.of(), filesOf(broken));
    }

    @Test
    void aDragWhoseDataCannotBeReadYetIsRefused() {
        Transferable notYet = new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[]{DataFlavor.javaFileListFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return true;
            }

            @Override
            public Object getTransferData(DataFlavor flavor) {
                // what some platforms throw when the data is asked for during the drag, before the drop
                throw new InvalidDnDOperationException("no drop yet");
            }
        };
        assertEquals(List.of(), filesOf(notYet));
    }
}
