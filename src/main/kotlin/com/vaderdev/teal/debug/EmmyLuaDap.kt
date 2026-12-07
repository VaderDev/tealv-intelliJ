package com.vaderdev.teal.debug

import com.intellij.execution.ExecutionException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.system.CpuArch
import com.vaderdev.teal.download.Platform
import com.vaderdev.teal.download.Platform.Os
import com.vaderdev.teal.download.ReleaseAsset
import com.vaderdev.teal.download.ReleaseAsset.Packaging
import com.vaderdev.teal.download.ToolCache
import com.vaderdev.teal.download.ToolDownloadException
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * The debug adapter, [emmylua_dap](https://github.com/EmmyLuaLs/emmylua_dap), at its pinned version for one
 * [platform]; null from [forPlatform] where no build exists. Installed into [cache] on first use.
 */
class EmmyLuaDap private constructor(
    val platform: Platform,
    private val build: Build,
    private val cache: ToolCache,
) {
    /** One release asset; [suffix] completes `emmylua_dap-` in its file name. */
    private data class Build(val suffix: String, val sha256: String, val packaging: Packaging)

    val asset: ReleaseAsset
        get() = ReleaseAsset("$RELEASE_URL/emmylua_dap-${build.suffix}", build.sha256, build.packaging, listOf(executableName))

    /** The cache folder name, one per version and build: "emmylua_dap-0.5.0-win32-x64". */
    val folderName: String
        get() = "emmylua_dap-$VERSION-${build.suffix.removeSuffix(".zip").removeSuffix(".tar.gz")}"

    val folder: Path
        get() = cache.folder(folderName)

    private val executableName: String
        get() = if (platform.os == Os.WINDOWS) "emmylua_dap.exe" else "emmylua_dap"

    /** The executable if it is installed, downloaded or placed by hand. */
    fun installedExecutable(): Path? = folder.resolve(executableName).takeIf { it.isRegularFile() }

    /** Downloads and unpacks the build unless it is there; see [ToolCache.fetch]. */
    fun install(indicator: ProgressIndicator?): Path {
        cache.fetch(asset, folderName, indicator)
        return installedExecutable()
            ?: throw ToolDownloadException("${asset.url} holds no $executableName at its root; unpacked into $folder")
    }

    companion object {
        const val VERSION = "0.5.0"
        private const val RELEASE_URL = "https://github.com/EmmyLuaLs/emmylua_dap/releases/download/$VERSION"

        // SHA-256 of the release assets as downloaded on 2026-12-06; a version bump recomputes all of them
        private val builds = mapOf(
            Platform(Os.WINDOWS, CpuArch.X86_64) to
                Build("win32-x64.zip", "8605fbdf1ed91ded52a829bd284ea677d9e6f3610ee22e87e242e2b674d5b16d", Packaging.ZIP),
            Platform(Os.WINDOWS, CpuArch.ARM64) to
                Build("win32-arm64.zip", "e55286623d40a90a72409c845be96cadfe4bf0fa5618e14e8f0b3e8b1f0d1742", Packaging.ZIP),
            Platform(Os.MACOS, CpuArch.ARM64) to
                Build("darwin-arm64.tar.gz", "d2c53a4cd9afaa36fa2fe2e967936fd60970726af8ce617e860be738b3477f5b", Packaging.TAR_GZ),
            Platform(Os.MACOS, CpuArch.X86_64) to
                Build("darwin-x64.tar.gz", "1f48508a6af9edce493d92162e61ccfb100c8a6c6bdcc6e327ea9db319cd6758", Packaging.TAR_GZ),
            // The glibc 2.17 builds over the plain ones: they run on older distributions too
            Platform(Os.LINUX, CpuArch.X86_64) to
                Build("linux-x64-glibc.2.17.tar.gz", "3b5e7a7cb92abcd8194329499a9068c7bf1395b31fe821e30505c122c79b9848", Packaging.TAR_GZ),
            Platform(Os.LINUX, CpuArch.ARM64) to
                Build("linux-aarch64-glibc.2.17.tar.gz", "a1a898d062090d5b210eff0e7707344ebc3a9af750bcf58781fe005cc1dc3d11", Packaging.TAR_GZ),
        )

        val supportedPlatforms: Set<Platform>
            get() = builds.keys

        fun forPlatform(platform: Platform = Platform.current, cache: ToolCache = ToolCache.default): EmmyLuaDap? =
            builds[platform]?.let { EmmyLuaDap(platform, it, cache) }

        /** The adapter for this IDE's platform; fails the session where there is no build. */
        fun required(): EmmyLuaDap = forPlatform() ?: throw ExecutionException(unsupported())

        /** Why [forPlatform] gave null, for an error message. */
        fun unsupported(platform: Platform = Platform.current): String =
            "emmylua_dap $VERSION has no build for ${platform.os} ${platform.arch}"
    }
}
