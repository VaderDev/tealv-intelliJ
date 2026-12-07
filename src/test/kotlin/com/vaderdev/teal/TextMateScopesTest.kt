package com.vaderdev.teal

import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateScope
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextMateScopesTest {

    private fun scope(vararg names: String): TextMateScope =
        names.fold(TextMateScope.EMPTY) { parent, name -> parent.add(name) }

    @Test
    fun `comments and strings count, nested scopes included`() {
        assertTrue(scope("source.teal", "comment.teal").isCommentOrString())
        assertTrue(scope("source.teal", "comment.block.teal").isCommentOrString())
        assertTrue(scope("source.teal", "string.quoted.double.teal").isCommentOrString())
        assertTrue(scope("source.teal", "string.multiline.teal", "punctuation.definition.string.begin.teal").isCommentOrString())
    }

    @Test
    fun `identifiers, keywords and names do not`() {
        assertFalse(scope("source.teal").isCommentOrString())
        assertFalse(scope("source.teal", "keyword.local.teal").isCommentOrString())
        assertFalse(scope("source.teal", "entity.name.function.teal").isCommentOrString())
        assertFalse(scope("source.teal", "support.stringlike.teal").isCommentOrString())
    }
}
