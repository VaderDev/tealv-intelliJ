package com.vaderdev.teal

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.GeneralCommandLine.ParentEnvironmentType
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.openapi.util.SystemInfo
import com.vaderdev.teal.server.TealServerScripts
import java.io.File
import java.nio.file.Files

/**
 * How to run the Teal server: a Lua interpreter that passes the server's own `--check`, plus the
 * environment it needs (TEAL_SERVER_TL, LUA_PATH...). [LuaDiscovery] holds the search rules.
 *
 * IntelliJ launched from the Dock/Finder/Toolbox (not a terminal) inherits a minimal
 * environment on macOS: PATH is typically /usr/bin:/bin:/usr/sbin:/sbin, missing Homebrew's
 * /opt/homebrew/bin, and LUA_PATH/LUA_CPATH set by shell rc files for `luarocks --local`
 * installs are absent. Outside Windows, both fall back to asking a real login shell, the same
 * way a terminal would see them.
 */
object TealLuaRuntime {

    /** The outcome of probing one interpreter: a usable [Runtime] or a [Failure]. */
    sealed interface Probe {
        val lua: String
    }

    /** [check]: the server's `--check` line, e.g. "Lua 5.4; tl 0.24.8 (bundled)". */
    data class Runtime(
        override val lua: String,
        val environment: Map<String, String>,
        val check: String,
    ) : Probe

    sealed interface Failure : Probe {
        /** Missing, not executable, failed to start or hung. */
        data class NotRunnable(override val lua: String, val reason: String) : Failure

        /** [error]: the first line of the server's error, e.g. "tl 0.20.0 at /x/tl.lua is too old, ...". */
        data class CheckFailed(override val lua: String, val error: String) : Failure
    }

    sealed interface Result {
        data class Found(val runtime: Runtime) : Result

        sealed interface Failed : Result

        /** No interpreter named one of [names] in [directories]; [loginShell]: those include the login shell's PATH. */
        data class LuaMissing(val names: List<String>, val directories: List<String>, val loginShell: Boolean) : Failed

        /** Every interpreter tried failed, in probe order; the first one's failure leads. */
        data class Unusable(val failures: List<Failure>) : Failed
    }

    private const val PROBE_TIMEOUT_SECONDS = 10

    private data class Cached(val lua: String, val tl: TlLibrary, val runtime: Runtime)

    @Volatile
    private var cached: Cached? = null

    /**
     * Resolves the runtime for the [lua] interpreter path (blank to auto-detect) and [tl] library.
     * Only success is cached, so a new setting or a fresh Lua install shows on the next server start.
     */
    fun resolve(lua: String = "", tl: TlLibrary = TlLibrary()): Result {
        val configured = lua.trim()
        cached?.takeIf { it.lua == configured && it.tl == tl }?.let { return Result.Found(it.runtime) }
        return detect(configured, tl).also { if (it is Result.Found) cached = Cached(configured, tl, it.runtime) }
    }

    /** Like [resolve], bypassing the cache. Spawns processes; keep it off the EDT. */
    fun detect(lua: String = "", tl: TlLibrary = TlLibrary()): Result {
        val scripts = Files.createTempDirectory("teal-server-check").toFile()
        try {
            val server = TealServerScripts.extractTo(scripts)
            val tlEnvironment = tl.environment()
            return LuaDiscovery(
                windows = SystemInfo.isWindows,
                path = System.getenv("PATH"),
                loginShellEnvironment = ::loginShellEnvironment,
                probe = { candidate, environment -> probe(candidate, environment + tlEnvironment, server) },
            ).resolve(lua.trim())
        } finally {
            scripts.deleteRecursively()
        }
    }

    fun invalidate() {
        cached = null
    }

    /** Runs [server] with `--check` on [lua]: it loads tl and every module as a real start would. */
    internal fun probe(lua: String, environment: Map<String, String>, server: File): Probe {
        val output = try {
            run(GeneralCommandLine(lua, server.absolutePath, "--check").withEnvironment(environment))
        } catch (e: Exception) {
            return Failure.NotRunnable(lua, e.message ?: e.toString())
        }
        if (output.isTimeout) return Failure.NotRunnable(lua, "no answer within $PROBE_TIMEOUT_SECONDS s")
        if (output.exitCode != 0) {
            return Failure.CheckFailed(lua, errorLine(output.stderr, lua) ?: "exit code ${output.exitCode}")
        }
        return Runtime(lua, environment, output.stdout.trim())
    }

    /**
     * The gist of a failed check, either the server's own message or Lua's:
     * "teal-server: cannot load the bundled tl: ..." -> "cannot load the bundled tl: ...",
     * "/usr/bin/lua: server.lua:3: ..." -> "server.lua:3: ...".
     */
    internal fun errorLine(stderr: String, lua: String): String? =
        stderr.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.removePrefix("$lua: ")
            ?.removePrefix("teal-server: ")

    // LUA_PATH, LUA_CPATH and their versioned forms (LUA_PATH_5_4, ...) come from here, and PATH.
    private fun loginShellEnvironment(): Map<String, String>? {
        val shell = System.getenv("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/zsh"
        // The IDE's own environment, not the platform's copy of a login shell's (macOS)
        val commandLine = GeneralCommandLine(shell, "-lc", "env").withParentEnvironmentType(ParentEnvironmentType.SYSTEM)
        val output = try {
            run(commandLine)
        } catch (e: Exception) {
            return null
        }
        if (output.isTimeout || output.exitCode != 0) return null
        return output.stdout.lineSequence()
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    // Reads both streams while the child runs (a full stderr pipe would block it), and stops at
    // its exit even when a background job started by a shell rc still holds stdout open.
    private fun run(commandLine: GeneralCommandLine): ProcessOutput =
        CapturingProcessHandler(commandLine.withCharset(Charsets.UTF_8)).runProcess(PROBE_TIMEOUT_SECONDS * 1000)
}
