package com.vaderdev.teal.download

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.io.Decompressor
import com.intellij.util.io.DigestUtil
import com.intellij.util.io.HttpRequests
import com.vaderdev.teal.download.ReleaseAsset.Packaging
import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlin.io.path.exists
import kotlin.io.path.fileStore
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.inputStream
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.setPosixFilePermissions

/**
 * Downloaded tools, one folder per [ReleaseAsset] under [root]. A folder is complete or absent:
 * it is assembled in `.partial/` and renamed into place.
 */
class ToolCache(val root: Path) {

    /** The folder [name] stands for, whether or not it is there yet; files placed by hand count too. */
    fun folder(name: String): Path = root.resolve(name)

    /** [folder] if it is there, else null. */
    fun find(name: String): Path? = folder(name).takeIf { it.isDirectory() }

    /**
     * [folder] for [name], downloading and unpacking [asset] into it first unless it is there.
     * Blocks; keep it off the EDT. Failures are [ToolDownloadException]s naming the URL and the folder.
     */
    fun fetch(asset: ReleaseAsset, name: String, indicator: ProgressIndicator? = null): Path {
        val target = folder(name)
        find(name)?.let { return it }
        synchronized(lockFor(target)) {
            find(name)?.let { return it }
            discardPartials(name)
            val staging = root.resolve(PARTIAL_DIR).resolve("$name-${UUID.randomUUID()}")
            try {
                Files.createDirectories(staging)
                val content = assemble(asset, staging, indicator)
                try {
                    Files.move(content, target, StandardCopyOption.ATOMIC_MOVE)
                } catch (e: FileAlreadyExistsException) {
                    // Placed by hand meanwhile; that copy wins
                } catch (e: DirectoryNotEmptyException) {
                    // Same, on file systems that report it this way
                }
                return target
            } catch (e: ToolDownloadException) {
                throw e
            } catch (e: IOException) {
                throw ToolDownloadException(
                    "Could not install ${asset.url} into $target: ${e.message ?: e}. " +
                        "Without network access, download it elsewhere and unpack it into that folder.",
                    e,
                )
            } finally {
                staging.toFile().deleteRecursively()
            }
        }
    }

    // Stage: download into staging/, then unpack into staging/content, which becomes the folder
    private fun assemble(asset: ReleaseAsset, staging: Path, indicator: ProgressIndicator?): Path {
        indicator?.text = "Downloading ${asset.fileName}"
        val download = staging.resolve(DOWNLOAD_FILE)
        HttpRequests.request(asset.url).productNameAsUserAgent().saveToFile(download, indicator)
        indicator?.checkCanceled()

        if (asset.sha256 != null) {
            val actual = sha256(download)
            if (!actual.equals(asset.sha256, ignoreCase = true)) {
                throw ToolDownloadException("${asset.url}: SHA-256 is $actual, expected ${asset.sha256}")
            }
        }

        val content = Files.createDirectories(staging.resolve(CONTENT_DIR))
        when (asset.packaging) {
            Packaging.ZIP -> Decompressor.Zip(download).withZipExtensions().extract(content)
            Packaging.TAR_GZ -> GZIPInputStream(download.inputStream()).use { Decompressor.Tar(it).extract(content) }
            Packaging.FILE -> Files.move(download, content.resolve(asset.fileName))
        }
        if (content.fileStore().supportsFileAttributeView("posix")) {
            for (executable in asset.executables) {
                val file = content.resolve(executable)
                file.setPosixFilePermissions(file.getPosixFilePermissions() + EXECUTE)
            }
        }
        return content
    }

    // Left behind by a crashed or killed IDE; only ever touched under the lock for their name
    private fun discardPartials(name: String) {
        val partials = root.resolve(PARTIAL_DIR)
        if (!partials.exists()) return
        partials.listDirectoryEntries("$name-*")
            .filter { it.name.length == name.length + 1 + UUID_LENGTH }
            .forEach { it.toFile().deleteRecursively() }
    }

    companion object {
        private const val PARTIAL_DIR = ".partial"
        private const val DOWNLOAD_FILE = "download"
        private const val CONTENT_DIR = "content"
        private const val UUID_LENGTH = 36
        private val EXECUTE = setOf(
            PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_EXECUTE,
        )

        // Per target folder, across instances: two debug sessions starting at once share one download
        private val locks = ConcurrentHashMap<Path, Any>()

        private fun lockFor(target: Path): Any = locks.computeIfAbsent(target.toAbsolutePath().normalize()) { Any() }

        /** `<IDE system dir>/teal`, kept across plugin updates. */
        val default: ToolCache by lazy { ToolCache(Path.of(PathManager.getSystemPath(), "teal")) }

        internal fun sha256(file: Path): String {
            val digest = DigestUtil.sha256()
            DigestUtil.updateContentHash(digest, file)
            return HexFormat.of().formatHex(digest.digest())
        }
    }
}

class ToolDownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)
