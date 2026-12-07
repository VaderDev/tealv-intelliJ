package com.vaderdev.teal.debug

/**
 * What an emmylua_dap error says about its connection to the host application's emmy_core. Read from the
 * text only: emmylua_dap forwards the OS error's wording, which differs per platform.
 */
enum class HostConnectionError {
    /** Nothing listens there (yet); emmy_core never saw the attempt. */
    REFUSED,

    /** emmylua_dap's own 5 s connect timeout. */
    TIMED_OUT,

    /** An established connection is gone, the host most likely ended. */
    LOST;

    companion object {
        // Rust's io::Error text per OS: "Connection refused (os error 111)" on Linux, "(os error 61)" on macOS,
        // "...actively refused it. (os error 10061)" on Windows; emmylua_dap's own "connect 127.0.0.1:9966 timeout"
        private val markers = listOf(
            REFUSED to listOf("refused"),
            TIMED_OUT to listOf("timeout", "timed out"),
            // 10054/10053 on Windows ("forcibly closed", "aborted"), ECONNRESET/EPIPE elsewhere, and emmylua_dap's
            // "not connected" once it dropped the stream
            LOST to listOf("forcibly closed", "reset by peer", "broken pipe", "aborted", "not connected"),
        )

        /** Null when [text] is about something else. */
        fun of(text: String?): HostConnectionError? {
            val lower = text?.lowercase() ?: return null
            return markers.firstOrNull { (_, words) -> words.any { it in lower } }?.first
        }
    }
}
