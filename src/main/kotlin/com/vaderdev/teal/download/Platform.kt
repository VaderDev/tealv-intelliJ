package com.vaderdev.teal.download

import com.intellij.util.system.CpuArch

/** An OS and CPU, for picking the release asset built for them. */
data class Platform(val os: Os, val arch: CpuArch) {

    enum class Os {
        WINDOWS,
        MACOS,
        LINUX,
        OTHER;

        companion object {
            /** From the `os.name` system property: "Windows 11", "Mac OS X", "Linux". */
            fun fromName(osName: String): Os = when {
                osName.startsWith("Windows", ignoreCase = true) -> WINDOWS
                osName.startsWith("Mac", ignoreCase = true) -> MACOS
                osName.startsWith("Linux", ignoreCase = true) -> LINUX
                else -> OTHER
            }
        }
    }

    companion object {
        /** The platform the IDE runs on; an x64 IDE under Rosetta reports X86_64. */
        val current: Platform = Platform(Os.fromName(System.getProperty("os.name")), CpuArch.CURRENT)
    }
}
