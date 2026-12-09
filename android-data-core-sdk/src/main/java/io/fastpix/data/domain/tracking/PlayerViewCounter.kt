package io.fastpix.data.domain.tracking

/**
 * player_view_count: the views started on the current player, counting the one in progress, so
 * the first view is 1. Starts again from 0 when the SDK is initialized for a player
 */
object PlayerViewCounter {

    @Volatile
    var count: Int = 0
        private set

    fun reset() {
        count = 0
    }

    /** A view began on this player; returns its number */
    @Synchronized
    fun onViewBegin(): Int = ++count
}
