package com.vaderdev.teal.server

import com.vaderdev.teal.PluginResources
import java.io.File

/**
 * The Lua scripts of the Teal server (ADR 0001, third amendment), compiled
 * from `src/main/teal/` at build time (ADR 0002), and the bundled tl, shipped
 * as resources under `/teal-server/`. `lua` can't run them from inside the
 * plugin jar, so [extractTo] copies them into a real directory first.
 */
object TealServerScripts {
    private const val RESOURCE_DIR = "teal-server"

    /** Copies every server file into [dir] and returns the entry point, `server.lua`. */
    fun extractTo(dir: File): File {
        // A directory inside a jar can't be enumerated portably, so the build lists its files,
        // "/"-separated relative paths, in files.txt
        val files = PluginResources.open("$RESOURCE_DIR/files.txt").bufferedReader().use { it.readLines() }
            .filter { it.isNotBlank() }
        PluginResources.extract(RESOURCE_DIR, files, dir.toPath())
        return File(dir, "server.lua")
    }
}
