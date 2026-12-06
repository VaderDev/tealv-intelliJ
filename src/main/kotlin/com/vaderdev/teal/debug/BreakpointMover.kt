package com.vaderdev.teal.debug

import com.intellij.openapi.diagnostic.Logger
import com.vaderdev.teal.server.BreakpointTarget
import org.eclipse.lsp4j.debug.Breakpoint
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetBreakpointsResponse
import org.eclipse.lsp4j.debug.SourceBreakpoint
import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import org.eclipse.lsp4j.jsonrpc.debug.messages.DebugResponseMessage
import org.eclipse.lsp4j.jsonrpc.messages.Message
import org.eclipse.lsp4j.jsonrpc.messages.RequestMessage
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.UnaryOperator

/** Says where breakpoints on [lines] of the file at [path] stop; completes with null when it can't tell. */
fun interface BreakpointPlacer {
    fun place(path: String, lines: List<Int>): CompletableFuture<List<BreakpointTarget>?>
}

/**
 * Moves breakpoints off lines that never run, on the wire between LSP4IJ and the debug adapter: emmylua_dap
 * and emmy_core match lines exactly, so a breakpoint on a blank line would never be hit. An outgoing
 * `setBreakpoints` goes out with the lines [placer] gives, without the ones that can't stop anywhere; its
 * response is expanded back to the breakpoints LSP4IJ asked for. When the placer can't answer in [timeout],
 * the request goes out as it was.
 */
class BreakpointMover(private val placer: BreakpointPlacer, private val timeout: Duration = Duration.ofSeconds(2)) {

    /** Requests sent with moved lines, by request id (the response's `request_seq`). */
    private val moves = ConcurrentHashMap<String, BreakpointMove>()

    /** The last outgoing message's send; each message waits for the one before, so a held request keeps its place. */
    private var sent: CompletableFuture<Void?> = CompletableFuture.completedFuture(null)
    private val sendOrder = Any()

    private val failureLogged = AtomicBoolean()

    /**
     * Wraps the consumers of a launcher the way [wrapper] does, plus the move. lsp4j applies it to the outgoing
     * stream and to the incoming endpoint; the trace then shows what the adapter got and answered.
     */
    fun wrapping(wrapper: UnaryOperator<MessageConsumer>): UnaryOperator<MessageConsumer> = UnaryOperator { consumer ->
        if (consumer is RemoteEndpoint) wrapper.apply(incoming(consumer)) else outgoing(wrapper.apply(consumer))
    }

    // Never blocks: `setBreakpoints` may be sent from the EDT.
    internal fun outgoing(next: MessageConsumer) = MessageConsumer { message ->
        val ready = prepare(message)
        synchronized(sendOrder) {
            sent = sent.thenCombine(ready) { _, prepared -> prepared }.thenAccept { send(next, it) }
        }
    }

    internal fun incoming(next: MessageConsumer) = MessageConsumer { message ->
        val response = message as? DebugResponseMessage
        val move = response?.responseId?.let(moves::remove)
        val result = response?.result
        if (move != null && result is SetBreakpointsResponse) response.result = move.expand(result)
        next.consume(message)
    }

    private fun prepare(message: Message): CompletableFuture<Message> {
        val unchanged = CompletableFuture.completedFuture(message)
        val request = message as? RequestMessage ?: return unchanged
        if (request.method != "setBreakpoints") return unchanged
        val arguments = request.params as? SetBreakpointsArguments ?: return unchanged
        val path = arguments.source?.path ?: return unchanged
        val requested = arguments.breakpoints?.takeIf { it.isNotEmpty() } ?: return unchanged
        val targets = try {
            placer.place(path, requested.map { it.line })
        } catch (e: Exception) {
            CompletableFuture.failedFuture(e)
        }
        return targets
            .completeOnTimeout(null, timeout.toMillis(), TimeUnit.MILLISECONDS)
            .exceptionally { failure ->
                logFailure("asking where breakpoints of $path stop failed", failure)
                null
            }
            .thenApply { placed ->
                val move = placed?.let { BreakpointMove.of(arguments, it) }
                if (move == null) {
                    logFailure("breakpoints of $path sent unmoved: no usable answer ($placed)", null)
                } else {
                    moves[request.id] = move
                    // A copy: LSP4IJ matches the response against its own arguments object
                    request.params = move.wire
                }
                message
            }
    }

    private fun send(next: MessageConsumer, message: Message) {
        try {
            next.consume(message)
        } catch (e: Exception) {
            // The caller can't see it: the message may go out after its call returned
            logger.warn("could not send $message", e)
        }
    }

    private fun logFailure(what: String, failure: Throwable?) {
        if (failureLogged.compareAndSet(false, true)) logger.warn(what, failure) else logger.debug(what, failure)
    }

    private companion object {
        val logger = Logger.getInstance(BreakpointMover::class.java)
    }
}

/** One `setBreakpoints` request as it goes out: [wire] carries the moved lines and lacks the refused breakpoints. */
internal class BreakpointMove private constructor(val wire: SetBreakpointsArguments, private val slots: List<Slot>) {

    /** What became of one requested breakpoint. */
    private sealed interface Slot {
        /** Sent as [index] of the wire breakpoints, on [line]. */
        data class Sent(val index: Int, val line: Int) : Slot

        /** Not sent; reported unverified on the [line] it was requested at. */
        data class Refused(val line: Int, val message: String) : Slot
    }

    /** The adapter's answer for [wire], one breakpoint per requested one again, in request order. */
    fun expand(response: SetBreakpointsResponse): SetBreakpointsResponse {
        val answered = response.breakpoints ?: return response
        // Not an answer to what was sent; LSP4IJ gets it as it is
        if (answered.size != wire.breakpoints.size) return response
        return SetBreakpointsResponse().apply {
            breakpoints = slots.map { slot ->
                when (slot) {
                    is Slot.Sent -> answered[slot.index].apply { if (line == null) line = slot.line }
                    is Slot.Refused -> Breakpoint().apply {
                        isVerified = false
                        message = slot.message
                        source = wire.source
                        line = slot.line
                    }
                }
            }.toTypedArray()
        }
    }

    companion object {
        /** Null when [targets] doesn't answer [request] breakpoint for breakpoint. */
        fun of(request: SetBreakpointsArguments, targets: List<BreakpointTarget>): BreakpointMove? {
            val requested = request.breakpoints ?: return null
            if (targets.size != requested.size) return null
            val sent = mutableListOf<SourceBreakpoint>()
            val slots = requested.zip(targets) { breakpoint, target ->
                val message = target.message
                if (target.line == null && message != null) {
                    Slot.Refused(breakpoint.line, message)
                } else {
                    val line = target.line?.takeIf { it > 0 } ?: breakpoint.line
                    sent += if (line == breakpoint.line) breakpoint else breakpoint.movedTo(line)
                    Slot.Sent(sent.size - 1, line)
                }
            }
            // Without DAP's deprecated `lines`, which `breakpoints` supersedes: it would carry the unmoved lines
            val wire = SetBreakpointsArguments().apply {
                source = request.source
                breakpoints = sent.toTypedArray()
                sourceModified = request.sourceModified
            }
            return BreakpointMove(wire, slots)
        }

        // The column belonged to the old line
        private fun SourceBreakpoint.movedTo(target: Int) = SourceBreakpoint().also {
            it.line = target
            it.condition = condition
            it.hitCondition = hitCondition
            it.logMessage = logMessage
        }
    }
}
