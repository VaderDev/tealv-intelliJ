package com.vaderdev.teal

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
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_SHORT
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.layout.not
import com.intellij.ui.layout.selected
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.vaderdev.teal.TlLibrary.Source
import java.awt.event.ItemEvent
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JLabel
import javax.swing.event.DocumentEvent

/**
 * Settings | Languages & Frameworks | Teal: the Lua interpreter, the tl library and what they resolve to right now;
 * the debugger's default wait for the host.
 */
class TealConfigurable : BoundConfigurable("Teal") {

    private val settings = TealSettings.getInstance()
    private lateinit var interpreter: TextFieldWithBrowseButton
    private lateinit var tlFile: TextFieldWithBrowseButton
    private val tlButtons = mutableMapOf<Source, JBRadioButton>()
    private val hostWaitUntilStopped = JBCheckBox("Until stopped")
    private lateinit var status: JLabel

    // Checks finish out of order while a path is typed; only the latest may write the status.
    private val latestCheck = AtomicInteger()

    override fun createPanel(): DialogPanel {
        val panel = panel {
            row("Lua interpreter:") {
                interpreter = textFieldWithBrowseButton(
                    FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withTitle("Lua Interpreter"),
                )
                    .bindText(settings::luaInterpreter)
                    .align(AlignX.FILL)
                    .comment(
                        "Runs the Teal server only; it needn't match the Lua your application embeds. " +
                            "Blank: the first lua, lua5.x or luajit on PATH.",
                    )
                    .component
            }
            buttonsGroup("tl library:") {
                row {
                    tlButtons[Source.AUTO] =
                        radioButton("Auto: the interpreter's own tl if it is new enough, else the bundled one", Source.AUTO)
                            .component
                }
                row {
                    tlButtons[Source.BUNDLED] = radioButton("Bundled with the plugin", Source.BUNDLED).component
                }
                row {
                    val file = radioButton("tl.lua file:", Source.FILE).component
                    tlButtons[Source.FILE] = file
                    tlFile = textFieldWithBrowseButton(
                        FileChooserDescriptorFactory.createSingleFileDescriptor("lua").withTitle("tl.lua"),
                    )
                        .bindText(settings::tlFile)
                        .align(AlignX.FILL)
                        .enabledIf(file.selected)
                        .comment("A tl library outside the plugin, e.g. one vendored by the project.")
                        .component
                }
            }.bind(settings::tlSource)
            row {
                status = label("").component
            }
            group("Debugger") {
                row("Wait for the host:") {
                    intTextField(0..Int.MAX_VALUE)
                        .columns(COLUMNS_SHORT)
                        .bindIntText(settings::hostWaitSeconds)
                        .enabledIf(hostWaitUntilStopped.selected.not())
                    label("seconds")
                    cell(hostWaitUntilStopped).bindSelected(settings::hostWaitUntilStopped)
                }.rowComment(
                    "How long to keep trying while nothing listens on the port, so the host may start after Debug. " +
                        "A Teal run configuration can override this.",
                )
            }
        }
        for (field in listOf(interpreter, tlFile)) {
            field.textField.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = refreshStatus()
            })
        }
        for (button in tlButtons.values) {
            button.addItemListener { if (it.stateChange == ItemEvent.SELECTED) refreshStatus() }
        }
        refreshStatus()
        return panel
    }

    override fun apply() {
        val server = settings.luaInterpreter to settings.tlLibrary
        super.apply()
        // Restarting reloads every module; the debugger settings don't reach the server
        if (settings.luaInterpreter to settings.tlLibrary == server) return
        TealLuaRuntime.invalidate()
        for (project in ProjectManager.getInstance().openProjects) {
            LanguageServerManager.getInstance(project).run {
                stop(TealLanguageServerFactory.SERVER_ID)
                start(TealLanguageServerFactory.SERVER_ID)
            }
        }
    }

    // Probing spawns processes, so it runs on a pooled thread against the unsaved choices.
    private fun refreshStatus() {
        val lua = interpreter.text
        val source = tlButtons.entries.firstOrNull { it.value.isSelected }?.key ?: Source.AUTO
        val tl = TlLibrary(source, tlFile.text)
        val check = latestCheck.incrementAndGet()
        status.icon = AnimatedIcon.Default.INSTANCE
        status.text = "Checking..."
        status.toolTipText = null
        ApplicationManager.getApplication().executeOnPooledThread(Runnable {
            val result = TealLuaRuntime.detect(lua, tl)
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
