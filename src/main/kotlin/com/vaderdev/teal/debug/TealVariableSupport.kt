package com.vaderdev.teal.debug

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.progress.util.ProgressIndicatorUtils
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.xdebugger.evaluation.ExpressionInfo
import com.intellij.xdebugger.frame.presentation.XValuePresentation
import com.redhat.devtools.lsp4ij.LSPIJUtils
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterVariableSupport
import com.vaderdev.teal.server.EvaluatableExpression
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.debug.Variable
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Says which expression a hover at [position] of [text] evaluates; completes with null for none. */
fun interface ExpressionLocator {
    fun locate(uri: String, text: String, position: Position): CompletableFuture<EvaluatableExpression?>
}

/**
 * Debugger values as `.tl` and `.lua` files need them. A hover evaluates what [locator] finds under the mouse:
 * whole literals and name chains, not LSP4IJ's word under it (`"north"` became the global `north`). Every value
 * shows its type in front, `{integer} 399` too; LSP4IJ drops the type of strings, numbers and booleans.
 */
class TealVariableSupport(
    private val locator: ExpressionLocator,
    private val timeout: Duration = Duration.ofSeconds(1),
) : DebugAdapterVariableSupport() {

    // Runs in a non-blocking read action off the EDT; the wait gives way to a write action
    override fun getExpressionInfo(
        project: Project,
        file: VirtualFile,
        document: Document,
        offset: Int,
        sideEffectsAllowed: Boolean,
    ): ExpressionInfo? {
        val answer = try {
            locator.locate(LSPIJUtils.toUriAsString(file), document.text, LSPIJUtils.toPosition(offset, document))
        } catch (e: Exception) {
            CompletableFuture.failedFuture(e)
        }
        val found = ProgressIndicatorUtils.awaitWithCheckCanceled(
            answer.completeOnTimeout(null, timeout.toMillis(), TimeUnit.MILLISECONDS).exceptionally { failure ->
                LOG.debug("no hover expression in ${file.path}", failure)
                null
            },
        ) ?: return null
        val range = LSPIJUtils.toTextRange(found.range, document) ?: return null
        return ExpressionInfo(range, found.expression)
    }

    override fun getValuePresentation(variable: Variable): XValuePresentation {
        val shown = super.getValuePresentation(variable)
        val type = typeName(variable) ?: return shown
        return Typed(shown, type)
    }

    // emmy_core's "table(0x0x29113c0, size = 3)": the address is noise (doubled "0x" where the C++ runtime prints
    // its own), the size is what tells tables apart at a glance
    override fun formatValue(variable: Variable): String {
        val value = super.formatValue(variable)
        if (variable.type != "table") return value
        return TABLE_VALUE.matchEntire(value)?.let { "size = ${it.groupValues[1]}" } ?: value
    }

    /**
     * Lua's type name, but `integer` for a number printed without fraction or exponent, as Teal names it: on Lua
     * 5.3+ that is math.type's integer (a float prints "432.0"); on 5.1 and LuaJIT, where all numbers are floats,
     * an integral one.
     */
    private fun typeName(variable: Variable): String? {
        val type = variable.type?.takeIf { it.isNotBlank() } ?: return null
        return if (type == "number" && INTEGER_VALUE.matches(variable.value.orEmpty())) "integer" else type
    }

    /** [shown] with [type] in front, as `{type} value`. */
    private class Typed(private val shown: XValuePresentation, private val type: String) : XValuePresentation() {
        override fun renderValue(renderer: XValueTextRenderer) = shown.renderValue(renderer)

        override fun getType(): String = type

        override fun getSeparator(): String = shown.separator

        override fun isShowName(): Boolean = shown.isShowName

        override fun isAsync(): Boolean = shown.isAsync
    }

    private companion object {
        val LOG = Logger.getInstance(TealVariableSupport::class.java)

        val INTEGER_VALUE = Regex("-?\\d+")

        // MSVC prints a pointer without "0x", so Windows hosts send it once
        val TABLE_VALUE = Regex("table\\(0x(?:0x)?\\p{XDigit}+, size = (\\d+)\\)")
    }
}
