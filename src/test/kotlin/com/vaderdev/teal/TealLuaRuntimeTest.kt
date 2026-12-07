package com.vaderdev.teal

import com.intellij.openapi.util.SystemInfo
import com.vaderdev.teal.TealLuaRuntime.Failure
import com.vaderdev.teal.TealLuaRuntime.Runtime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TealLuaRuntimeTest {

    @TempDir
    lateinit var tmp: File

    @Test
    fun `the tl library reaches the server as TEAL_SERVER_TL, auto by leaving it unset`() {
        assertEquals(emptyMap<String, String>(), TlLibrary().environment())
        assertEquals(mapOf("TEAL_SERVER_TL" to "bundled"), TlLibrary(TlLibrary.Source.BUNDLED, "/x/tl.lua").environment())
        assertEquals(mapOf("TEAL_SERVER_TL" to "/x/tl.lua"), TlLibrary(TlLibrary.Source.FILE, " /x/tl.lua ").environment())
    }

    @Test
    fun `a failed check is cut down to its first line, without the program name`() {
        val stderr = "teal-server: cannot load tl from /x/tl.lua: cannot open /x/tl.lua\n"
        assertEquals("cannot load tl from /x/tl.lua: cannot open /x/tl.lua", TealLuaRuntime.errorLine(stderr, "/usr/bin/lua"))
        val uncaught = """
            /usr/bin/lua: /tmp/s/server.lua:3: attempt to call a nil value
            stack traceback:
        """.trimIndent()
        assertEquals("/tmp/s/server.lua:3: attempt to call a nil value", TealLuaRuntime.errorLine(uncaught, "/usr/bin/lua"))
        assertNull(TealLuaRuntime.errorLine("\n  \n", "lua"))
    }

    @Test
    fun `the probe runs the server's check and reports its line, or its error`() {
        assumeFalse(SystemInfo.isWindows, "the fake interpreters are shell scripts")
        val server = File(tmp, "server.lua")
        // Answers only to `<server> --check`, echoing the tl choice it was given.
        val passing = script(
            "passing",
            """
            [ "${'$'}1" = "${server.absolutePath}" ] && [ "${'$'}2" = "--check" ] || exit 2
            printf 'Lua 5.4; tl 0.24.9 (%s)\n' "${'$'}TEAL_SERVER_TL"
            """.trimIndent(),
        )
        val failing = script(
            "failing",
            """
            echo "teal-server: tl 0.0.1 at /x/tl.lua is too old, this server needs tl 0.24.8 or newer" >&2
            exit 1
            """.trimIndent(),
        )
        val environment = mapOf("TEAL_SERVER_TL" to "bundled")

        assertEquals(
            Runtime(passing, environment, "Lua 5.4; tl 0.24.9 (bundled)"),
            TealLuaRuntime.probe(passing, environment, server),
        )
        assertEquals(
            Failure.CheckFailed(failing, "tl 0.0.1 at /x/tl.lua is too old, this server needs tl 0.24.8 or newer"),
            TealLuaRuntime.probe(failing, emptyMap(), server),
        )
        val missing = File(tmp, "missing").path
        assertTrue(TealLuaRuntime.probe(missing, emptyMap(), server) is Failure.NotRunnable)
    }

    @Test
    fun `the probe ends with the interpreter, not with a background child still holding stdout`() {
        assumeFalse(SystemInfo.isWindows, "the fake interpreter is a shell script")
        val lua = script("lua", "sleep 30 &\necho 'Lua 5.4; tl 0.24.8 (bundled)'")

        val started = System.nanoTime()
        val probed = TealLuaRuntime.probe(lua, emptyMap(), File(tmp, "server.lua"))

        assertEquals(Runtime(lua, emptyMap(), "Lua 5.4; tl 0.24.8 (bundled)"), probed)
        assertTrue(System.nanoTime() - started < 5_000_000_000L, "waited for the background child")
    }

    private fun script(name: String, body: String): String =
        File(tmp, name).apply {
            writeText("#!/bin/sh\n$body\n")
            setExecutable(true)
        }.path
}
