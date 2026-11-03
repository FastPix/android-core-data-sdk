package io.fastpix.data.domain.model

/** Severity of an error, as classified by the integrating app */
enum class ErrorSeverity(val wireValue: String) {
    /** Playback stopped */
    FATAL("fatal"),

    /** Playback was affected but continued */
    WARNING("warning"),

    /** Logged only; no effect on the viewer */
    INFO("info"),
}
