package io.fastpix.data.domain.model

data class PlayerDataDetails(
    var playerName: String?,
    var playerVersion: String?,
    /** URL of the poster image shown before playback. Pass-through: sent only when the app supplies it */
    var playerPoster: String? = null,
) {
    /** Binary compatibility with SDK 1.3.1: the constructor as 1.3.1 compiled it. Hidden from source */
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    constructor(playerName: String?, playerVersion: String?) : this(playerName, playerVersion, null)

    /** Binary compatibility with SDK 1.3.1: copy as 1.3.1 compiled it; keeps the newer fields */
    @Deprecated("Kept for binaries compiled against 1.3.1", level = DeprecationLevel.HIDDEN)
    fun copy(
        playerName: String? = this.playerName,
        playerVersion: String? = this.playerVersion,
    ): PlayerDataDetails = copy(playerName = playerName, playerVersion = playerVersion, playerPoster = playerPoster)
}
