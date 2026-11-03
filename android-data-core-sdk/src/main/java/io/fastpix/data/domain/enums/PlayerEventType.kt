package io.fastpix.data.domain.enums


enum class PlayerEventType {
    viewBegin,
    playerReady,
    play,
    playing,
    pause,
    seeking,
    seeked,
    buffering,
    buffered,
    ended,
    error,
    viewCompleted,
    variantChanged,
    requestFailed,
    requestCanceled,
    requestCompleted,
    pulse,

    /*
     * Ad events. The SDK tracks ads from these and sends the ad fields on the content events;
     * the ad events themselves are not sent until the collector accepts them.
     */

    /** An ad request (tag, VMAP or asset list) left */
    adRequest,

    /** The response to an ad request arrived; [io.fastpix.data.domain.model.AdModel.responseCount] says how many ads it returned */
    adResponse,

    /** An ad break opened */
    adBreakStart,

    /** An ad was selected and attached. Nothing has rendered yet: this is the attempt */
    adPlay,

    /** The ad is playing. Counts as the impression if no frame was reported yet */
    adPlaying,

    /** The ad rendered its first frame, for ad SDKs that render outside the content player */
    adImpression,

    adPause,

    /** The ad played to its end */
    adEnded,

    adError,

    /** The ad break closed and content resumed */
    adBreakEnd,

    /** The schedule contains a preroll, known before it is requested */
    prerollScheduled,

    /** The preroll was requested; only the first per view counts */
    prerollRequested,
}
