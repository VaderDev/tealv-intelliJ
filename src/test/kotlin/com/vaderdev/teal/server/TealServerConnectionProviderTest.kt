package com.vaderdev.teal.server

import com.google.gson.JsonParser
import com.vaderdev.teal.TealLuaRuntime
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.launch.LSPLauncher
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The plugin's launch path, end to end: resolve `lua` and `tl` the way the
 * factory does, start the server through the real LSP4IJ connection provider,
 * answer `initialize`, and clean up the extracted scripts on stop.
 */
@Timeout(30, unit = TimeUnit.SECONDS)
class TealServerConnectionProviderTest {

    @TempDir
    lateinit var project: File

    @Test
    fun `starts the bundled server with the resolved runtime and cleans up on stop`() {
        val result = TealLuaRuntime.resolve()
        assumeTrue(result is TealLuaRuntime.Result.Found, "no usable lua here ($result); skipping")
        val runtime = (result as TealLuaRuntime.Result.Found).runtime

        val provider = TealServerConnectionProvider(runtime.lua, runtime.environment, project.absolutePath)
        provider.start()
        try {
            assertTrue(provider.isAlive)
            val scriptDir = File(provider.commandLine.parametersList.list.single()).parentFile
            assertTrue(File(scriptDir, "server.lua").isFile)

            LspFraming.writeMessage(provider.outputStream, """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"rootUri":null,"capabilities":{}}}""")
            val response = JsonParser.parseString(LspFraming.readMessage(provider.inputStream)).asJsonObject
            assertEquals(1, response.get("id").asInt)
            assertTrue(response.getAsJsonObject("result").getAsJsonObject("capabilities").get("hoverProvider").asBoolean)

            provider.stop()
            assertFalse(scriptDir.exists(), "expected the extracted scripts to be deleted on stop")
        } finally {
            provider.stop()
        }
    }

    @Test
    fun `the plugin's server interface reaches teal-breakpointLines`() {
        val result = TealLuaRuntime.resolve()
        assumeTrue(result is TealLuaRuntime.Result.Found, "no usable lua here ($result); skipping")
        val runtime = (result as TealLuaRuntime.Result.Found).runtime

        val provider = TealServerConnectionProvider(runtime.lua, runtime.environment, project.absolutePath)
        provider.start()
        try {
            // How LSP4IJ builds its proxy from TealLanguageServerFactory.getServerInterface()
            val launcher = LSPLauncher.Builder<TealLanguageServer>()
                .setLocalService(object : LanguageClient {
                    override fun telemetryEvent(`object`: Any?) {}
                    override fun publishDiagnostics(diagnostics: PublishDiagnosticsParams?) {}
                    override fun showMessage(messageParams: MessageParams?) {}
                    override fun showMessageRequest(requestParams: ShowMessageRequestParams?) = CompletableFuture<MessageActionItem>()
                    override fun logMessage(message: MessageParams?) {}
                })
                .setRemoteInterface(TealLanguageServer::class.java)
                .setInput(provider.inputStream)
                .setOutput(provider.outputStream)
                .create()
            launcher.startListening()
            val server = launcher.remoteProxy
            server.initialize(InitializeParams()).get(10, TimeUnit.SECONDS)

            val uri = File(project, "cart.tl").toPath().toUri().toString()
            val text = "local function total(n: number): number\n\n   return n\nend\nlocal type T = number\n"
            val targets = server.breakpointLines(BreakpointLinesParams(uri, text, listOf(1, 2, 5))).get(10, TimeUnit.SECONDS)
            assertEquals(
                listOf(
                    BreakpointTarget(message = "line 3 already has a breakpoint"),
                    BreakpointTarget(line = 3),
                    BreakpointTarget(message = "type declaration, no code runs here"),
                ),
                targets,
            )
            assertNull(server.breakpointLines(BreakpointLinesParams(uri, "local x = = 1\n", listOf(1))).get(10, TimeUnit.SECONDS))
        } finally {
            provider.stop()
        }
    }
}
