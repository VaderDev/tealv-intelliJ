package com.vaderdev.teal.debug

import com.vaderdev.teal.server.BreakpointTarget
import org.eclipse.lsp4j.debug.Breakpoint
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetBreakpointsResponse
import org.eclipse.lsp4j.debug.Source
import org.eclipse.lsp4j.debug.SourceBreakpoint
import org.eclipse.lsp4j.debug.launch.DSPLauncher
import org.eclipse.lsp4j.debug.services.IDebugProtocolClient
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import org.eclipse.lsp4j.jsonrpc.Endpoint
import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import org.eclipse.lsp4j.jsonrpc.debug.messages.DebugNotificationMessage
import org.eclipse.lsp4j.jsonrpc.debug.messages.DebugRequestMessage
import org.eclipse.lsp4j.jsonrpc.debug.messages.DebugResponseMessage
import org.eclipse.lsp4j.jsonrpc.messages.Message
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.UnaryOperator

class BreakpointMoverTest {

    private val path = "/work/teal/shop/cart.tl"
    private val sent = mutableListOf<Message>()
    private val received = mutableListOf<Message>()
    private val asked = mutableListOf<List<Int>>()

    private fun mover(timeout: Duration = Duration.ofSeconds(2), answer: (List<Int>) -> CompletableFuture<List<BreakpointTarget>?>) =
        BreakpointMover(
            { file, lines ->
                assertEquals(path, file)
                asked += lines
                answer(lines)
            },
            timeout,
        )

    private fun answering(vararg targets: BreakpointTarget) = mover { CompletableFuture.completedFuture(targets.toList()) }

    private fun moved(line: Int) = BreakpointTarget(line = line)
    private fun refused(message: String) = BreakpointTarget(message = message)

    @Test
    fun `moved, refused and unchanged breakpoints, then the response expanded back`() {
        val mover = answering(moved(17), refused("type declaration, no code runs here"), moved(14))
        val request = setBreakpoints(3, 15, 2, 14)
        val original = request.params

        mover.outgoing(sent::add).consume(request)

        assertEquals(listOf(listOf(15, 2, 14)), asked)
        assertEquals(listOf(17, 14), wireLines(sent.single()))
        // LSP4IJ matches the response against its own arguments object
        assertEquals(listOf(15, 2, 14), (original as SetBreakpointsArguments).breakpoints.map { it.line })

        mover.incoming(received::add).consume(response(3, 17, 14))

        val answered = (received.single() as DebugResponseMessage).result as SetBreakpointsResponse
        assertEquals(listOf(17, 2, 14), answered.breakpoints.map { it.line })
        assertEquals(listOf(true, false, true), answered.breakpoints.map { it.isVerified })
        assertEquals("type declaration, no code runs here", answered.breakpoints[1].message)
        assertEquals(path, answered.breakpoints[1].source.path)
    }

    @Test
    fun `a collision leaves one breakpoint on the line, the other unverified with its reason`() {
        val mover = answering(refused("line 17 already has a breakpoint"), moved(17))

        mover.outgoing(sent::add).consume(setBreakpoints(4, 16, 17))
        mover.incoming(received::add).consume(response(4, 17))

        assertEquals(listOf(17), wireLines(sent.single()))
        val answered = ((received.single() as DebugResponseMessage).result as SetBreakpointsResponse).breakpoints
        assertEquals(listOf(16 to false, 17 to true), answered.map { it.line to it.isVerified })
        assertEquals("line 17 already has a breakpoint", answered[0].message)
    }

    @Test
    fun `a condition moves with its breakpoint`() {
        val mover = answering(moved(17))
        val request = setBreakpoints(5, 15)
        (request.params as SetBreakpointsArguments).breakpoints[0].condition = "n > 2"

        mover.outgoing(sent::add).consume(request)

        val wire = (sent.single() as DebugRequestMessage).params as SetBreakpointsArguments
        assertEquals("n > 2", wire.breakpoints[0].condition)
    }

    @Test
    fun `without an answer the request and its response pass unchanged`() {
        for (mover in listOf(
            mover { CompletableFuture.completedFuture(null) },
            mover { CompletableFuture.failedFuture(IllegalStateException("server not running")) },
            mover { throw IllegalStateException("no project") },
            mover(timeout = Duration.ofMillis(50)) { CompletableFuture() },
            // An answer that doesn't fit the request
            answering(moved(17)),
        )) {
            sent.clear()
            received.clear()
            val request = setBreakpoints(6, 15, 2)
            val original = request.params

            mover.outgoing(sent::add).consume(request)
            waitFor { sent.isNotEmpty() }
            val response = response(6, 15, 2)
            val result = response.result
            mover.incoming(received::add).consume(response)

            assertSame(original, (sent.single() as DebugRequestMessage).params)
            assertSame(result, (received.single() as DebugResponseMessage).result)
        }
    }

    @Test
    fun `a held request keeps its place, later messages wait for it`() {
        val answer = CompletableFuture<List<BreakpointTarget>?>()
        val outgoing = mover { answer }.outgoing(sent::add)

        outgoing.consume(setBreakpoints(7, 15))
        outgoing.consume(request(8, "configurationDone"))
        assertEquals(emptyList<Message>(), sent)

        answer.complete(listOf(moved(17)))
        assertEquals(listOf("setBreakpoints", "configurationDone"), sent.map { (it as DebugRequestMessage).method })
        assertEquals(listOf(17), wireLines(sent[0]))
    }

    @Test
    fun `other messages pass through, and a response is matched by its request id`() {
        val mover = answering(moved(17))
        mover.outgoing(sent::add).consume(setBreakpoints(9, 15))
        val incoming = mover.incoming(received::add)

        val other = response(10, 15)
        val otherResult = other.result
        val event = DebugNotificationMessage().apply { method = "stopped" }
        incoming.consume(other)
        incoming.consume(event)
        incoming.consume(response(9, 17))

        assertSame(otherResult, (received[0] as DebugResponseMessage).result)
        assertSame(event, received[1])
        assertEquals(listOf(17), ((received[2] as DebugResponseMessage).result as SetBreakpointsResponse).breakpoints.map { it.line })
        assertEquals(listOf(listOf(15)), asked, "only setBreakpoints asks the placer")
    }

    @Test
    fun `the trace shows the wire, LSP4IJ's wrapper inside the move going out and outside it coming in`() {
        val wrapped = mutableListOf<MessageConsumer>()
        val wrapping = tapping({ consumer -> wrapped += consumer; consumer }, answering())
        val stream = MessageConsumer(sent::add)
        val endpoint = RemoteEndpoint(stream, object : Endpoint {
            override fun request(method: String, parameter: Any?): CompletableFuture<*> = CompletableFuture.completedFuture(null)
            override fun notify(method: String, parameter: Any?) {}
        })

        wrapping.apply(stream)
        wrapping.apply(endpoint)

        assertSame(stream, wrapped[0])
        assertNotSame(endpoint, wrapped[1])
    }

    @Test
    fun `over a real DAP connection the adapter gets the moved lines, LSP4IJ its own`() {
        val toAdapter = PipedOutputStream()
        val toClient = PipedOutputStream()
        val adapterGot = CompletableFuture<List<Int>>()
        val adapter = object : IDebugProtocolServer {
            override fun setBreakpoints(args: SetBreakpointsArguments): CompletableFuture<SetBreakpointsResponse> {
                adapterGot.complete(args.breakpoints.map { it.line })
                return CompletableFuture.completedFuture(SetBreakpointsResponse().apply {
                    breakpoints = args.breakpoints.map { sent -> Breakpoint().apply { isVerified = true; line = sent.line } }.toTypedArray()
                })
            }
        }
        val executor = Executors.newCachedThreadPool()
        try {
            DSPLauncher.createServerLauncher(adapter, PipedInputStream(toAdapter), toClient, executor, null).startListening()
            val mover = answering(moved(17), refused("type declaration, no code runs here"))
            val client = DSPLauncher.createClientLauncher(
                object : IDebugProtocolClient {}, PipedInputStream(toClient), toAdapter, executor,
                tapping(UnaryOperator.identity(), mover),
            )
            client.startListening()

            val answered = client.remoteProxy.setBreakpoints(arguments(15, 2)).get(5, TimeUnit.SECONDS)

            assertEquals(listOf(17), adapterGot.get(5, TimeUnit.SECONDS))
            assertEquals(listOf(17 to true, 2 to false), answered.breakpoints.map { it.line to it.isVerified })
        } finally {
            executor.shutdownNow()
        }
    }

    private fun setBreakpoints(id: Int, vararg lines: Int) = request(id, "setBreakpoints", arguments(*lines))

    private fun arguments(vararg lines: Int) = SetBreakpointsArguments().apply {
        source = Source().apply { path = this@BreakpointMoverTest.path }
        breakpoints = lines.map { line -> SourceBreakpoint().apply { this.line = line } }.toTypedArray()
    }

    private fun request(id: Int, command: String, arguments: Any? = null) = DebugRequestMessage().apply {
        setId(id)
        method = command
        params = arguments
    }

    // emmylua_dap answers every breakpoint verified, at the line it was sent with
    private fun response(requestId: Int, vararg lines: Int) = DebugResponseMessage().apply {
        setId(100 + requestId)
        setResponseId(requestId)
        method = "setBreakpoints"
        result = SetBreakpointsResponse().apply {
            breakpoints = lines.map { line -> Breakpoint().apply { isVerified = true; this.line = line } }.toTypedArray()
        }
    }

    private fun wireLines(message: Message) =
        ((message as DebugRequestMessage).params as SetBreakpointsArguments).breakpoints.map { it.line }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10)
    }
}
