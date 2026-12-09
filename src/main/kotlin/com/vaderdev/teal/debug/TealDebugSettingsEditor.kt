package com.vaderdev.teal.debug

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_SHORT
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.layout.and
import com.intellij.ui.layout.not
import com.intellij.ui.layout.selected
import com.vaderdev.teal.TealSettings
import javax.swing.JComponent

class TealDebugSettingsEditor : SettingsEditor<TealDebugConfiguration>() {

    private lateinit var host: JBTextField
    private lateinit var port: JBTextField
    private lateinit var sourceRoot: TextFieldWithBrowseButton
    private lateinit var waitSeconds: JBTextField
    private val useIdeWait = JBCheckBox()
    private val untilStopped = JBCheckBox("Until stopped")

    private val panel = panel {
        row("Host:") {
            host = textField()
                .columns(COLUMNS_SHORT)
                .comment("The address the host application's emmy_core listens on (tcpListen)")
                .component
        }
        row("Port:") {
            port = textField().columns(COLUMNS_SHORT).component
        }
        row("Source root:") {
            sourceRoot = textFieldWithBrowseButton(
                FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Source Root"),
            )
                .align(AlignX.FILL)
                .comment("The folder the host's package.path is relative to; absolute chunk names need none")
                .component
        }
        row("Wait for the host:") {
            cell(useIdeWait)
        }
        indent {
            row {
                waitSeconds = textField()
                    .columns(COLUMNS_SHORT)
                    .enabledIf(useIdeWait.selected.not() and untilStopped.selected.not())
                    .component
                label("seconds")
                cell(untilStopped).enabledIf(useIdeWait.selected.not())
            }.rowComment("How long to keep trying while nothing listens on the port, so the host may start after Debug")
        }
    }

    override fun resetEditorFrom(configuration: TealDebugConfiguration) {
        val options = configuration.options
        host.text = options.host.orEmpty()
        port.text = options.port.toString()
        sourceRoot.text = options.sourceRoot.orEmpty()
        waitSeconds.text = options.waitSeconds.toString()
        untilStopped.isSelected = options.waitUntilStopped
        useIdeWait.isSelected = options.useIdeWait
        useIdeWait.text = "Use IDE settings (${HostEndpoint.describeWait(TealSettings.getInstance().hostWait)})"
    }

    // An unparsable port or wait is kept invalid, so the configuration check names it
    override fun applyEditorTo(configuration: TealDebugConfiguration) {
        val options = configuration.options
        options.host = host.text.trim()
        options.port = port.text.trim().toIntOrNull() ?: 0
        options.sourceRoot = sourceRoot.text.trim().ifEmpty { null }
        options.waitSeconds = waitSeconds.text.trim().toIntOrNull() ?: -1
        options.waitUntilStopped = untilStopped.isSelected
        options.useIdeWait = useIdeWait.isSelected
    }

    override fun createEditor(): JComponent = panel
}
