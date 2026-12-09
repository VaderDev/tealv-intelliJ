package com.vaderdev.teal.debug

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import com.redhat.devtools.lsp4ij.dap.configurations.DAPRunConfigurationBase
import com.redhat.devtools.lsp4ij.dap.configurations.DAPRunConfigurationOptionsBase
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import com.vaderdev.teal.TealIcons
import com.vaderdev.teal.TealSettings
import java.nio.file.Path
import kotlin.io.path.isDirectory

/**
 * Where a session connects: the host application's emmy_core, and the folder its relative chunk names start from.
 */
data class HostEndpoint(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    /** Null leaves emmylua_dap to its own working directory. */
    val sourceRoot: String? = null,
    /** How long a refused attach is retried, so the host may start after Debug; 0 tries once, null until stopped. */
    val waitSeconds: Int? = DEFAULT_WAIT_SECONDS,
) {
    /** Why a session can't start here; null when it can. */
    fun problem(): String? = when {
        port !in 1..MAX_PORT -> "Port must be between 1 and $MAX_PORT"
        waitSeconds != null && waitSeconds < 0 -> "Wait for the host must be 0 seconds or more"
        sourceRoot != null && !Path.of(sourceRoot).isDirectory() -> "Source root $sourceRoot is not a folder"
        else -> null
    }

    companion object {
        /**
         * An address, never "localhost": emmylua_dap turns that into [::1], while a host's
         * tcpListen("localhost") may bind 127.0.0.1.
         */
        const val DEFAULT_HOST = "127.0.0.1"

        /** emmy_core's usual port, the EmmyLua plugins' default. */
        const val DEFAULT_PORT = 9966

        /** Covers a host started together with Debug, not one that builds first. */
        const val DEFAULT_WAIT_SECONDS = 10

        /** A [waitSeconds] for the console and the settings: "up to 10 s", "until stopped". */
        fun describeWait(seconds: Int?): String = seconds?.let { "up to $it s" } ?: "until stopped"

        private const val MAX_PORT = 65535
    }
}

/** Run | Edit Configurations | Teal: attaches to a host application that runs Teal and Lua under emmy_core. */
class TealDebugConfigurationType : ConfigurationTypeBase(
    ID,
    "Teal",
    "Debug .tl and .lua files in a running host application that waits for a debugger in emmy_core",
    NotNullLazyValue.lazy { TealIcons.FILE },
) {
    init {
        addFactory(Factory(this))
    }

    private class Factory(type: TealDebugConfigurationType) : ConfigurationFactory(type) {
        override fun getId(): String = ID

        override fun createTemplateConfiguration(project: Project): RunConfiguration =
            TealDebugConfiguration(project, this, "Teal").apply { options.sourceRoot = project.basePath }

        override fun getOptionsClass(): Class<out BaseState> = TealDebugOptions::class.java

        override fun isEditableInDumbMode(): Boolean = true
    }

    companion object {
        const val ID = "TealDebug"
    }
}

class TealDebugOptions : DAPRunConfigurationOptionsBase() {
    var host by string(HostEndpoint.DEFAULT_HOST)
    var port by property(HostEndpoint.DEFAULT_PORT)
    var sourceRoot by string()
    var waitSeconds by property(HostEndpoint.DEFAULT_WAIT_SECONDS)

    /** Overrides [waitSeconds], which is kept for when this is turned off again. */
    var waitUntilStopped by property(false)

    /** Takes the IDE's wait (Settings | Teal); [waitSeconds] and [waitUntilStopped] stay for an override. */
    var useIdeWait by property(true)

    /** [ideWait] is the IDE's wait, null for until stopped ([com.vaderdev.teal.TealSettings.hostWait]). */
    fun endpoint(ideWait: Int?): HostEndpoint = HostEndpoint(
        host = host?.trim()?.ifEmpty { null } ?: HostEndpoint.DEFAULT_HOST,
        port = port,
        sourceRoot = sourceRoot?.trim()?.ifEmpty { null },
        waitSeconds = if (useIdeWait) ideWait else waitSeconds.takeUnless { waitUntilStopped },
    )
}

class TealDebugConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    DAPRunConfigurationBase<TealDebugOptions>(project, factory, name) {

    public override fun getOptions(): TealDebugOptions = super.getOptions() as TealDebugOptions

    override fun getDebugAdapterServer(): DebugAdapterServerDefinition? =
        DebugAdapterManager.getInstance().getDebugAdapterServerById(TealDebugAdapterFactory.SERVER_ID)

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = TealDebugSettingsEditor()

    override fun checkConfiguration() {
        options.endpoint(TealSettings.getInstance().hostWait).problem()?.let { throw RuntimeConfigurationError(it) }
    }
}
