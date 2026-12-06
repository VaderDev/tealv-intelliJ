package com.spacylab.teal

import com.spacylab.teal.TealLuaRuntime.Failure
import com.spacylab.teal.TealLuaRuntime.Probe
import com.spacylab.teal.TealLuaRuntime.Result
import com.spacylab.teal.TealLuaRuntime.Runtime
import java.io.File

/**
 * Which Lua interpreters to try, in which order. OS, PATH, login shell and probe come in from
 * outside, so the rules hold the same in tests on any OS and with no real Lua.
 *
 * A configured interpreter is the only candidate. Otherwise every name in [names] is looked up
 * along PATH (each name across all of PATH before the next name), and the first interpreter
 * that loads a supported `tl` wins.
 */
internal class LuaDiscovery(
    private val windows: Boolean,
    private val path: String?,
    /** Unused on Windows; null when the shell can't be run. */
    private val loginShellEnvironment: () -> Map<String, String>?,
    private val probe: (lua: String, environment: Map<String, String>) -> Probe,
) {

    // LuaBinaries ship lua54.exe, distro packages lua5.4.
    val names: List<String> =
        listOf("lua") +
            listOf("5.5", "5.4", "5.3", "5.2", "5.1").flatMap { version ->
                listOfNotNull("lua$version", if (windows) "lua" + version.replace(".", "") else null)
            } +
            "luajit"

    /** Resolves [configured], an interpreter path, or auto-detects when it is blank. */
    fun resolve(configured: String): Result {
        val configuredLua = configured.takeIf { it.isNotBlank() }
        configuredLua?.let(::notRunnable)?.let { return Result.Unusable(listOf(it)) }

        val failures = mutableListOf<Failure>()
        fun firstUsable(interpreters: List<String>, environment: Map<String, String>): Result.Found? =
            interpreters.firstNotNullOfOrNull { lua ->
                when (val probed = probe(lua, environment)) {
                    is Runtime -> Result.Found(probed)
                    is Failure -> {
                        failures += probed
                        null
                    }
                }
            }

        val searched = directories(path)
        val interpreters = configuredLua?.let { listOf(it) } ?: find(searched)
        firstUsable(interpreters, emptyMap())?.let { return it }

        val shell = if (windows) null else loginShellEnvironment()
        var shellOnly = emptyList<String>()
        if (shell != null) {
            val luaVariables = shell.filterKeys { it.startsWith("LUA_") }
            if (luaVariables.isNotEmpty()) firstUsable(interpreters, luaVariables)?.let { return it }
            if (configuredLua == null) {
                shellOnly = directories(shell["PATH"]) - searched.toSet()
                firstUsable(find(shellOnly), luaVariables)?.let { return it }
            }
        }
        return if (failures.isNotEmpty()) Result.Unusable(failures)
        else Result.LuaMissing(names, searched + shellOnly, loginShell = shell != null)
    }

    /** The entries of a PATH value, in order; Windows entries may be quoted. */
    fun directories(pathValue: String?): List<String> =
        pathValue.orEmpty()
            .split(if (windows) ';' else ':')
            .map { it.trim().removeSurrounding("\"") }
            .filter { it.isNotEmpty() }
            .distinct()

    /** Every interpreter found in [directories], by name first, then directory order. */
    fun find(directories: List<String>): List<String> =
        names.flatMap { name -> directories.mapNotNull { interpreter(File(it), name) } }.distinct()

    // CreateProcess appends .exe to an extensionless path, so on Windows a bare `lua` file is
    // never what runs: only `lua.exe` counts. Elsewhere the executable bit decides.
    private fun interpreter(directory: File, name: String): String? =
        if (windows) File(directory, "$name.exe").takeIf { it.isFile }?.absolutePath
        else File(directory, name).takeIf { it.isFile && it.canExecute() }?.absolutePath

    private fun notRunnable(lua: String): Failure.NotRunnable? {
        val file = File(lua)
        val reason = when {
            !file.exists() -> "no such file"
            !file.isFile -> "not a file"
            !windows && !file.canExecute() -> "not executable"
            else -> return null
        }
        return Failure.NotRunnable(lua, reason)
    }
}
