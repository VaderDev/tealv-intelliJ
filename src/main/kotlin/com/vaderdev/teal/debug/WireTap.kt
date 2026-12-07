package com.vaderdev.teal.debug

import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import java.util.function.UnaryOperator

/** Watches or rewrites the DAP messages between LSP4IJ and the debug adapter; a direction left alone passes. */
interface WireTap {
    /** Wraps the consumer of messages to the adapter. */
    fun outgoing(next: MessageConsumer): MessageConsumer = next

    /** Wraps the consumer of the adapter's messages. */
    fun incoming(next: MessageConsumer): MessageConsumer = next
}

/**
 * A launcher's message wrapper: LSP4IJ's [wrapper] plus [taps], the first tap nearest the wire both ways.
 * [wrapper] (LSP4IJ's trace) sits nearer still, so the trace shows what the adapter got and answered.
 */
fun tapping(wrapper: UnaryOperator<MessageConsumer>, vararg taps: WireTap): UnaryOperator<MessageConsumer> =
    // lsp4j applies it to the outgoing stream and to the incoming endpoint
    UnaryOperator { consumer ->
        if (consumer is RemoteEndpoint) {
            wrapper.apply(taps.fold<WireTap, MessageConsumer>(consumer) { next, tap -> tap.incoming(next) })
        } else {
            taps.fold(wrapper.apply(consumer)) { next, tap -> tap.outgoing(next) }
        }
    }
