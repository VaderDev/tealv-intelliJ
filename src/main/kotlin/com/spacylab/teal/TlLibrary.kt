package com.spacylab.teal

/**
 * Which tl library the Teal server loads. The server makes the choice itself (`tl_select`),
 * told through the TEAL_SERVER_TL variable that [environment] holds.
 */
data class TlLibrary(val source: Source = Source.AUTO, val file: String = "") {

    enum class Source {
        /** The interpreter's own tl if not older than the bundled one, else the bundled one. */
        AUTO,
        BUNDLED,

        /** The tl.lua at [file], e.g. one vendored by a project. */
        FILE,
    }

    // Another source (a downloaded tl, say) maps onto a tl.lua path like FILE does.
    fun environment(): Map<String, String> = when (source) {
        Source.AUTO -> emptyMap()
        Source.BUNDLED -> mapOf(VARIABLE to "bundled")
        Source.FILE -> mapOf(VARIABLE to file.trim())
    }

    private companion object {
        const val VARIABLE = "TEAL_SERVER_TL"
    }
}
