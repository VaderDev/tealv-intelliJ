package com.spacylab.teal

import com.intellij.openapi.util.SystemInfo
import com.spacylab.teal.TealLuaRuntime.Failure
import com.spacylab.teal.TealLuaRuntime.Probe
import com.spacylab.teal.TealLuaRuntime.Result
import com.spacylab.teal.TealLuaRuntime.Runtime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The search rules, against fake interpreters in temp dirs and a fake probe; no real Lua involved. */
class LuaDiscoveryTest {

    @TempDir
    lateinit var tmp: File

    private val probed = mutableListOf<Pair<String, Map<String, String>>>()

    // Passes the check only for the interpreters in `passing`; records every probe.
    private fun probe(vararg passing: File): (String, Map<String, String>) -> Probe = { lua, environment ->
        probed += lua to environment
        if (passing.any { it.absolutePath == lua }) Runtime(lua, environment, CHECK) else refused(lua)
    }

    private fun refused(lua: String) = Failure.CheckFailed(lua, "cannot load the bundled tl")

    private val noLoginShell: () -> Map<String, String>? = { fail("the login shell must not be consulted") }

    private fun dir(name: String): File = File(tmp, name).apply { mkdirs() }

    private fun interpreter(dir: File, name: String, executable: Boolean = true): File =
        File(dir, name).apply {
            writeText("")
            setExecutable(executable)
        }

    private fun windows(path: String, probe: (String, Map<String, String>) -> Probe = probe()) =
        LuaDiscovery(windows = true, path = path, loginShellEnvironment = noLoginShell, probe = probe)

    private fun unix(
        path: String,
        loginShell: () -> Map<String, String>? = { null },
        probe: (String, Map<String, String>) -> Probe = probe(),
    ): LuaDiscovery {
        assumeFalse(SystemInfo.isWindows, "a drive letter clashes with the ':' PATH separator")
        return LuaDiscovery(windows = false, path = path, loginShellEnvironment = loginShell, probe = probe)
    }

    private fun probedInterpreters(): List<String> = probed.map { it.first }

    @Test
    fun `on Windows lua54 exe is found and an extensionless lua is not`() {
        val bare = dir("bare").also { interpreter(it, "lua") }
        val binaries = dir("binaries")
        val lua54 = interpreter(binaries, "lua54.exe")

        windows("$bare;$binaries").resolve("")

        assertEquals(listOf(lua54.absolutePath), probedInterpreters())
    }

    @Test
    fun `on Windows lua exe next to a bare lua is tried once, as the exe`() {
        val dir = dir("lua")
        interpreter(dir, "lua")
        val exe = interpreter(dir, "lua.exe")

        windows(dir.path).resolve("")

        assertEquals(listOf(exe.absolutePath), probedInterpreters())
    }

    @Test
    fun `each name is looked up across all of PATH before the next name`() {
        val first = dir("first")
        val second = dir("second")
        val lua54 = interpreter(first, "lua54.exe")
        val lua = interpreter(second, "lua.exe")
        val luajit = interpreter(first, "luajit.exe")

        windows("$first;$second").resolve("")

        assertEquals(listOf(lua, lua54, luajit).map { it.absolutePath }, probedInterpreters())
    }

    @Test
    fun `quoted and empty Windows PATH entries are handled`() {
        val dir = dir("Program Files")
        val lua = interpreter(dir, "lua.exe")

        windows("\"$dir\";;").resolve("")

        assertEquals(listOf(lua.absolutePath), probedInterpreters())
    }

    @Test
    fun `outside Windows only executable files count, and Windows-style names are not searched`() {
        val plain = dir("plain").also { interpreter(it, "lua", executable = false) }
        val bin = dir("bin")
        val lua = interpreter(bin, "lua")
        interpreter(bin, "lua54")
        val lua54 = interpreter(bin, "lua5.4")

        unix("$plain:$bin").resolve("")

        assertEquals(listOf(lua, lua54).map { it.absolutePath }, probedInterpreters())
    }

    @Test
    fun `the first interpreter that passes the check wins, after the ones that don't`() {
        val dir = dir("bin")
        interpreter(dir, "lua.exe")
        val lua54 = interpreter(dir, "lua5.4.exe")
        interpreter(dir, "luajit.exe")

        val result = windows(dir.path, probe(lua54)).resolve("")

        assertEquals(lua54.absolutePath, (result as Result.Found).runtime.lua)
        assertEquals(2, probed.size)
    }

    @Test
    fun `when every interpreter fails, all failures are reported, the first leading`() {
        val dir = dir("bin")
        val lua = interpreter(dir, "lua.exe")
        val luajit = interpreter(dir, "luajit.exe")

        val result = windows(dir.path).resolve("")

        assertEquals(
            Result.Unusable(listOf(lua, luajit).map { refused(it.absolutePath) }),
            result,
        )
    }

    @Test
    fun `with nothing on PATH, Windows reports the names and directories searched, no login shell`() {
        val empty = dir("empty")
        val discovery = windows(empty.path)

        val result = discovery.resolve("")

        assertEquals(Result.LuaMissing(discovery.names, listOf(empty.path), loginShell = false), result)
        assertTrue("lua54" in discovery.names)
    }

    @Test
    fun `a configured interpreter wins over PATH`() {
        interpreter(dir("bin"), "lua.exe")
        val configured = interpreter(dir("custom"), "my-lua.exe")

        val result = windows(dir("bin").path, probe(configured)).resolve(configured.path)

        assertEquals(configured.path, (result as Result.Found).runtime.lua)
        assertEquals(listOf(configured.path), probedInterpreters())
    }

    @Test
    fun `a configured interpreter that fails does not fall back to PATH`() {
        val onPath = dir("bin").also { interpreter(it, "lua.exe") }
        val configured = interpreter(dir("custom"), "lua.exe")

        val result = windows(onPath.path, probe(File(onPath, "lua.exe"))).resolve(configured.path)

        assertEquals(Result.Unusable(listOf(refused(configured.path))), result)
        assertEquals(listOf(configured.path), probedInterpreters())
    }

    @Test
    fun `a missing configured interpreter fails naming its path, without probing anything`() {
        val onPath = dir("bin").also { interpreter(it, "lua.exe") }
        val missing = File(tmp, "nowhere/lua.exe").path

        val result = windows(onPath.path).resolve(missing)

        assertEquals(Result.Unusable(listOf(Failure.NotRunnable(missing, "no such file"))), result)
        assertEquals(emptyList<String>(), probedInterpreters())
    }

    @Test
    fun `outside Windows the login shell's LUA variables are tried next`() {
        val bin = dir("bin")
        val lua = interpreter(bin, "lua")
        val shell = mapOf("PATH" to bin.path, "LUA_PATH_5_4" to "/rocks/?.lua", "HOME" to "/home/u")
        val passesWithRocks: (String, Map<String, String>) -> Probe = { candidate, environment ->
            probed += candidate to environment
            if ("LUA_PATH_5_4" in environment) Runtime(candidate, environment, CHECK) else refused(candidate)
        }

        val result = unix(bin.path, { shell }, passesWithRocks).resolve("")

        assertEquals(Runtime(lua.absolutePath, mapOf("LUA_PATH_5_4" to "/rocks/?.lua"), CHECK), (result as Result.Found).runtime)
        assertEquals(listOf(lua.absolutePath, lua.absolutePath), probedInterpreters())
    }

    @Test
    fun `outside Windows an interpreter only on the login shell's PATH is found`() {
        val homebrew = dir("homebrew")
        val lua = interpreter(homebrew, "lua")
        val system = dir("system")

        val result = unix(system.path, { mapOf("PATH" to "${system.path}:${homebrew.path}") }, probe(lua)).resolve("")

        assertEquals(Runtime(lua.absolutePath, emptyMap(), CHECK), (result as Result.Found).runtime)
    }

    @Test
    fun `outside Windows a missing interpreter reports PATH and the login shell's PATH`() {
        val system = dir("system")
        val homebrew = dir("homebrew")
        val discovery = unix(system.path, { mapOf("PATH" to "${system.path}:${homebrew.path}") })

        val result = discovery.resolve("")

        assertEquals(Result.LuaMissing(discovery.names, listOf(system.path, homebrew.path), loginShell = true), result)
    }

    private companion object {
        const val CHECK = "Lua 5.4; tl 0.24.8 (bundled)"
    }
}
