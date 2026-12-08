package com.vaderdev.teal.server

import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.hint.HintManagerImpl
import com.intellij.codeInsight.hint.HintUtil
import com.intellij.formatting.service.AsyncDocumentFormattingService
import com.intellij.formatting.service.AsyncFormattingRequest
import com.intellij.formatting.service.FormattingService
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiFile
import com.intellij.ui.LightweightHint
import com.redhat.devtools.lsp4ij.features.formatting.LSPFormattingAndRangeBothService

/**
 * Reformat Code for `.tl` files: LSP4IJ's, except that a result equal to the text it formatted changes nothing
 * and says so in the editor. Registered ahead of LSP4IJ's own services.
 */
class TealFormattingService : AsyncDocumentFormattingService() {

    private val lsp = Lsp()

    override fun getFeatures(): Set<FormattingService.Feature> = lsp.features

    override fun canFormat(file: PsiFile): Boolean = file.name.endsWith(".tl") && lsp.canFormat(file)

    override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask? =
        lsp.createFormattingTask(SkipUnchanged(request) { showAlreadyFormatted(request) })

    override fun getNotificationGroupId(): String = lsp.notificationGroupId

    override fun getName(): String = lsp.name

    /** LSP4IJ's service with the members delegated to made public. */
    private class Lsp : LSPFormattingAndRangeBothService() {
        public override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask? =
            super.createFormattingTask(request)

        public override fun getNotificationGroupId(): String = super.getNotificationGroupId()

        public override fun getName(): String = super.getName()
    }

    private companion object {
        const val HINT_MILLIS = 3000

        // The platform's wording; its translations sit in the internal LangBundle, and this plugin's UI is English anyway
        const val ALREADY_FORMATTED = "No lines changed: content is already properly formatted"

        /**
         * The platform's "No lines changed" hint, which it leaves out for formatters other than its own. Only in
         * the file's selected editor; a quick format (on save, say) runs unasked and stays silent.
         */
        fun showAlreadyFormatted(request: AsyncFormattingRequest) {
            if (request.isQuickFormat) return
            val context = request.context
            val file = context.virtualFile ?: return
            val project = context.project
            ApplicationManager.getApplication().invokeLater({
                val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return@invokeLater
                if (FileDocumentManager.getInstance().getFile(editor.document) != file) return@invokeLater
                HintManagerImpl.getInstanceImpl().showEditorHint(
                    LightweightHint(HintUtil.createSuccessLabel(ALREADY_FORMATTED)),
                    editor,
                    HintManager.ABOVE,
                    HintManager.HIDE_BY_ANY_KEY or HintManager.HIDE_BY_TEXT_CHANGE or HintManager.HIDE_BY_SCROLLING,
                    HINT_MILLIS,
                    false,
                )
            }, project.disposed)
        }
    }
}

/**
 * Passes on a formatted text equal to the request's as null, "nothing to apply", and calls [onUnchanged].
 * The platform otherwise replaces the document with it, and Document.setText counts as a change even when the
 * text is the same: the file stays unsaved, VCS-modified, until the next save. LSP4IJ answers an empty edit
 * list that way.
 */
internal class SkipUnchanged(
    private val request: AsyncFormattingRequest,
    private val onUnchanged: () -> Unit = {},
) : AsyncFormattingRequest by request {

    /** Captured up front: the document may have moved on by the time the server answers. */
    private val original = request.documentText

    override fun onTextReady(updatedText: String?) {
        if (updatedText == original) {
            request.onTextReady(null)
            onUnchanged()
        } else {
            request.onTextReady(updatedText)
        }
    }
}
