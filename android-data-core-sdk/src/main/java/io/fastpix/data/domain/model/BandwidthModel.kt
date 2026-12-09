package io.fastpix.data.domain.model

data class BandwidthModel(
    var requestId: String? = null,
    var requestUrl: String? = null,
    var requestMethod: String? = null,
    var requestResponseCode: String? = null,
    var requestResponseTime: String? = null,
    var requestResponseSize: String? = null,
    var requestResponseHeaders: Map<String, String>? = null,
    var requestResponseBody: String? = null,
    var requestErrorCode: String? = null,
    var requestHostName: String? = null,
    var requestCancel: String? = null,
    var requestErrorText: String? = null,
    /**
     * Raw CMCD sent with this request: the CMCD-Object, CMCD-Request, CMCD-Session and
     * CMCD-Status header values joined with commas, or the decoded CMCD query argument
     */
    var cmcdPayload: String? = null,
) {
    // The request's timing and size, sent on requestCompleted for request latency, throughput and
    // bitrate. Declared here, not in the constructor, so the 1.3.2 constructor and copy keep their
    // signatures; copy() does not carry them

    /** When the request started, in epoch ms */
    var requestStart: Long? = null

    /** When the response started arriving (its first byte), in epoch ms */
    var requestResponseStart: Long? = null

    /** When the response finished, in epoch ms */
    var requestResponseEnd: Long? = null

    /** Bytes received */
    var requestBytesLoaded: Long? = null

    /** The bitrate the playlist declares for the rendition this request belongs to, in bits/s */
    var requestLabeledBitrate: Int? = null

    /**
     * Binary compatibility with SDK 1.3.1: the constructor as 1.3.1 compiled it. Hidden from source.
     * The parameter list is the 1.3.1 signature and cannot be shortened
     */
    @Suppress("kotlin:S107")
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    constructor(
        requestId: String? = null,
        requestUrl: String? = null,
        requestMethod: String? = null,
        requestResponseCode: String? = null,
        requestResponseTime: String? = null,
        requestResponseSize: String? = null,
        requestResponseHeaders: Map<String, String>? = null,
        requestResponseBody: String? = null,
        requestErrorCode: String? = null,
        requestHostName: String? = null,
        requestCancel: String? = null,
        requestErrorText: String? = null,
    ) : this(requestId, requestUrl, requestMethod, requestResponseCode, requestResponseTime, requestResponseSize, requestResponseHeaders, requestResponseBody, requestErrorCode, requestHostName, requestCancel, requestErrorText)

    /**
     * Binary compatibility with SDK 1.3.1: copy as 1.3.1 compiled it; keeps the newer fields.
     * The parameter list is the 1.3.1 signature and cannot be shortened
     */
    @Suppress("kotlin:S107")
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    fun copy(
        requestId: String? = this.requestId,
        requestUrl: String? = this.requestUrl,
        requestMethod: String? = this.requestMethod,
        requestResponseCode: String? = this.requestResponseCode,
        requestResponseTime: String? = this.requestResponseTime,
        requestResponseSize: String? = this.requestResponseSize,
        requestResponseHeaders: Map<String, String>? = this.requestResponseHeaders,
        requestResponseBody: String? = this.requestResponseBody,
        requestErrorCode: String? = this.requestErrorCode,
        requestHostName: String? = this.requestHostName,
        requestCancel: String? = this.requestCancel,
        requestErrorText: String? = this.requestErrorText,
    ): BandwidthModel = copy(requestId = requestId, requestUrl = requestUrl, requestMethod = requestMethod, requestResponseCode = requestResponseCode, requestResponseTime = requestResponseTime, requestResponseSize = requestResponseSize, requestResponseHeaders = requestResponseHeaders, requestResponseBody = requestResponseBody, requestErrorCode = requestErrorCode, requestHostName = requestHostName, requestCancel = requestCancel, requestErrorText = requestErrorText)
}
