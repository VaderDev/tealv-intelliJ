package com.vaderdev.teal.debug

import org.eclipse.lsp4j.jsonrpc.Endpoint
import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import org.eclipse.lsp4j.jsonrpc.debug.messages.DebugRequestMessage
import org.eclipse.lsp4j.jsonrpc.messages.Message
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture
import java.util.function.UnaryOperator

class WireTapTest {

    private val passed = mutableListOf<String>()

    private fun tap(name: String) = object : WireTap {
        override fun outgoing(next: MessageConsumer) = MessageConsumer { passed += "$name out"; next.consume(it) }
        override fun incoming(next: MessageConsumer) = MessageConsumer { passed += "$name in"; next.consume(it) }
    }

    private val trace = UnaryOperator<MessageConsumer> { next -> MessageConsumer { passed += "trace"; next.consume(it) } }

    @Test
    fun `the first tap is nearest the wire both ways, the trace nearer still`() {
        val wire = tapping(trace, tap("first"), tap("second"))
        val stream = MessageConsumer { passed += "stream" }
        val endpoint = object : RemoteEndpoint(stream, object : Endpoint {
            override fun request(method: String, parameter: Any?): CompletableFuture<*> = CompletableFuture.completedFuture(null)
            override fun notify(method: String, parameter: Any?) {}
        }) {
            override fun consume(message: Message) {
                passed += "endpoint"
            }
        }

        wire.apply(stream).consume(DebugRequestMessage())
        assertEquals(listOf("second out", "first out", "trace", "stream"), passed)

        passed.clear()
        wire.apply(endpoint).consume(DebugRequestMessage())
        assertEquals(listOf("trace", "second in", "first in", "endpoint"), passed)
    }
}
