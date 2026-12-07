package com.vaderdev.teal.server

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile

/**
 * Keeps every `.tl` file no editor shows saved: written as soon as its document changes, or its last editor
 * closes. The Teal server sees an open file's editor text and a closed file's disk text, so this way it
 * always sees the IDE's text.
 */
class TealClosedFileSaver : DocumentListener, FileEditorManagerListener {

    // LSP4IJ applies a rename's edits to closed files in memory only; left to the IDE's autosave (idle or
    // app switch), their open callers stay checked against the old text until then.
    override fun documentChanged(event: DocumentEvent) {
        FileDocumentManager.getInstance().getFile(event.document)?.let(::saveIfClosed)
    }

    override fun fileClosed(source: FileEditorManager, file: VirtualFile) = saveIfClosed(file)

    private fun saveIfClosed(file: VirtualFile) {
        if (!file.name.endsWith(".tl") || isInEditor(file)) return
        // Not inside the change's own write command; after it, every edit of a rename is in.
        ApplicationManager.getApplication().invokeLater {
            if (!file.isValid || isInEditor(file)) return@invokeLater
            val documents = FileDocumentManager.getInstance()
            val document = documents.getCachedDocument(file) ?: return@invokeLater
            if (documents.isDocumentUnsaved(document)) documents.saveDocument(document)
        }
    }

    // An open file reaches the server as didChange with its editor text, unsaved edits included.
    private fun isInEditor(file: VirtualFile): Boolean =
        ProjectManager.getInstance().openProjects.any { !it.isDisposed && FileEditorManager.getInstance(it).isFileOpen(file) }
}
