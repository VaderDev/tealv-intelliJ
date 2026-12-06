package com.vaderdev.teal.download

import com.intellij.util.system.CpuArch
import com.sun.net.httpserver.HttpServer
import com.vaderdev.teal.download.Platform.Os
import com.vaderdev.teal.download.ReleaseAsset.Packaging
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.fileStore
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ToolCacheTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var server: HttpServer
    private val files = ConcurrentHashMap<String, ByteArray>()
    private val hits = ConcurrentHashMap<String, AtomicInteger>()

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            hits.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
            val body = files[path]
            when {
                body == null -> exchange.sendResponseHeaders(404, -1)
                // Promises twice the bytes it sends; closing short of that drops the connection
                path.startsWith("/truncated/") -> {
                    exchange.sendResponseHeaders(200, body.size * 2L)
                    exchange.responseBody.write(body)
                    exchange.responseBody.flush()
                }
                else -> {
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.write(body)
                }
            }
            runCatching { exchange.close() }
        }
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
    }

    private fun serve(path: String, body: ByteArray): String {
        files[path] = body
        return "http://127.0.0.1:${server.address.port}$path"
    }

    private fun hitsOf(path: String): Int = hits[path]?.get() ?: 0

    private val cacheRoot: Path get() = tmp.resolve("cache")

    private fun partials(): List<Path> =
        cacheRoot.resolve(".partial").takeIf { it.exists() }?.listDirectoryEntries().orEmpty()

    private fun posix(path: Path) = path.fileStore().supportsFileAttributeView("posix")

    private fun isExecutable(file: Path) = PosixFilePermission.OWNER_EXECUTE in file.getPosixFilePermissions()

    @Test
    fun `a zip is downloaded, checked, unpacked and its named executables marked`() {
        val zip = zip("bin/tool" to "#!/bin/sh\n", "README" to "hello")
        val url = serve("/v1/tool-linux.zip", zip)
        val asset = ReleaseAsset(url, sha256Hex(zip), Packaging.ZIP, executables = listOf("bin/tool"))

        val folder = ToolCache(cacheRoot).fetch(asset, "tool-1-linux")

        assertEquals(cacheRoot.resolve("tool-1-linux"), folder)
        assertEquals("hello", folder.resolve("README").readText())
        if (posix(folder)) assertTrue(isExecutable(folder.resolve("bin/tool")))
        assertEquals(emptyList<Path>(), partials())
    }

    @Test
    fun `a second fetch finds the folder without a request, from another instance too`() {
        val zip = zip("tool" to "x")
        val asset = ReleaseAsset(serve("/tool.zip", zip), sha256Hex(zip), Packaging.ZIP)

        val first = ToolCache(cacheRoot).fetch(asset, "tool")
        val second = ToolCache(cacheRoot).fetch(asset, "tool")

        assertEquals(first, second)
        assertEquals(1, hitsOf("/tool.zip"))
        assertEquals(first, ToolCache(cacheRoot).find("tool"))
    }

    @Test
    fun `a tar gz keeps the modes of its entries`() {
        val tarGz = tarGz("tool" to 0b111_101_101, "data.txt" to 0b110_100_100)
        val asset = ReleaseAsset(serve("/tool.tar.gz", tarGz), sha256Hex(tarGz), Packaging.TAR_GZ)

        val folder = ToolCache(cacheRoot).fetch(asset, "tool")

        assertEquals("tool", folder.resolve("tool").readText())
        if (posix(folder)) {
            assertTrue(isExecutable(folder.resolve("tool")))
            assertFalse(isExecutable(folder.resolve("data.txt")))
        }
    }

    @Test
    fun `a plain file lands under the last segment of its URL, unchecked when no hash is given`() {
        val url = serve("/teal-language/tl/v0.24.8/tl.lua", "return {}".toByteArray())
        val asset = ReleaseAsset("$url?raw=1", null, Packaging.FILE)

        val folder = ToolCache(cacheRoot).fetch(asset, "tl-0.24.8")

        assertEquals("return {}", folder.resolve("tl.lua").readText())
    }

    @Test
    fun `a checksum mismatch names both hashes and the URL, and leaves nothing behind`() {
        val zip = zip("tool" to "x")
        val url = serve("/tool.zip", zip)
        val expected = "0".repeat(64)

        val error = assertThrows<ToolDownloadException> {
            ToolCache(cacheRoot).fetch(ReleaseAsset(url, expected, Packaging.ZIP), "tool")
        }

        assertTrue(error.message!!.contains(url), error.message)
        assertTrue(error.message!!.contains(expected), error.message)
        assertTrue(error.message!!.contains(sha256Hex(zip)), error.message)
        assertNull(ToolCache(cacheRoot).find("tool"))
        assertEquals(emptyList<Path>(), partials())
    }

    @Test
    fun `an interrupted download names the URL and the folder, and leaves nothing behind`() {
        val zip = zip("tool" to "x".repeat(10_000))
        val url = serve("/truncated/tool.zip", zip)

        val error = assertThrows<ToolDownloadException> {
            ToolCache(cacheRoot).fetch(ReleaseAsset(url, sha256Hex(zip), Packaging.ZIP), "tool")
        }

        assertTrue(error.message!!.contains(url), error.message)
        assertTrue(error.message!!.contains(cacheRoot.resolve("tool").toString()), error.message)
        assertNull(ToolCache(cacheRoot).find("tool"))
        assertEquals(emptyList<Path>(), partials())
    }

    @Test
    fun `a missing release fails the same way`() {
        val url = "http://127.0.0.1:${server.address.port}/gone.zip"

        assertThrows<ToolDownloadException> { ToolCache(cacheRoot).fetch(ReleaseAsset(url, null, Packaging.ZIP), "tool") }
        assertNull(ToolCache(cacheRoot).find("tool"))
    }

    @Test
    fun `a folder placed by hand is used as it is`() {
        cacheRoot.resolve("tool").createDirectories().resolve("tool").writeText("own build")
        val asset = ReleaseAsset(serve("/tool.zip", zip("tool" to "x")), null, Packaging.ZIP)

        val folder = ToolCache(cacheRoot).fetch(asset, "tool")

        assertEquals("own build", folder.resolve("tool").readText())
        assertEquals(0, hitsOf("/tool.zip"))
    }

    @Test
    fun `leftovers of an earlier, killed fetch of the same name are discarded, others kept`() {
        val own = cacheRoot.resolve(".partial/tool-${UUID.randomUUID()}").createDirectories()
        val other = cacheRoot.resolve(".partial/tool-extra-${UUID.randomUUID()}").createDirectories()
        val zip = zip("tool" to "x")

        ToolCache(cacheRoot).fetch(ReleaseAsset(serve("/tool.zip", zip), sha256Hex(zip), Packaging.ZIP), "tool")

        assertFalse(own.exists())
        assertTrue(other.exists())
    }

    @Test
    fun `fetches of one folder started together download once`() {
        val zip = zip("tool" to "x".repeat(100_000))
        val asset = ReleaseAsset(serve("/tool.zip", zip), sha256Hex(zip), Packaging.ZIP)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val folders = (1..4).map { pool.submit<Path> { ToolCache(cacheRoot).fetch(asset, "tool") } }.map { it.get() }
            assertEquals(1, folders.toSet().size)
            assertEquals(1, hitsOf("/tool.zip"))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `sha256 is lowercase hex`() {
        val file = tmp.resolve("abc").also { Files.writeString(it, "abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ToolCache.sha256(file))
    }

    @Test
    fun `the OS comes from os name, and the file name from the URL without its query`() {
        assertEquals(Os.WINDOWS, Os.fromName("Windows 11"))
        assertEquals(Os.MACOS, Os.fromName("Mac OS X"))
        assertEquals(Os.LINUX, Os.fromName("Linux"))
        assertEquals(Os.OTHER, Os.fromName("FreeBSD"))
        assertTrue(Platform.current.arch != CpuArch.UNKNOWN)
        assertEquals("tl.lua", ReleaseAsset("https://x/y/tl.lua?raw=1", null, Packaging.FILE).fileName)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    /** Each entry's content is its own name. */
    private fun tarGz(vararg entries: Pair<String, Int>): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(GZIPOutputStream(bytes)).use { tar ->
            for ((name, mode) in entries) {
                val content = name.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = content.size.toLong(); this.mode = mode })
                tar.write(content)
                tar.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }
}
