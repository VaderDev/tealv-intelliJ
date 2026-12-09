package com.vaderdev.teal.debug

import com.intellij.util.system.CpuArch
import com.vaderdev.teal.download.Platform
import com.vaderdev.teal.download.Platform.Os
import com.vaderdev.teal.download.ReleaseAsset.Packaging
import com.vaderdev.teal.download.ToolCache
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

class TealDebugAdapterTest {

    @TempDir
    lateinit var tmp: Path

    @Test
    fun `the launch asks emmylua_dap to connect to the host, with Teal and Lua extensions`() {
        val parameters = TealDebugAdapterDescriptor.launchParameters(HostEndpoint("127.0.0.1", 9966, "/work/teal"))

        assertEquals(
            mapOf(
                "type" to "emmylua_new",
                "request" to "launch",
                "host" to "127.0.0.1",
                "port" to 9966,
                "sourcePaths" to listOf("/work/teal"),
                "ext" to listOf(".tl", ".lua"),
                "ideConnectDebugger" to true,
            ),
            parameters,
        )
    }

    @Test
    fun `without a source root, sourcePaths is still sent, empty`() {
        assertEquals(emptyList<String>(), TealDebugAdapterDescriptor.launchParameters(HostEndpoint())["sourcePaths"])
    }

    @Test
    fun `breakpoints go into Teal and Lua files, nothing else`() {
        for (name in listOf("hello-teal.tl", "pricing.d.tl", "hello-lua.lua")) {
            assertTrue(TealDebugAdapterFactory.isDebuggable(name), name)
        }
        for (name in listOf("tlconfig.json", "main.cpp", "notes.tlx", "tl")) {
            assertFalse(TealDebugAdapterFactory.isDebuggable(name), name)
        }
    }

    @Test
    fun `a new configuration attaches to 127_0_0_1 9966, blanks fall back to the defaults`() {
        assertEquals(HostEndpoint("127.0.0.1", 9966, null), TealDebugOptions().endpoint(10))

        val options = TealDebugOptions().apply {
            host = "  "
            port = 9000
            sourceRoot = " /work/teal "
        }
        assertEquals(HostEndpoint("127.0.0.1", 9000, "/work/teal"), options.endpoint(10))
        assertNull(TealDebugOptions().apply { sourceRoot = " " }.endpoint(10).sourceRoot)
    }

    @Test
    fun `a new configuration waits as the IDE says, a negative wait is refused`() {
        assertEquals(10, TealDebugOptions().endpoint(10).waitSeconds)
        assertNull(TealDebugOptions().endpoint(null).waitSeconds)
        assertEquals(30, TealDebugOptions().apply { waitSeconds = 0 }.endpoint(30).waitSeconds)
        assertNull(HostEndpoint(waitSeconds = 0).problem())
        assertNull(HostEndpoint(waitSeconds = null).problem())
        assertEquals("Wait for the host must be 0 seconds or more", HostEndpoint(waitSeconds = -1).problem())
    }

    @Test
    fun `a configuration off the IDE settings waits its own seconds, or until stopped whatever they hold`() {
        val options = TealDebugOptions().apply {
            useIdeWait = false
            waitSeconds = 0
        }
        assertEquals(0, options.endpoint(30).waitSeconds)

        options.apply {
            waitSeconds = -1
            waitUntilStopped = true
        }
        assertNull(options.endpoint(30).waitSeconds)
        assertNull(options.endpoint(30).problem())
        assertEquals(-1, options.apply { waitUntilStopped = false }.endpoint(30).waitSeconds)
    }

    @Test
    fun `the console and the settings describe a wait`() {
        assertEquals("up to 10 s", HostEndpoint.describeWait(10))
        assertEquals("until stopped", HostEndpoint.describeWait(null))
    }

    @Test
    fun `each supported platform has its own pinned asset, folder and executable`() {
        val cache = ToolCache(tmp)
        val adapters = EmmyLuaDap.supportedPlatforms.map { EmmyLuaDap.forPlatform(it, cache)!! }

        for (adapter in adapters) {
            val asset = adapter.asset
            assertTrue(asset.url.startsWith("https://github.com/EmmyLuaLs/emmylua_dap/releases/download/0.5.0/emmylua_dap-"), asset.url)
            assertTrue(asset.sha256!!.matches(Regex("[0-9a-f]{64}")), asset.sha256)
            val windows = adapter.platform.os == Os.WINDOWS
            assertEquals(if (windows) Packaging.ZIP else Packaging.TAR_GZ, asset.packaging)
            assertEquals(listOf(if (windows) "emmylua_dap.exe" else "emmylua_dap"), asset.executables)
            assertTrue(adapter.folderName.startsWith("emmylua_dap-0.5.0-"), adapter.folderName)
        }
        assertEquals(adapters.size, adapters.map { it.asset.sha256 }.toSet().size)
        assertEquals(adapters.size, adapters.map { it.folderName }.toSet().size)
        assertEquals(
            "emmylua_dap-0.5.0-win32-x64",
            EmmyLuaDap.forPlatform(Platform(Os.WINDOWS, CpuArch.X86_64), cache)!!.folderName,
        )
        assertEquals(
            "emmylua_dap-0.5.0-linux-x64-glibc.2.17",
            EmmyLuaDap.forPlatform(Platform(Os.LINUX, CpuArch.X86_64), cache)!!.folderName,
        )
    }

    @Test
    fun `an unsupported platform has no adapter, and a message saying which`() {
        val platform = Platform(Os.LINUX, CpuArch.X86)

        assertNull(EmmyLuaDap.forPlatform(platform, ToolCache(tmp)))
        assertEquals("emmylua_dap 0.5.0 has no build for LINUX X86", EmmyLuaDap.unsupported(platform))
    }

    @Test
    fun `the executable counts as installed once it is in its folder, downloaded or placed by hand`() {
        val adapter = EmmyLuaDap.forPlatform(Platform(Os.LINUX, CpuArch.X86_64), ToolCache(tmp))!!
        assertNull(adapter.installedExecutable())

        adapter.folder.createDirectories().resolve("emmylua_dap").writeText("")

        assertEquals(tmp.resolve("emmylua_dap-0.5.0-linux-x64-glibc.2.17/emmylua_dap"), adapter.installedExecutable())
    }
}
