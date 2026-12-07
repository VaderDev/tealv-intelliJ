package com.vaderdev.teal

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate.Result
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiFile

/**
 * Leaves a line below the one Enter opens, for what the Teal server puts after the caret: LSP4IJ moves the
 * caret past any on-type edit starting at it. Between braces the closer moves there (`{|}` -> `{`, `|`, `}`
 * on three lines); at the end of the text an empty line does, for the `end` the server adds below a block's
 * header. Parentheses and index brackets stay unsplit: their closer hugs the last argument (`f(\n        |)`).
 */
class TealEnterHandler : EnterHandlerDelegateAdapter() {

    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): Result {
        if (!file.name.endsWith(".tl")) return Result.Continue
        val document = editor.document
        val text = document.charsSequence
        val offset = caretOffset.get()
        // Inserted at the caret, the Enter itself still goes before it.
        if (offset == text.length) {
            // Stays as a final line break when the server adds nothing.
            document.insertString(offset, "\n")
            return Result.Continue
        }
        if (offset == 0 || text[offset - 1] != '{' || text[offset] != '}') return Result.Continue
        if (editor.textMateScopeAt(offset - 1)?.isCommentOrString() == true) return Result.Continue
        // At the caret line's indent, so the closer's line stays sensible when the server doesn't answer in time.
        val lineStart = document.getLineStartOffset(document.getLineNumber(offset))
        val indent = text.subSequence(lineStart, offset).takeWhile { it == ' ' || it == '\t' }
        document.insertString(offset, "\n$indent")
        return Result.Continue
    }
}
