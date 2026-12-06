package com.spacylab.teal

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.util.SystemInfo
import com.spacylab.teal.server.TealServerScripts
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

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

    private const val PROBE_TIMEOUT_SECONDS = 10L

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
        val process = try {
            GeneralCommandLine(lua, server.absolutePath, "--check")
                .withEnvironment(environment)
                .createProcess()
        } catch (e: Exception) {
            return Failure.NotRunnable(lua, e.message ?: e.toString())
        }
        val output = capture(process)
            ?: return Failure.NotRunnable(lua, "no answer within $PROBE_TIMEOUT_SECONDS s")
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
        val process = try {
            ProcessBuilder(shell, "-lc", "env").start()
        } catch (e: Exception) {
            return null
        }
        val output = capture(process)?.takeIf { it.exitCode == 0 } ?: return null
        return output.stdout.lineSequence()
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    private class Output(val exitCode: Int, val stdout: String, val stderr: String)

    // Both streams drain on their own threads: a child blocked on a full stderr pipe never exits.
    // The reads are bounded too, since a background job started by a shell rc can hold stdout open.
    private fun capture(process: Process): Output? {
        val stdout = drain(process.inputStream)
        val stderr = drain(process.errorStream)
        if (!process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        return try {
            Output(
                process.exitValue(),
                stdout.get(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                stderr.get(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun drain(stream: InputStream): FutureTask<String> =
        FutureTask { stream.bufferedReader().use { it.readText() } }
            .also { Thread(it, "Teal Lua probe").apply { isDaemon = true }.start() }
}
