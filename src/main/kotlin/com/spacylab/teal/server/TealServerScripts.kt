package com.spacylab.teal.server

import java.io.File

/**
 * The Lua scripts of the Teal server (ADR 0001, third amendment), compiled
 * from `src/main/teal/` at build time (ADR 0002), and the bundled tl, shipped
 * as resources under `/teal-server/`. `lua` can't run them from inside the
 * plugin jar, so [extractTo] copies them into a real directory first.
 */
object TealServerScripts {
    private const val RESOURCE_DIR = "/teal-server"

    // A directory inside a jar can't be enumerated portably, so the build
    // writes the list of files to files.txt, as "/"-separated relative paths.
    private fun files(): List<String> =
        resource("files.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }

    private fun resource(name: String) =
        TealServerScripts::class.java.getResourceAsStream("$RESOURCE_DIR/$name")
            ?: error("missing server resource $RESOURCE_DIR/$name")

    /** Copies every server file into [dir] and returns the entry point, `server.lua`. */
    fun extractTo(dir: File): File {
        for (name in files()) {
            val target = File(dir, name).apply { parentFile.mkdirs() }
            resource(name).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        return File(dir, "server.lua")
    }
}
