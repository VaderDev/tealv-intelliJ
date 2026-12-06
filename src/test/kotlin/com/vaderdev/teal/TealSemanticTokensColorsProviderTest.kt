package com.vaderdev.teal

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as Colors
import com.vaderdev.teal.TealSemanticTokensColorsProvider.Companion.colorFor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TealSemanticTokensColorsProviderTest {

    @Test
    fun `each token kind gets its Language Defaults key`() {
        assertEquals(Colors.LOCAL_VARIABLE, colorFor("variable", listOf("declaration")))
        assertEquals(Colors.CONSTANT, colorFor("variable", listOf("readonly")))
        assertEquals(Colors.GLOBAL_VARIABLE, colorFor("variable", listOf("global")))
        assertEquals(Colors.PARAMETER, colorFor("parameter", listOf("declaration")))
        assertEquals(Colors.INSTANCE_FIELD, colorFor("property", emptyList()))
        assertEquals(Colors.FUNCTION_DECLARATION, colorFor("method", listOf("declaration")))
        assertEquals(Colors.FUNCTION_CALL, colorFor("function", emptyList()))
        assertEquals(Colors.CLASS_NAME, colorFor("class", listOf("declaration")))
        assertEquals(Colors.CLASS_REFERENCE, colorFor("class", emptyList()))
        assertEquals(Colors.CLASS_NAME, colorFor("enum", listOf("declaration")))
        assertEquals(Colors.CLASS_REFERENCE, colorFor("type", emptyList()))
        assertEquals(Colors.INTERFACE_NAME, colorFor("interface", emptyList()))
        assertEquals(Colors.KEYWORD, colorFor("keyword", emptyList()))
    }

    @Test
    fun `built-in types and the standard library get Teal's own keys, whatever the library item's kind`() {
        assertEquals(TealColors.STANDARD_LIBRARY, colorFor("function", listOf("global", "defaultLibrary")))
        assertEquals(TealColors.STANDARD_LIBRARY, colorFor("variable", listOf("global", "defaultLibrary")))
        assertEquals(TealColors.BUILTIN_TYPE, colorFor("type", listOf("defaultLibrary")))
    }
}
