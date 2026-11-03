package io.fastpix.data.domain.model

data class ErrorModel(
    var errorCode: String? = null,
    var errorMessage: String? = null,
    /** The app's classification of how serious the error is; null when unclassified */
    var severity: ErrorSeverity? = null,
    /**
     * True when the error is a business rule (e.g. geo-block, entitlement), false when the app
     * classified it as a technical fault, null when the app did not classify it
     */
    var isBusinessException: Boolean? = null,
    /** A longer description of the error (cause, failing request, player state); sent as player_error_context */
    var errorContext: String? = null,
) {
    /** Binary compatibility with SDK 1.3.1: the constructor as 1.3.1 compiled it. Hidden from source */
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    constructor(
        errorCode: String? = null,
        errorMessage: String? = null,
    ) : this(errorCode, errorMessage)

    /** Binary compatibility with SDK 1.3.1: copy as 1.3.1 compiled it; keeps the newer fields */
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    fun copy(
        errorCode: String? = this.errorCode,
        errorMessage: String? = this.errorMessage,
    ): ErrorModel = copy(errorCode = errorCode, errorMessage = errorMessage)
}
