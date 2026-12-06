package com.vaderdev.teal.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptor
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptorFactory
import com.redhat.devtools.lsp4ij.dap.installation.DebugAdapterServerInstallerBase
import com.redhat.devtools.lsp4ij.installation.ServerInstaller

/** emmylua_dap as LSP4IJ's debug adapter for `.tl` and `.lua` files; sessions come from [TealDebugConfiguration]. */
class TealDebugAdapterFactory : DebugAdapterDescriptorFactory() {

    override fun createDebugAdapterDescriptor(
        options: RunConfigurationOptions,
        environment: ExecutionEnvironment,
    ): DebugAdapterDescriptor = TealDebugAdapterDescriptor(options, environment, serverDefinition)

    override fun isDebuggableFile(file: VirtualFile, project: Project): Boolean = isDebuggable(file.name)

    override fun canRun(executorId: String): Boolean = executorId == DefaultDebugExecutor.EXECUTOR_ID

    // The program is the host application, not a file: no "Debug 'x.tl'" in a file's context menu
    override fun prepareConfiguration(configuration: RunConfiguration, file: VirtualFile, project: Project): Boolean = false

    override fun createServerInstaller(): ServerInstaller = Installer(serverDefinition)

    /** Fetches emmylua_dap before a session when it is missing; LSP4IJ shows the progress in a console of its own. */
    private class Installer(serverDefinition: DebugAdapterServerDefinition?) : DebugAdapterServerInstallerBase(serverDefinition) {

        override fun checkServerInstalled(indicator: ProgressIndicator): Boolean = adapter().installedExecutable() != null

        override fun install(indicator: ProgressIndicator) {
            adapter().install(indicator)
        }

        private fun adapter(): EmmyLuaDap = EmmyLuaDap.forPlatform() ?: throw ExecutionException(EmmyLuaDap.unsupported())
    }

    companion object {
        /** The id in plugin.xml. */
        const val SERVER_ID = "tealDebugAdapter"

        /** Hosts mix Teal and Lua modules (`hello-lua.lua` beside `hello-teal.tl`), so a session takes both. */
        fun isDebuggable(fileName: String): Boolean = fileName.endsWith(".tl") || fileName.endsWith(".lua")
    }
}
