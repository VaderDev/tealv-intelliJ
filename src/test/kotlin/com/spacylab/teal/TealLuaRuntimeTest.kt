package com.spacylab.teal

import com.intellij.openapi.util.SystemInfo
import com.spacylab.teal.TealLuaRuntime.Failure
import com.spacylab.teal.TealLuaRuntime.Runtime
import com.spacylab.teal.server.TealServerScripts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun `versions compare by numeric parts, like the server's startup check`() {
        assertTrue(TealLuaRuntime.isOlder("0.24.7", "0.24.8"))
        assertTrue(TealLuaRuntime.isOlder("0.24", "0.24.8"))
        assertFalse(TealLuaRuntime.isOlder("0.24.8", "0.24.8"))
        assertFalse(TealLuaRuntime.isOlder("0.24.8+dev", "0.24.8"))
        assertFalse(TealLuaRuntime.isOlder("0.100.0", "0.24.8"))
        assertFalse(TealLuaRuntime.isOlder("1.0", "0.24.8"))
    }

    @Test
    fun `the pinned tl version is read from tl_pin`() {
        assertEquals("0.24.8", TealServerScripts.parseTlPin("return \"0.24.8\"\n"))
    }

    @Test
    fun `Lua's error is cut down to its first meaningful line`() {
        val stderr = """
            /usr/bin/lua: (command line):1: module 'tl' not found:
            	no field package.preload['tl']
            	no file '/usr/local/share/lua/5.4/tl.lua'
            stack traceback:
        """.trimIndent()
        assertEquals("module 'tl' not found", TealLuaRuntime.errorLine(stderr, "/usr/bin/lua"))
        assertEquals(
            "/rocks/tl.lua:12: attempt to assign to const variable 'entry'",
            TealLuaRuntime.errorLine("lua: /rocks/tl.lua:12: attempt to assign to const variable 'entry'\n", "lua"),
        )
        assertNull(TealLuaRuntime.errorLine("\n  \n", "lua"))
    }

    @Test
    fun `the probe reads tl's version, or the reason there is none`() {
        assumeFalse(SystemInfo.isWindows, "the fake interpreters are shell scripts")
        val current = script("current", "printf '0.24.9'")
        val old = script("old", "printf '0.24.1'")
        val bare = script(
            "bare",
            """
            echo "${'$'}0: (command line):1: module 'tl' not found:" >&2
            echo "	no field package.preload['tl']" >&2
            exit 1
            """.trimIndent(),
        )
        val environment = mapOf("LUA_PATH" to "/rocks/?.lua")

        assertEquals(Runtime(current, environment, "0.24.9"), TealLuaRuntime.probe(current, environment, "0.24.8"))
        assertEquals(Failure.TlTooOld(old, "0.24.1", "0.24.8"), TealLuaRuntime.probe(old, emptyMap(), "0.24.8"))
        assertEquals(Failure.TlMissing(bare, "module 'tl' not found"), TealLuaRuntime.probe(bare, emptyMap(), "0.24.8"))
        val missing = File(tmp, "missing").path
        assertTrue(TealLuaRuntime.probe(missing, emptyMap(), "0.24.8") is Failure.NotRunnable)
    }

    private fun script(name: String, body: String): String =
        File(tmp, name).apply {
            writeText("#!/bin/sh\n$body\n")
            setExecutable(true)
        }.path
}
