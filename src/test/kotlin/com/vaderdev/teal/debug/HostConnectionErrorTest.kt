package com.vaderdev.teal.debug

import com.vaderdev.teal.debug.HostConnectionError.LOST
import com.vaderdev.teal.debug.HostConnectionError.REFUSED
import com.vaderdev.teal.debug.HostConnectionError.TIMED_OUT
import org.eclipse.lsp4j.debug.ThreadsResponse
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture

class HostConnectionErrorTest {

    @Test
    fun `emmylua_dap's connect errors are told apart on every platform`() {
        val texts = mapOf(
            // Windows, from the user's CLion runs
            "Failed to connect to debugger: IO Error: No connection could be made because the target machine " +
                "actively refused it. (os error 10061)" to REFUSED,
            "Cannot step over: IO Error: An existing connection was forcibly closed by the remote host. " +
                "(os error 10054)" to LOST,
            "IO Error: An established connection was aborted by the software in your host machine. " +
                "(os error 10053)" to LOST,
            // Linux and macOS: Rust's io::Error wording
            "Failed to connect to debugger: IO Error: Connection refused (os error 111)" to REFUSED,
            "Failed to connect to debugger: IO Error: Connection refused (os error 61)" to REFUSED,
            "IO Error: Connection reset by peer (os error 104)" to LOST,
            "IO Error: Broken pipe (os error 32)" to LOST,
            // emmylua_dap's own
            "Failed to connect to debugger: Connection Error: connect 127.0.0.1:9966 timeout" to TIMED_OUT,
            "Connection Error: not connected" to LOST,
        )
        for ((text, kind) in texts) assertEquals(kind, HostConnectionError.of(text), text)
    }

    @Test
    fun `other errors are no connection error`() {
        assertNull(HostConnectionError.of("Failed to connect to debugger: Parse Error: invalid socket address syntax"))
        assertNull(HostConnectionError.of("Failed to parse additional data"))
        assertNull(HostConnectionError.of(null))
    }

    @Test
    fun `a failed attach reads as an instruction, by kind`() {
        assertEquals(
            "Nothing listens on 127.0.0.1:9966. Start the host application with its debugger enabled, " +
                "so it waits for the IDE, then debug again.",
            TealDebugAdapterDescriptor.attachFailure(
                "127.0.0.1:9966",
                "Failed to connect to debugger: IO Error: Connection refused (os error 111)",
            ),
        )
        assertEquals(
            "127.0.0.1:9966 did not answer within 5 s. Check the host address and that no firewall drops the connection.",
            TealDebugAdapterDescriptor.attachFailure(
                "127.0.0.1:9966",
                "Failed to connect to debugger: Connection Error: connect 127.0.0.1:9966 timeout",
            ),
        )
        assertEquals(
            "Could not attach to the host application at 10.0.0.300:9966.\n" +
                "emmylua_dap: Failed to connect to debugger: Parse Error: invalid IP address syntax",
            TealDebugAdapterDescriptor.attachFailure(
                "10.0.0.300:9966",
                "Failed to connect to debugger: Parse Error: invalid IP address syntax",
            ),
        )
    }

    @Test
    fun `the attaching proxy replaces launch only`() {
        val threads = CompletableFuture.completedFuture(ThreadsResponse())
        val adapter = object : IDebugProtocolServer {
            override fun launch(args: Map<String, Any>): CompletableFuture<Void> = error("launch must not reach the adapter")
            override fun threads(): CompletableFuture<ThreadsResponse> = threads
        }
        val launched = mutableListOf<Map<String, Any>>()
        val proxy = adapter.withLaunch { launched += it; CompletableFuture.completedFuture(null) }

        proxy.launch(mapOf("port" to 9966)).join()

        assertEquals(listOf(mapOf<String, Any>("port" to 9966)), launched)
        assertSame(threads, proxy.threads())
    }
}
