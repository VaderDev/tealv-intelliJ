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
import com.vaderdev.teal.server.TealLanguageServer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/**
 * Asks the project's Teal server where breakpoints stop, starting it if needed: a session debugging only `.lua`
 * files opens no `.tl` file that would. The server gets the text as the editor has it, so a breakpoint lands where
 * the gutter shows it before a save.
 */
class TealServerPlacer(private val project: Project) : BreakpointPlacer {

    override fun place(path: String, lines: List<Int>): CompletableFuture<List<BreakpointTarget>?> =
        CompletableFuture.supplyAsync({ textOf(path) }, AppExecutorUtil.getAppExecutorService())
            .thenCompose { text ->
                if (text == null) return@thenCompose CompletableFuture.completedFuture(null)
                LanguageServerManager.getInstance(project).getLanguageServer(TealLanguageServerFactory.SERVER_ID)
                    .thenCompose { item -> item?.initializedServer ?: CompletableFuture.completedFuture(null) }
                    .thenCompose { server ->
                        val teal = server as? TealLanguageServer ?: return@thenCompose CompletableFuture.completedFuture(null)
                        teal.breakpointLines(BreakpointLinesParams(Path.of(path).toUri().toString(), text, lines))
                    }
            }

    // A file outside the IDE's view (not under a content root) is read from disk
    private fun textOf(path: String): String? =
        ReadAction.nonBlocking<String?> {
            LocalFileSystem.getInstance().findFileByPath(path)?.let { FileDocumentManager.getInstance().getDocument(it)?.text }
        }.executeSynchronously() ?: runCatching { Files.readString(Path.of(path)) }.getOrNull()
}
