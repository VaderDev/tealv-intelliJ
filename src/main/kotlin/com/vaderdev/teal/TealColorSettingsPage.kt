package com.vaderdev.teal

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as Colors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import javax.swing.Icon

/**
 * Settings | Editor | Color Scheme | Teal. Lists only [TealColors]; everything else in .tl files follows
 * Language Defaults. The preview is all tags: Teal has no lexer on the plugin side, so the Language Defaults
 * keys are tagged too, to show the Teal keys among the colors they sit next to.
 */
class TealColorSettingsPage : ColorSettingsPage {

    override fun getDisplayName(): String = "Teal"

    override fun getIcon(): Icon = TealIcons.FILE

    override fun getHighlighter(): SyntaxHighlighter = PlainSyntaxHighlighter()

    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = DESCRIPTORS

    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY

    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> = TAGS

    override fun getDemoText(): String = DEMO

    companion object {
        val DESCRIPTORS = arrayOf(
            AttributesDescriptor("Built-in type", TealColors.BUILTIN_TYPE),
            AttributesDescriptor("Standard library", TealColors.STANDARD_LIBRARY),
        )

        val TAGS: Map<String, TextAttributesKey> = mapOf(
            "builtin" to TealColors.BUILTIN_TYPE,
            "std" to TealColors.STANDARD_LIBRARY,
            "kw" to Colors.KEYWORD,
            "str" to Colors.STRING,
            "class" to Colors.CLASS_NAME,
            "ref" to Colors.CLASS_REFERENCE,
            "field" to Colors.INSTANCE_FIELD,
            "fn" to Colors.FUNCTION_DECLARATION,
            "call" to Colors.FUNCTION_CALL,
            "param" to Colors.PARAMETER,
            "local" to Colors.LOCAL_VARIABLE,
        )

        val DEMO = """
            <kw>local</kw> <local>json</local> = <kw>require</kw>(<str>"json"</str>)

            <kw>local</kw> <kw>record</kw> <class>Player</class>
               <field>name</field>: <builtin>string</builtin>
               <field>scores</field>: {<builtin>string</builtin>:<builtin>integer</builtin>}
            <kw>end</kw>

            <kw>local</kw> <local>Player_mt</local>: <builtin>metatable</builtin><<ref>Player</ref>> = { <field>__index</field> = <ref>Player</ref> }

            <kw>local</kw> <kw>function</kw> <fn>new</fn>(<param>name</param>: <builtin>string</builtin>): <ref>Player</ref>
               <kw>return</kw> <std>setmetatable</std>({ <field>name</field> = <param>name</param>, <field>scores</field> = {} }, <local>Player_mt</local>)
            <kw>end</kw>

            <kw>local</kw> <kw>function</kw> <fn>describe</fn>(<param>players</param>: {<ref>Player</ref>}): <builtin>string</builtin>
               <kw>local</kw> <local>lines</local>: {<builtin>string</builtin>} = {}
               <kw>for</kw> <local>_</local>, <local>p</local> <kw>in</kw> <std>ipairs</std>(<param>players</param>) <kw>do</kw>
                  <std>table</std>.<call>insert</call>(<local>lines</local>, <std>string</std>.<call>format</call>(<str>"%s"</str>, <local>p</local>.<field>name</field>))
               <kw>end</kw>
               <kw>return</kw> <std>table</std>.<call>concat</call>(<local>lines</local>, <str>", "</str>)
            <kw>end</kw>
        """.trimIndent()
    }
}
