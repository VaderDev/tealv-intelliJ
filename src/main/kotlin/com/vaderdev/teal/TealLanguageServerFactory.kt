package com.vaderdev.teal

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.LanguageServerFactory
import com.redhat.devtools.lsp4ij.client.LanguageClientImpl
import com.redhat.devtools.lsp4ij.server.StreamConnectionProvider
import com.vaderdev.teal.TealLuaRuntime.Result
import com.vaderdev.teal.server.TealLanguageServer
import com.vaderdev.teal.server.TealServerConnectionProvider
import org.eclipse.lsp4j.services.LanguageServer

class TealLanguageServerFactory : LanguageServerFactory {

    override fun createConnectionProvider(project: Project): StreamConnectionProvider {
        val settings = TealSettings.getInstance()
        val runtime = when (val result = TealLuaRuntime.resolve(settings.luaInterpreter, settings.tlLibrary)) {
            is Result.Found -> result.runtime
            is Result.Failed -> fail(project, result)
        }
        return TealServerConnectionProvider(runtime.lua, runtime.environment, project.basePath)
    }

    // Fails fast rather than silently doing nothing: a short balloon, and the full account
    // (every directory searched, every interpreter tried) in the LSP console.
    private fun fail(project: Project, failed: Result.Failed): Nothing {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Teal")
            .createNotification(TealLuaMessages.title(failed), TealLuaMessages.balloon(failed), NotificationType.ERROR)
            .addAction(NotificationAction.createSimpleExpiring("Open Teal settings") { TealConfigurable.show(project) })
            .notify(project)
        error(TealLuaMessages.details(failed))
    }

    override fun createLanguageClient(project: Project): LanguageClientImpl = LanguageClientImpl(project)

    override fun getServerInterface(): Class<out LanguageServer> = TealLanguageServer::class.java

    companion object {
        /** The id in plugin.xml; it predates the bundled server and is kept for users' LSP4IJ settings. */
        const val SERVER_ID = "tealLanguageServer"
    }
}
