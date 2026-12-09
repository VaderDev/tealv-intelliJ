package com.vaderdev.teal.debug

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.concurrency.AppExecutorUtil
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.vaderdev.teal.TealLanguageServerFactory
import com.vaderdev.teal.server.BreakpointLinesParams
import com.vaderdev.teal.server.BreakpointTarget
import com.vaderdev.teal.server.EvaluatableExpression
import com.vaderdev.teal.server.EvaluatableExpressionParams
import com.vaderdev.teal.server.TealLanguageServer
import org.eclipse.lsp4j.Position
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/**
 * The project's Teal server as the debugger asks it, started if needed: a session debugging only `.lua` files opens
 * no `.tl` file that would. Every request carries the text as the editor has it, so a breakpoint lands where the
 * gutter shows it before a save, and a hover matches what is on screen.
 */
class TealDebugServer(private val project: Project) : BreakpointPlacer, ExpressionLocator {

    override fun place(path: String, lines: List<Int>): CompletableFuture<List<BreakpointTarget>?> =
        CompletableFuture.supplyAsync({ textOf(path) }, AppExecutorUtil.getAppExecutorService())
            .thenCompose { text ->
                if (text == null) return@thenCompose CompletableFuture.completedFuture(null)
                request { it.breakpointLines(BreakpointLinesParams(Path.of(path).toUri().toString(), text, lines)) }
            }

    override fun locate(uri: String, text: String, position: Position): CompletableFuture<EvaluatableExpression?> =
        request { it.evaluatableExpression(EvaluatableExpressionParams(uri, text, position)) }

    private fun <T> request(send: (TealLanguageServer) -> CompletableFuture<T?>): CompletableFuture<T?> =
        LanguageServerManager.getInstance(project).getLanguageServer(TealLanguageServerFactory.SERVER_ID)
            .thenCompose { item -> item?.initializedServer ?: CompletableFuture.completedFuture(null) }
            .thenCompose { server ->
                val teal = server as? TealLanguageServer ?: return@thenCompose CompletableFuture.completedFuture(null)
                send(teal)
            }

    // A file outside the IDE's view (not under a content root) is read from disk
    private fun textOf(path: String): String? =
        ReadAction.nonBlocking<String?> {
            LocalFileSystem.getInstance().findFileByPath(path)?.let { FileDocumentManager.getInstance().getDocument(it)?.text }
        }.executeSynchronously() ?: runCatching { Files.readString(Path.of(path)) }.getOrNull()
}
