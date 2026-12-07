package com.vaderdev.teal

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.Logger
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider.PluginBundle
import java.nio.file.Path

/**
 * Vendors vscode-teal's MIT-licensed TextMate grammar (see resources/teal-textmate-bundle/LICENSE-vscode-teal,
 * and CHANGES-vscode-teal.md for our edits) as a bundle the platform's TextMate Bundles support can load. It gives
 * .tl files their file-type/icon association and the instant, text-only layer of highlighting (the TextMate route
 * in CONTEXT.md).
 *
 * TextMateBundleProvider needs a real filesystem directory, but plugin resources ship inside a jar,
 * so the bundle is extracted to a writable directory on every call rather than read in place.
 */
class TealTextMateBundleProvider : TextMateBundleProvider {

    override fun getBundles(): List<PluginBundle> = listOfNotNull(extractBundle()?.let { PluginBundle("Teal", it) })

    private fun extractBundle(): Path? {
        val target = Path.of(PathManager.getSystemPath(), "teal-intellij", "textmate-bundle")
        return try {
            PluginResources.extract("teal-textmate-bundle", BUNDLE_FILES, target)
            target
        } catch (e: Exception) {
            logger.warn("Failed to extract Teal TextMate bundle", e)
            null
        }
    }

    private companion object {
        val logger = Logger.getInstance(TealTextMateBundleProvider::class.java)

        val BUNDLE_FILES = listOf(
            "package.json",
            "language-configuration.json",
            "LICENSE-vscode-teal",
            "syntaxes/teal.tmLanguage.json",
            "assets/teal_icon_flat.svg",
        )
    }
}
