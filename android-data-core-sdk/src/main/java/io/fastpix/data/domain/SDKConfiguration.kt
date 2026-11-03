package io.fastpix.data.domain

import io.fastpix.data.domain.listeners.PlayerListener
import io.fastpix.data.domain.model.AdDataDetails
import io.fastpix.data.domain.model.ApplicationDataDetails
import io.fastpix.data.domain.model.CustomDataDetails
import io.fastpix.data.domain.model.PlayerDataDetails
import io.fastpix.data.domain.model.VideoDataDetails
import io.fastpix.data.domain.model.ViewerDataDetails

/**
 * Configuration class for FastPix SDK initialization
 * All parameters are mandatory except enableLogging and customData
 */
data class SDKConfiguration(
    val playerData: PlayerDataDetails? = null,
    val workspaceId: String,
    val beaconUrl: String? = null,
    val videoData: VideoDataDetails? = null,
    val playerListener: PlayerListener,
    val enableLogging: Boolean = true,
    val customData: CustomDataDetails? = null,
    val applicationData: ApplicationDataDetails? = null,
    val viewerData: ViewerDataDetails? = null,
    /** The view's ad details, sent on viewBegin and viewCompleted */
    val adData: AdDataDetails? = null,
) {
    init {
        // Validate mandatory parameters
        require(workspaceId.isNotBlank()) { "Workspace ID is mandatory and cannot be blank" }
    }

    /** Binary compatibility with SDK 1.3.1: the constructor as 1.3.1 compiled it. Hidden from source */
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    constructor(
        playerData: PlayerDataDetails? = null,
        workspaceId: String,
        beaconUrl: String? = null,
        videoData: VideoDataDetails? = null,
        playerListener: PlayerListener,
        enableLogging: Boolean = true,
        customData: CustomDataDetails? = null,
    ) : this(playerData, workspaceId, beaconUrl, videoData, playerListener, enableLogging, customData, null, null)

    /** Binary compatibility with SDK 1.3.1: copy as 1.3.1 compiled it; keeps the newer fields */
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    fun copy(
        playerData: PlayerDataDetails? = this.playerData,
        workspaceId: String = this.workspaceId,
        beaconUrl: String? = this.beaconUrl,
        videoData: VideoDataDetails? = this.videoData,
        playerListener: PlayerListener = this.playerListener,
        enableLogging: Boolean = this.enableLogging,
        customData: CustomDataDetails? = this.customData,
    ): SDKConfiguration = copy(
        playerData = playerData, workspaceId = workspaceId, beaconUrl = beaconUrl, videoData = videoData,
        playerListener = playerListener, enableLogging = enableLogging, customData = customData,
        applicationData = applicationData,
    )
}