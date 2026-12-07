package net.tapaal.gui

import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import java.io.IOException

abstract class FileDropTarget(private val supportedFileExtension: Array<String> = arrayOf("tapn", /*"xml", "pnml"*/)) : DropTarget() {

    abstract fun onDrop(files: List<File>)

    @Synchronized
    override fun drop(dropEvent: DropTargetDropEvent) {
        val files = filesOf(dropEvent.transferable, supportedFileExtension)
        if (files.isEmpty()) {
            dropEvent.rejectDrop()
            return
        }
        dropEvent.acceptDrop(DnDConstants.ACTION_REFERENCE)
        onDrop(files)
        dropEvent.dropComplete(true)
    }

    @Synchronized
    override fun dragOver(dragEvent: DropTargetDragEvent) {
        if (filesOf(dragEvent.transferable, supportedFileExtension).isNotEmpty()) {
            dragEvent.acceptDrag(DnDConstants.ACTION_COPY)
        } else {
            dragEvent.rejectDrag()
        }
    }

    companion object {
        /**
         * The dragged files with one of the {@code extensions}; empty for a drag of anything other than files (text
         * dragged inside TAPAAL or from another program), which the window refuses instead of failing.
         */
        @JvmStatic
        fun filesOf(transferable: Transferable, extensions: Array<String>): List<File> {
            if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return emptyList()
            val files = try {
                transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*> ?: return emptyList()
            } catch (e: UnsupportedFlavorException) {
                return emptyList()
            } catch (e: IOException) {
                return emptyList()
            }
            return files.filterIsInstance<File>().filter { file -> extensions.contains(file.extension) }
        }
    }

}