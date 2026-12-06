package com.spacylab.teal

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.util.SystemInfo
import com.spacylab.teal.server.TealServerScripts
import java.io.InputStream
import java.math.BigInteger
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * How to run the Teal server: a Lua interpreter that loads the `tl` rock at a supported
 * version, plus any environment it needs to find it. [LuaDiscovery] holds the search rules.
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

    data class Runtime(
        override val lua: String,
        val environment: Map<String, String>,
        val tlVersion: String,
    ) : Probe

    sealed interface Failure : Probe {
        /** Missing, not executable, failed to start or hung. */
        data class NotRunnable(override val lua: String, val reason: String) : Failure

        /** [error]: the first line of Lua's own error, e.g. "module 'tl' not found". */
        data class TlMissing(override val lua: String, val error: String) : Failure

        data class TlTooOld(override val lua: String, val version: String, val minimum: String) : Failure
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

    private data class Cached(val configured: String, val runtime: Runtime)

    @Volatile
    private var cached: Cached? = null

    /**
     * Resolves the runtime for the [configured] interpreter path, blank to auto-detect.
     * Only success is cached, so a new setting or a fresh `tl` install shows on the next server start.
     */
    fun resolve(configured: String = ""): Result {
        val key = configured.trim()
        cached?.takeIf { it.configured == key }?.let { return Result.Found(it.runtime) }
        return detect(key).also { if (it is Result.Found) cached = Cached(key, it.runtime) }
    }

    /** Like [resolve], bypassing the cache. Spawns processes; keep it off the EDT. */
    fun detect(configured: String = ""): Result =
        LuaDiscovery(
            windows = SystemInfo.isWindows,
            path = System.getenv("PATH"),
            loginShellEnvironment = ::loginShellEnvironment,
            probe = { lua, environment -> probe(lua, environment, TealServerScripts.pinnedTlVersion) },
        ).resolve(configured.trim())

    fun invalidate() {
        cached = null
    }

    /** Asks [lua] for its `tl` version and holds it against [minimumTl]. */
    internal fun probe(lua: String, environment: Map<String, String>, minimumTl: String): Probe {
        val process = try {
            GeneralCommandLine(lua, "-e", "io.write(require('tl').version())")
                .withEnvironment(environment)
                .createProcess()
        } catch (e: Exception) {
            return Failure.NotRunnable(lua, e.message ?: e.toString())
        }
        val output = capture(process)
            ?: return Failure.NotRunnable(lua, "no answer within $PROBE_TIMEOUT_SECONDS s")
        if (output.exitCode != 0) {
            return Failure.TlMissing(lua, errorLine(output.stderr, lua) ?: "exit code ${output.exitCode}")
        }
        val version = output.stdout.trim()
        return if (isOlder(version, minimumTl)) Failure.TlTooOld(lua, version, minimumTl) else Runtime(lua, environment, version)
    }

    private val chunkPrefix = Regex("""^.*?\(command line\):\d+:\s*""")

    /**
     * The gist of a `lua -e` failure:
     * "lua: (command line):1: module 'tl' not found:" -> "module 'tl' not found".
     * An error raised inside a module keeps its location.
     */
    internal fun errorLine(stderr: String, lua: String): String? =
        stderr.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.removePrefix("$lua: ")
            ?.replace(chunkPrefix, "")
            ?.removeSuffix(":")

    /** Numeric-part comparison, as the server does at startup: "0.24.8+dev" is not older than "0.24.8". */
    internal fun isOlder(version: String, minimum: String): Boolean {
        val have = numericParts(version)
        val need = numericParts(minimum)
        for (k in 0 until maxOf(have.size, need.size)) {
            val x = have.getOrElse(k) { BigInteger.ZERO }
            val y = need.getOrElse(k) { BigInteger.ZERO }
            if (x != y) return x < y
        }
        return false
    }

    private fun numericParts(version: String): List<BigInteger> =
        Regex("""\d+""").findAll(version).map { it.value.toBigInteger() }.toList()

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
