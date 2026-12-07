package com.vaderdev.teal

import com.intellij.psi.PsiElement
import com.intellij.spellchecker.tokenizer.SpellcheckingStrategy
import com.intellij.spellchecker.tokenizer.Tokenizer
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType

/**
 * Spell-checks only comments and strings in `.tl` files. The TextMate
 * plugin's own strategy checks every token of a TextMate file, so identifiers
 * like `BobTheBerserker` were flagged as typos. Each token of a `.tl` file
 * carries its grammar scope (`comment.teal`, `string.quoted.double.teal`...),
 * which is what decides here. Other TextMate files keep the default behavior.
 */
class TealSpellcheckingStrategy : SpellcheckingStrategy() {

    override fun isMyContext(element: PsiElement): Boolean =
        element.containingFile?.name?.endsWith(".tl") == true

    override fun getTokenizer(element: PsiElement): Tokenizer<*> {
        val type = element.node?.elementType as? TextMateElementType ?: return EMPTY_TOKENIZER
        return if (type.scope.isCommentOrString()) TEXT_TOKENIZER else EMPTY_TOKENIZER
    }
}
