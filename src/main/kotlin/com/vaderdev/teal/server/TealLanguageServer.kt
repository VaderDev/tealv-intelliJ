package com.vaderdev.teal.server

import org.eclipse.lsp4j.jsonrpc.services.JsonNotification
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.eclipse.lsp4j.services.LanguageServer
import java.util.concurrent.CompletableFuture

/** The Teal server's own messages, beside the standard LSP ones. */
interface TealLanguageServer : LanguageServer {

    /** Where breakpoints on the given lines stop; null when the text doesn't parse. */
    @JsonRequest("teal/breakpointLines")
    fun breakpointLines(params: BreakpointLinesParams): CompletableFuture<List<@JvmSuppressWildcards BreakpointTarget>?>

    /** Brings the files requiring an open module up to its editor text; see [TealSettleNotifier]. */
    @JsonNotification("teal/settle")
    fun settle()
}

/** [text] as the editor has it, unsaved edits included; [lines] 1-based, in the order of the DAP request. */
data class BreakpointLinesParams(val uri: String, val text: String, val lines: List<Int>)

/** Where one breakpoint stops: [line] (maybe the requested one), or [message] saying why it can't stop anywhere. */
data class BreakpointTarget(val line: Int? = null, val message: String? = null)
