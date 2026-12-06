package com.vaderdev.teal

import com.intellij.application.options.colors.highlighting.HighlightData
import com.intellij.application.options.colors.highlighting.HighlightsExtractor
import com.vaderdev.teal.TealColorSettingsPage.Companion.DEMO
import com.vaderdev.teal.TealColorSettingsPage.Companion.DESCRIPTORS
import com.vaderdev.teal.TealColorSettingsPage.Companion.TAGS
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Runs the preview through the IDE's own tag parser, the way the Color Scheme page does. */
class TealColorSettingsPageTest {

    private val highlights = mutableListOf<HighlightData>()
    private val text = HighlightsExtractor(TAGS).extractHighlights(DEMO, highlights)

    @Test
    fun `every tag in the preview is consumed`() {
        assertFalse(Regex("</?(${TAGS.keys.joinToString("|")})>").containsMatchIn(text), text)
        assertTrue("metatable<Player>" in text, text)
    }

    @Test
    fun `every listed key shows in the preview`() {
        val shown = highlights.map { it.highlightKey }.toSet()
        DESCRIPTORS.forEach { assertTrue(it.key in shown, "${it.displayName} not in the preview") }
    }
}
