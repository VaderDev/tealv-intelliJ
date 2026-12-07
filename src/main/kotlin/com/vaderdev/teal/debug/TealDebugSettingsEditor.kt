package com.vaderdev.teal.debug

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_SHORT
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent

class TealDebugSettingsEditor : SettingsEditor<TealDebugConfiguration>() {

    private lateinit var host: JBTextField
    private lateinit var port: JBTextField
    private lateinit var sourceRoot: TextFieldWithBrowseButton
    private lateinit var waitSeconds: JBTextField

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
                browseDialogTitle = "Source Root",
                fileChooserDescriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor(),
            )
                .align(AlignX.FILL)
                .comment("The folder the host's package.path is relative to; absolute chunk names need none")
                .component
        }
        row("Wait for the host:") {
            waitSeconds = textField()
                .columns(COLUMNS_SHORT)
                .comment("Seconds to keep trying while nothing listens on the port, so the host may start after Debug")
                .component
            label("seconds")
        }
    }

    override fun resetEditorFrom(configuration: TealDebugConfiguration) {
        val options = configuration.options
        host.text = options.host.orEmpty()
        port.text = options.port.toString()
        sourceRoot.text = options.sourceRoot.orEmpty()
        waitSeconds.text = options.waitSeconds.toString()
    }

    // An unparsable port or wait is kept invalid, so the configuration check names it
    override fun applyEditorTo(configuration: TealDebugConfiguration) {
        val options = configuration.options
        options.host = host.text.trim()
        options.port = port.text.trim().toIntOrNull() ?: 0
        options.sourceRoot = sourceRoot.text.trim().ifEmpty { null }
        options.waitSeconds = waitSeconds.text.trim().toIntOrNull() ?: -1
    }

    override fun createEditor(): JComponent = panel
}
