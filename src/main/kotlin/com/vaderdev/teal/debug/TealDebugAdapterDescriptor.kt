package com.vaderdev.teal.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.redhat.devtools.lsp4ij.dap.DAPDebugProcess
import com.redhat.devtools.lsp4ij.dap.DebugMode
import com.redhat.devtools.lsp4ij.dap.client.DAPClient
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptor
import com.redhat.devtools.lsp4ij.dap.descriptors.ServerReadyConfig
import com.redhat.devtools.lsp4ij.settings.ServerTrace
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutorService
import java.util.function.UnaryOperator
import kotlin.io.path.isDirectory

/**
 * One debug session: emmylua_dap over stdio, told to connect to the host application's emmy_core.
 * From LSP4IJ's side it is a launch, since LSP4IJ starts the adapter; the host is already running.
 */
class TealDebugAdapterDescriptor(
    options: RunConfigurationOptions,
    environment: ExecutionEnvironment,
    serverDefinition: DebugAdapterServerDefinition?,
) : DebugAdapterDescriptor(options, environment, serverDefinition) {

    // A generic LSP4IJ DAP configuration may name this adapter too; it gets the defaults
    private val endpoint: HostEndpoint =
        (options as? TealDebugOptions)?.endpoint() ?: HostEndpoint(sourceRoot = environment.project.basePath)

    override fun startServer(): ProcessHandler {
        val adapter = EmmyLuaDap.forPlatform() ?: throw ExecutionException(EmmyLuaDap.unsupported())
        val executable = adapter.installedExecutable() ?: run {
            // Deleted since the installer checked; it checks once per IDE session unless reset
            serverDefinition?.serverInstaller?.reset()
            throw ExecutionException("emmylua_dap is missing from ${adapter.folder}; debug again to download it")
        }
        val commandLine = GeneralCommandLine(executable.toString())
        // emmylua_dap tries a relative chunk name against its working directory first
        endpoint.sourceRoot?.let { root ->
            if (!Path.of(root).isDirectory()) throw ExecutionException("Source root $root is not a folder")
            commandLine.withWorkDirectory(root)
        }
        return startServer(commandLine)
    }

    override fun getDapParameters(): Map<String, Any> = launchParameters(endpoint)

    // stdio: the adapter reads requests as soon as it runs
    override fun getServerReadyConfig(debugMode: DebugMode): ServerReadyConfig = ServerReadyConfig(0)

    // Expressions are typed in the editor's file type
    override fun getFileType(): FileType? = null

    override fun isDebuggableFile(file: VirtualFile, project: Project): Boolean = TealDebugAdapterFactory.isDebuggable(file.name)

    override fun createClient(
        debugProcess: DAPDebugProcess,
        dapParameters: Map<String, Any>,
        isDebug: Boolean,
        debugMode: DebugMode,
        serverTrace: ServerTrace,
        parentClient: DAPClient?,
    ): DAPClient = HostClient(
        debugProcess, dapParameters, isDebug, debugMode, serverTrace, parentClient, endpoint,
        BreakpointMover(TealServerPlacer(environment.project)),
    )

    /**
     * Says where the host was expected when the session can't start; LSP4IJ prints the message in the console.
     * Moves breakpoints off lines that never run ([BreakpointMover]).
     */
    private class HostClient(
        debugProcess: DAPDebugProcess,
        dapParameters: Map<String, Any>,
        isDebug: Boolean,
        debugMode: DebugMode,
        serverTrace: ServerTrace,
        parentClient: DAPClient?,
        private val endpoint: HostEndpoint,
        private val mover: BreakpointMover,
    ) : DAPClient(debugProcess, dapParameters, isDebug, debugMode, serverTrace, parentClient) {

        override fun createLauncher(
            wrapper: UnaryOperator<MessageConsumer>,
            input: InputStream,
            output: OutputStream,
            threadPool: ExecutorService,
        ): Launcher<out IDebugProtocolServer> = super.createLauncher(mover.wrapping(wrapper), input, output, threadPool)

        override fun connectToServer(indicator: ProgressIndicator): CompletableFuture<Void> {
            val connected = CompletableFuture<Void>()
            super.connectToServer(indicator).whenComplete { result, error ->
                if (error == null) {
                    connected.complete(result)
                } else {
                    val cause = (error as? CompletionException)?.cause ?: error
                    connected.completeExceptionally(
                        ExecutionException(
                            "Could not attach to the host application at ${endpoint.host}:${endpoint.port}. " +
                                "Start it first, so that its emmy_core listens there and waits. " +
                                "emmylua_dap: ${cause.message ?: cause}",
                            cause,
                        ),
                    )
                }
            }
            return connected
        }
    }

    companion object {
        /** emmylua_dap's `emmylua_new` launch arguments; it rejects a launch missing any of them. */
        fun launchParameters(endpoint: HostEndpoint): Map<String, Any> = mapOf(
            "type" to "emmylua_new",
            "request" to "launch",
            "host" to endpoint.host,
            "port" to endpoint.port,
            "sourcePaths" to listOfNotNull(endpoint.sourceRoot),
            // Both trimmed before a chunk name is matched to a breakpoint's file: `cart.tl` and `cart.lua` compare as `cart`
            "ext" to listOf(".tl", ".lua"),
            // The host listens, the adapter connects
            "ideConnectDebugger" to true,
        )
    }
}
