package com.vaderdev.teal

import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.text.StringUtil
import com.vaderdev.teal.TealLuaRuntime.Failure
import com.vaderdev.teal.TealLuaRuntime.Result
import java.io.File

/**
 * Wording for [TealLuaRuntime] results: the notification, the LSP console and the settings page.
 * Plain text with `backticks` around commands; [html] turns those into code spans.
 */
internal object TealLuaMessages {

    private const val SETTINGS_LOCATION = "Settings | Languages & Frameworks | Teal"

    fun title(failed: Result.Failed): String = when (failed) {
        is Result.LuaMissing -> "Lua not found"
        is Result.Unusable -> when (failed.failures.first()) {
            is Failure.NotRunnable -> "Lua can't be run"
            is Failure.CheckFailed -> "The Teal server can't start"
        }
    }

    /** One line on what resolution yields. */
    fun summary(result: Result): String = when (result) {
        is Result.Found -> File(result.runtime.lua).let { "${it.name} at ${it.parent}: ${result.runtime.check}" }
        is Result.LuaMissing ->
            "No Lua interpreter on PATH" + if (result.loginShell) " or the login shell's PATH" else ""
        is Result.Unusable -> {
            val others = result.failures.map { it.lua }.distinct().size - 1
            describe(result.failures.first()) + when (others) {
                0 -> ""
                1 -> " (1 more interpreter tried)"
                else -> " ($others more interpreters tried)"
            }
        }
    }

    /** The notification body: what failed and how to fix it, kept short. */
    fun balloon(failed: Result.Failed): String = html("${summary(failed)}. ${fix(failed)}")

    /** The full account, for the LSP console: everything searched or tried. */
    fun details(failed: Result.Failed): String = buildString {
        appendLine("${title(failed)}: ${summary(failed)}.")
        when (failed) {
            is Result.LuaMissing -> {
                append("Searched for ${failed.names.joinToString(", ")} in ")
                appendLine(if (failed.loginShell) "PATH and the login shell's PATH:" else "PATH:")
                failed.directories.ifEmpty { listOf("(PATH is empty)") }.forEach { appendLine("  $it") }
            }
            is Result.Unusable -> {
                appendLine("Tried:")
                failed.failures.map(::describe).distinct().forEach { appendLine("  $it") }
            }
        }
        append(fix(failed))
    }

    /** [details] for a tooltip. */
    fun detailsHtml(failed: Result.Failed): String = "<html>${html(details(failed))}</html>"

    private fun describe(failure: Failure): String = when (failure) {
        is Failure.NotRunnable -> "${failure.lua} can't be run: ${failure.reason}"
        is Failure.CheckFailed -> "${failure.lua} can't run the Teal server: ${failure.error}"
    }

    private fun fix(failed: Result.Failed): String {
        val remedy = when (failed) {
            is Result.LuaMissing -> "${installLua()} and restart the IDE."
            is Result.Unusable -> when (failed.failures.first()) {
                is Failure.NotRunnable -> "Check that the interpreter runs."
                // The server's own error already says what to change.
                is Failure.CheckFailed -> null
            }
        }
        return listOfNotNull(remedy, "The Lua interpreter and the tl library can be set in $SETTINGS_LOCATION.")
            .joinToString(" ")
    }

    private fun installLua(): String = when {
        SystemInfo.isMac -> "Install Lua (`brew install lua`)"
        SystemInfo.isWindows -> "Install Lua"
        else -> "Install Lua with your distribution's package manager"
    }

    private val command = Regex("`([^`]+)`")

    private fun html(text: String): String =
        StringUtil.escapeXmlEntities(text).replace(command, "<code>$1</code>").replace("\n", "<br>")
}
