package com.vaderdev.teal

import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ex.EditorEx
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateScope

/** True if this scope or any scope enclosing it is a comment or a string. */
fun TextMateScope.isCommentOrString(): Boolean {
    var current: TextMateScope? = this
    while (current != null && !current.isEmpty) {
        val kind = current.scopeName?.toString().orEmpty().substringBefore('.')
        if (kind == "comment" || kind == "string") return true
        current = current.parent
    }
    return false
}

/** Grammar scope of the token holding the character at [offset]; null outside a TextMate-highlighted editor. */
fun Editor.textMateScopeAt(offset: Int): TextMateScope? =
    ((this as? EditorEx)?.highlighter?.createIterator(offset)?.tokenType as? TextMateElementType)?.scope
