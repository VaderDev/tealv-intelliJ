package com.spacylab.teal.server

import java.io.File

/**
 * The Lua scripts of the Teal server (ADR 0001, third amendment), compiled
 * from `src/main/teal/` at build time (ADR 0002) and shipped as resources
 * under `/teal-server/`. `lua` can't run them from inside the plugin jar, so
 * [extractTo] copies them into a real directory first.
 */
object TealServerScripts {
    private const val RESOURCE_DIR = "/teal-server"

    // A directory inside a jar can't be enumerated portably, so the build
    // writes the list of scripts to files.txt.
    private fun files(): List<String> =
        resource("files.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }

    private fun resource(name: String) =
        TealServerScripts::class.java.getResourceAsStream("$RESOURCE_DIR/$name")
            ?: error("missing server resource $RESOURCE_DIR/$name")

    /** The oldest `tl` the server accepts at startup: the build's pinned version. */
    val pinnedTlVersion: String by lazy {
        parseTlPin(resource("tl_pin.lua").bufferedReader().use { it.readText() })
    }

    /** `return "0.24.8"` -> "0.24.8". */
    internal fun parseTlPin(source: String): String =
        Regex(""""([^"]+)"""").find(source)?.groupValues?.get(1)
            ?: error("no version in $RESOURCE_DIR/tl_pin.lua: $source")

    /** Copies every server script into [dir] and returns the entry point, `server.lua`. */
    fun extractTo(dir: File): File {
        dir.mkdirs()
        for (name in files()) {
            resource(name).use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
        }
        return File(dir, "server.lua")
    }
}
