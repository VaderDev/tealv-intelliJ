package com.vaderdev.teal.download

/**
 * A downloadable file: a release archive, or a single file such as `tl.lua`. [ToolCache] unpacks it
 * into a folder of its own.
 */
data class ReleaseAsset(
    val url: String,
    /** Lowercase hex; null only where no hash can be known in advance (a version chosen at runtime). */
    val sha256: String?,
    val packaging: Packaging,
    /** Paths inside the folder that must be executable; zips carry no Unix modes when built on Windows. */
    val executables: List<String> = emptyList(),
) {
    enum class Packaging {
        ZIP,
        TAR_GZ,

        /** Stored as is, named after the last segment of the URL. */
        FILE,
    }

    val fileName: String
        get() = url.substringBefore('?').substringAfterLast('/')
}
