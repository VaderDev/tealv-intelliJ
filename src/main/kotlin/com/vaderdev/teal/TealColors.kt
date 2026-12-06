package com.vaderdev.teal

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as Colors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey

/**
 * Teal's own color keys, listed under Settings | Editor | Color Scheme | Teal. Only for what Language Defaults
 * covers but leaves unstyled in Darcula and Dark; each falls back to its Language Defaults key, and
 * resources/colorSchemes holds the shipped colors.
 */
object TealColors {
    val BUILTIN_TYPE: TextAttributesKey = createTextAttributesKey("TEAL_BUILTIN_TYPE", Colors.PREDEFINED_SYMBOL)
    val STANDARD_LIBRARY: TextAttributesKey = createTextAttributesKey("TEAL_STANDARD_LIBRARY", Colors.PREDEFINED_SYMBOL)
}
