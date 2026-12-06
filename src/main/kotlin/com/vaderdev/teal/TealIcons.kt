package com.vaderdev.teal

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

object TealIcons {
    /** vscode-teal's icon, vendored under its MIT license (resources/teal-textmate-bundle/LICENSE-vscode-teal). */
    val FILE: Icon by lazy { IconLoader.getIcon("/icons/teal.svg", TealIcons::class.java) }
}
