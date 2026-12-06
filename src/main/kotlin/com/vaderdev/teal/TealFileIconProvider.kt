package com.vaderdev.teal

import com.intellij.ide.FileIconProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

/**
 * Shows the Teal icon for .tl files in the project tree, editor tabs, etc. Icon selection only - doesn't
 * touch file-type/language association, so it can't conflict with the TextMate-driven highlighting the
 * way a custom FileType would.
 */
class TealFileIconProvider : FileIconProvider {

    override fun getIcon(file: VirtualFile, flags: Int, project: Project?): Icon? =
        if (file.extension == "tl") TealIcons.FILE else null
}
