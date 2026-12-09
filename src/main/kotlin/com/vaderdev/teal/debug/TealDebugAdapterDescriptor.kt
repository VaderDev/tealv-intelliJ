package com.vaderdev.teal.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.ui.ConsoleViewContentType.ERROR_OUTPUT
import com.intellij.execution.ui.ConsoleViewContentType.SYSTEM_OUTPUT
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
import com.vaderdev.teal.Retry
import com.vaderdev.teal.TealSettings
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import org.eclipse.lsp4j.jsonrpc.messages.ResponseMessage
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.UnaryOperator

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
    private val endpoint: HostEndpoint = TealSettings.getInstance().hostWait.let { ideWait ->
        (options as? TealDebugOptions)?.endpoint(ideWait)
            ?: HostEndpoint(sourceRoot = environment.project.basePath, waitSeconds = ideWait)
    }

    private val server = TealDebugServer(environment.project)

    init {
        setVariableSupport(TealVariableSupport(server))
    }

    override fun startServer(): ProcessHandler {
        endpoint.problem()?.let { throw ExecutionException(it) }
        val adapter = EmmyLuaDap.required()
        val executable = adapter.installedExecutable() ?: run {
            // Deleted since the installer checked; it checks once per IDE session unless reset
            serverDefinition?.serverInstaller?.reset()
            throw ExecutionException("emmylua_dap is missing from ${adapter.folder}; debug again to download it")
        }
        // emmylua_dap tries a relative chunk name against its working directory first
        return startServer(GeneralCommandLine(executable.toString()).withWorkDirectory(endpoint.sourceRoot))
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
        BreakpointMover(server),
    )

    /**
     * Attaches to the host: retries a refused `launch` for the endpoint's wait, then says in the console what went
     * wrong. Ends the session when the host's connection drops later. Moves breakpoints off lines that never run
     * ([BreakpointMover]).
     */
    private class HostClient(
        private val process: DAPDebugProcess,
        dapParameters: Map<String, Any>,
        isDebug: Boolean,
        debugMode: DebugMode,
        serverTrace: ServerTrace,
        parentClient: DAPClient?,
        private val endpoint: HostEndpoint,
        private val mover: BreakpointMover,
    ) : DAPClient(process, dapParameters, isDebug, debugMode, serverTrace, parentClient) {

        private val address = "${endpoint.host}:${endpoint.port}"

        /** The retrying `launch`; cancelled when the session stops while it waits. */
        @Volatile
        private var launching: CompletableFuture<Void>? = null
        private val waited = AtomicBoolean()
        private var attachStart = 0L

        /** Set once the host accepted the connection; connection errors before belong to the attach. */
        @Volatile
        private var attached = false
        private val lost = AtomicBoolean()

        override fun createLauncher(
            wrapper: UnaryOperator<MessageConsumer>,
            input: InputStream,
            output: OutputStream,
            threadPool: ExecutorService,
        ): Launcher<out IDebugProtocolServer> {
            val wire = tapping(wrapper, mover, connectionWatch)
            return AttachingLauncher(super.createLauncher(wire, input, output, threadPool))
        }

        override fun connectToServer(indicator: ProgressIndicator): CompletableFuture<Void> {
            val connected = CompletableFuture<Void>()
            connected.whenComplete { _, _ -> if (connected.isCancelled) launching?.cancel(false) }
            super.connectToServer(indicator).whenComplete { result, error ->
                val cause = (error as? CompletionException)?.cause ?: error
                when {
                    cause == null -> {
                        attached = true
                        if (waited.get()) {
                            val seconds = (System.nanoTime() - attachStart) / 1e9
                            process.print("Attached after ${"%.1f".format(Locale.ROOT, seconds)} s.", SYSTEM_OUTPUT)
                        }
                        connected.complete(result)
                    }
                    cause is CancellationException -> connected.completeExceptionally(cause)
                    else -> {
                        process.print(attachFailure(address, cause.message.orEmpty()), ERROR_OUTPUT)
                        // LSP4IJ prints a failure with the class names of two wrappers; a cancellation ends it quietly
                        connected.completeExceptionally(CancellationException(cause.message))
                    }
                }
            }
            return connected
        }

        private fun attach(server: IDebugProtocolServer, args: Map<String, Any>): CompletableFuture<Void> {
            attachStart = System.nanoTime()
            val wait = endpoint.waitSeconds
            val retry = Retry(windowMillis = wait?.let { it * 1000L }, pauseMillis = ATTACH_PAUSE_MILLIS)
            return retry.run(
                retryable = { HostConnectionError.of(it.message) == HostConnectionError.REFUSED },
                onRetry = {
                    if (waited.compareAndSet(false, true)) {
                        process.print(
                            "Waiting for the host application at $address (${HostEndpoint.describeWait(wait)})...",
                            SYSTEM_OUTPUT,
                        )
                    }
                },
            ) { server.launch(args) }.also { launching = it }
        }

        // emmylua_dap sends no `terminated` when reading from the host fails (Windows: a killed host resets the
        // connection), and every request after fails; this stands in for the event
        private val connectionWatch = object : WireTap {
            override fun incoming(next: MessageConsumer) = MessageConsumer { message ->
                next.consume(message)
                val error = (message as? ResponseMessage)?.error
                if (attached && HostConnectionError.of(error?.message) == HostConnectionError.LOST &&
                    lost.compareAndSet(false, true)
                ) {
                    process.print("The host application at $address closed the connection.", ERROR_OUTPUT)
                    terminated(null)
                }
            }
        }

        /** Hands LSP4IJ an adapter proxy whose `launch` retries. */
        private inner class AttachingLauncher(private val launcher: Launcher<out IDebugProtocolServer>) :
            Launcher<IDebugProtocolServer> {

            private val proxy = launcher.remoteProxy.let { server -> server.withLaunch { attach(server, it) } }

            override fun startListening(): Future<Void> = launcher.startListening()

            override fun getRemoteProxy(): IDebugProtocolServer = proxy

            override fun getRemoteEndpoint(): RemoteEndpoint = launcher.remoteEndpoint
        }
    }

    companion object {
        /** emmylua_dap 0.5.0 gives up a connect after this. */
        private const val ADAPTER_CONNECT_TIMEOUT_SECONDS = 5

        // A refused connect on localhost is immediate on Linux and macOS; Windows takes about a second for it
        private const val ATTACH_PAUSE_MILLIS = 250L

        /** What the console says when the attach to [address] failed with emmylua_dap's [adapterText]. */
        fun attachFailure(address: String, adapterText: String): String = when (HostConnectionError.of(adapterText)) {
            HostConnectionError.REFUSED ->
                "Nothing listens on $address. Start the host application with its debugger enabled, " +
                    "so it waits for the IDE, then debug again."
            HostConnectionError.TIMED_OUT ->
                "$address did not answer within $ADAPTER_CONNECT_TIMEOUT_SECONDS s. " +
                    "Check the host address and that no firewall drops the connection."
            else -> "Could not attach to the host application at $address.\nemmylua_dap: $adapterText"
        }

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

/** This adapter proxy with `launch` sent through [replacement]; every other request goes to it unchanged. */
internal fun IDebugProtocolServer.withLaunch(
    replacement: (Map<String, Any>) -> CompletableFuture<Void>,
): IDebugProtocolServer {
    val server = this
    // Not Kotlin's `by`: it skips Java default methods, and IDebugProtocolServer has nothing else
    val handler = InvocationHandler { _, method, args ->
        if (method.name == "launch") {
            @Suppress("UNCHECKED_CAST")
            replacement(args[0] as Map<String, Any>)
        } else {
            try {
                method.invoke(server, *args.orEmpty())
            } catch (e: InvocationTargetException) {
                throw e.cause ?: e
            }
        }
    }
    val type = IDebugProtocolServer::class.java
    return Proxy.newProxyInstance(type.classLoader, arrayOf(type), handler) as IDebugProtocolServer
}
