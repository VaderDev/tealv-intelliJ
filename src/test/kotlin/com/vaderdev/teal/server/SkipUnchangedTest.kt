package com.vaderdev.teal.server

import com.intellij.formatting.FormattingContext
import com.intellij.formatting.service.AsyncFormattingRequest
import com.intellij.openapi.util.TextRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

class SkipUnchangedTest {

    private class Request(var text: String) : AsyncFormattingRequest {
        val results = mutableListOf<String?>()
        override fun getDocumentText() = text
        override fun onTextReady(updatedText: String?) {
            results += updatedText
        }
        override fun getIOFile(): File? = null
        override fun getFormattingRanges(): List<TextRange> = emptyList()
        override fun canChangeWhitespaceOnly() = true
        override fun isQuickFormat() = false
        override fun getContext(): FormattingContext = throw UnsupportedOperationException()
        override fun onError(title: String, message: String) = throw UnsupportedOperationException()
        override fun onError(title: String, message: String, offset: Int) = throw UnsupportedOperationException()
    }

    private var unchanged = 0

    @Test
    fun `an unchanged text is nothing to apply`() {
        val request = Request("local x = 1\n")
        SkipUnchanged(request) { unchanged++ }.onTextReady("local x = 1\n")
        assertEquals(listOf(null), request.results)
        assertEquals(1, unchanged)
    }

    @Test
    fun `a changed text and null pass through`() {
        val request = Request("local x  = 1\n")
        val skipping = SkipUnchanged(request) { unchanged++ }
        skipping.onTextReady("local x = 1\n")
        skipping.onTextReady(null)
        assertEquals(listOf("local x = 1\n", null), request.results)
        assertEquals(0, unchanged)
    }

    @Test
    fun `compares with the text the request started from`() {
        val request = Request("local x = 1\n")
        val skipping = SkipUnchanged(request)
        request.text = "local x = 12\n"
        skipping.onTextReady("local x = 1\n")
        assertEquals(listOf(null), request.results)
    }
}
