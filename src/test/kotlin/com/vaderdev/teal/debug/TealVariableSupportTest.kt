package com.vaderdev.teal.debug

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.xdebugger.frame.presentation.XValuePresentation
import org.eclipse.lsp4j.debug.Variable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture

class TealVariableSupportTest {

    private val support = TealVariableSupport({ _, _, _ -> CompletableFuture.completedFuture(null) })

    @Test
    fun `every value shows its type, strings numbers and booleans keep their own rendering`() {
        // emmylua_dap's evaluate answers: the value as Lua prints it, a string in quotes
        val answers = listOf(
            "\"north\"" to "string", "true" to "boolean", "nil" to "nil", "function(a, b)" to "function",
        )
        assertEquals(
            listOf("{string} string:north", "{boolean} keyword:true", "{nil} value:nil", "{function} value:function(a, b)"),
            answers.map { (value, type) -> shown(Variable().also { it.value = value; it.type = type }) },
        )
    }

    @Test
    fun `a number printed without fraction or exponent is an integer`() {
        val answers = listOf("399", "-7", "432.0", "1.5e-3", "1e+20", "inf", "-nan")
        assertEquals(
            listOf(
                "{integer} number:399", "{integer} number:-7", "{number} number:432.0", "{number} number:1.5e-3",
                "{number} number:1e+20", "{number} number:inf", "{number} number:-nan",
            ),
            answers.map { value -> shown(Variable().also { it.value = value; it.type = "number" }) },
        )
    }

    @Test
    fun `a table keeps emmy_core's address and size`() {
        // The address tells two tables of equal size apart; Linux and macOS hosts double the "0x", MSVC's don't
        val answers = listOf("table(0x0x29113c0, size = 3)", "table(0x000001A2B3C4D5E0, size = 0)")
        assertEquals(
            listOf("{table} value:table(0x0x29113c0, size = 3)", "{table} value:table(0x000001A2B3C4D5E0, size = 0)"),
            answers.map { value -> shown(Variable().also { it.value = value; it.type = "table" }) },
        )
    }

    @Test
    fun `a value without a type shows none`() {
        assertEquals("value:7", shown(Variable().also { it.value = "7" }))
    }

    private fun shown(variable: Variable): String {
        val presentation = support.getValuePresentation(variable)
        val rendered = Recorder().also { presentation.renderValue(it) }.text
        // The IDE prints no braces for an empty type, LSP4IJ's for a variable without one
        return listOfNotNull(presentation.type?.takeIf { it.isNotEmpty() }?.let { "{$it}" }, rendered).joinToString(" ")
    }

    /** Renders as "kind:text", so a test sees which styling a value got. */
    private class Recorder : XValuePresentation.XValueTextRenderer {
        var text = ""

        override fun renderValue(value: String) { text += "value:$value" }
        override fun renderStringValue(value: String) { text += "string:$value" }
        override fun renderNumericValue(value: String) { text += "number:$value" }
        override fun renderKeywordValue(value: String) { text += "keyword:$value" }
        override fun renderValue(value: String, key: TextAttributesKey) { text += "value:$value" }
        override fun renderStringValue(value: String, additionalSpecialCharsToHighlight: String?, maxLength: Int) {
            text += "string:$value"
        }
        override fun renderComment(comment: String) { text += "comment:$comment" }
        override fun renderSpecialSymbol(symbol: String) { text += "symbol:$symbol" }
        override fun renderError(error: String) { text += "error:$error" }
    }
}
