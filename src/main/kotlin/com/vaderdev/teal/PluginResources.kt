package com.vaderdev.teal

import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** The plugin's resources, copied out of the jar for tools that need real files (lua, the TextMate plugin). */
internal object PluginResources {

    /** The resource at [path], "/"-separated from the resource root. */
    fun open(path: String): InputStream =
        PluginResources::class.java.getResourceAsStream("/$path") ?: throw IOException("missing plugin resource /$path")

    /** Copies [names], paths relative to the resource folder [folder], into [target]; existing files are overwritten. */
    fun extract(folder: String, names: List<String>, target: Path) {
        for (name in names) {
            val destination = target.resolve(name)
            Files.createDirectories(destination.parent)
            open("$folder/$name").use { Files.copy(it, destination, StandardCopyOption.REPLACE_EXISTING) }
        }
    }
}
