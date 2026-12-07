package com.vaderdev.teal

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate.Result
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiFile

/**
 * Enter between a bracket pair opens an empty line inside it: `{|}` -> `{`, `|`, `}` on three lines.
 * The Teal server then indents both lines below the opener.
 */
class TealEnterBetweenBracketsHandler : EnterHandlerDelegateAdapter() {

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
        if (offset == 0 || offset >= text.length || BRACKET_PAIRS[text[offset - 1]] != text[offset]) return Result.Continue
        if (editor.textMateScopeAt(offset - 1)?.isCommentOrString() == true) return Result.Continue
        // The closer goes first, at the caret line's indent: the Enter itself still inserts at the caret, and
        // the closer's line keeps a sensible indent when the server doesn't answer in time.
        val lineStart = document.getLineStartOffset(document.getLineNumber(offset))
        val indent = text.subSequence(lineStart, offset).takeWhile { it == ' ' || it == '\t' }
        document.insertString(offset, "\n$indent")
        return Result.Continue
    }

    private companion object {
        val BRACKET_PAIRS = mapOf('(' to ')', '{' to '}', '[' to ']')
    }
}
