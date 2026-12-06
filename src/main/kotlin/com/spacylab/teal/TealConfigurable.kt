package com.spacylab.teal

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.spacylab.teal.server.TealServerScripts
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JLabel
import javax.swing.event.DocumentEvent

/** Settings | Languages & Frameworks | Teal: the Lua interpreter, and what it resolves to right now. */
class TealConfigurable : BoundConfigurable("Teal") {

    private val settings = TealSettings.getInstance()
    private lateinit var interpreter: TextFieldWithBrowseButton
    private lateinit var status: JLabel

    // Checks finish out of order while the path is typed; only the latest may write the status.
    private val latestCheck = AtomicInteger()

    override fun createPanel(): DialogPanel {
        val panel = panel {
            row("Lua interpreter:") {
                interpreter = textFieldWithBrowseButton(
                    browseDialogTitle = "Lua Interpreter",
                    fileChooserDescriptor = FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor(),
                )
                    .bindText(settings::luaInterpreter)
                    .align(AlignX.FILL)
                    .comment(
                        "Leave blank to auto-detect it on PATH. It needs the tl rock, " +
                            "${TealServerScripts.pinnedTlVersion} or newer.",
                    )
                    .component
            }
            row {
                status = label("").component
            }
        }
        interpreter.textField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = refreshStatus()
        })
        refreshStatus()
        return panel
    }

    override fun apply() {
        super.apply()
        TealLuaRuntime.invalidate()
        for (project in ProjectManager.getInstance().openProjects) {
            LanguageServerManager.getInstance(project).run {
                stop(TealLanguageServerFactory.SERVER_ID)
                start(TealLanguageServerFactory.SERVER_ID)
            }
        }
    }

    // Probing spawns processes, so it runs on a pooled thread against the unsaved field text.
    private fun refreshStatus() {
        val configured = interpreter.text
        val check = latestCheck.incrementAndGet()
        status.icon = AnimatedIcon.Default.INSTANCE
        status.text = "Checking..."
        status.toolTipText = null
        ApplicationManager.getApplication().executeOnPooledThread(Runnable {
            val result = TealLuaRuntime.detect(configured)
            val summary = TealLuaMessages.summary(result)
            ApplicationManager.getApplication().invokeLater({
                if (check != latestCheck.get()) return@invokeLater
                status.icon = if (result is TealLuaRuntime.Result.Found) AllIcons.General.InspectionsOK else AllIcons.General.Error
                status.text = summary
                status.toolTipText = (result as? TealLuaRuntime.Result.Failed)?.let(TealLuaMessages::detailsHtml)
            }, ModalityState.any())
        })
    }

    companion object {
        fun show(project: Project?) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, TealConfigurable::class.java)
        }
    }
}
