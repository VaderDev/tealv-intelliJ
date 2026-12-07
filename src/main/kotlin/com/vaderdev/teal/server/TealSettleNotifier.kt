package com.vaderdev.teal.server

import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.ProjectManager
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.redhat.devtools.lsp4ij.ServerStatus
import com.vaderdev.teal.Debouncer
import com.vaderdev.teal.TealLanguageServerFactory.Companion.SERVER_ID

/**
 * Sends `teal/settle` to every running Teal server once `.tl` edits pause, so edits to an open module reach
 * the files requiring it. The server holds them back until then: applying one reloads every module.
 */
class TealSettleNotifier : DocumentListener {

    private val debouncer = Debouncer(IDLE_MILLIS, MAX_WAIT_MILLIS, action = ::settleAll)

    override fun documentChanged(event: DocumentEvent) {
        val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
        if (file.name.endsWith(".tl")) debouncer.event()
    }

    // Edits to a file of no project, or one whose server isn't running, settle as nothing: a server that
    // starts later loads every module fresh.
    private fun settleAll() {
        for (project in ProjectManager.getInstance().openProjects) {
            if (project.isDisposed) continue
            val servers = LanguageServerManager.getInstance(project)
            if (servers.getServerStatus(SERVER_ID) != ServerStatus.started) continue
            servers.getLanguageServer(SERVER_ID).thenAccept { item -> (item?.server as? TealLanguageServer)?.settle() }
        }
    }

    companion object {
        const val IDLE_MILLIS = 500L

        /** While typing goes on: the cost of a reload against callers lagging behind. */
        const val MAX_WAIT_MILLIS = 5000L
    }
}
