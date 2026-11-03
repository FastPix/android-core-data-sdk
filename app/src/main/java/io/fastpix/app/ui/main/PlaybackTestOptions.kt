package io.fastpix.app.ui.main

import android.content.Context

/**
 * Playback options set on the video list before a video opens, so they are in place when the
 * view begins: player_autoplay_on, player_default_muted_on, player_loop_on, player_controls_on.
 * [controlsOn]: Media3's default controls when true, the sample's custom controls when false
 */
class PlaybackTestOptions(context: Context) {

    private val prefs = context.getSharedPreferences("fastpix_sample_playback", Context.MODE_PRIVATE)

    var autoPlay: Boolean
        get() = prefs.getBoolean(AUTO_PLAY, true)
        set(value) = prefs.edit().putBoolean(AUTO_PLAY, value).apply()

    var startMuted: Boolean
        get() = prefs.getBoolean(START_MUTED, false)
        set(value) = prefs.edit().putBoolean(START_MUTED, value).apply()

    var loop: Boolean
        get() = prefs.getBoolean(LOOP, false)
        set(value) = prefs.edit().putBoolean(LOOP, value).apply()

    var controlsOn: Boolean
        get() = prefs.getBoolean(CONTROLS_ON, true)
        set(value) = prefs.edit().putBoolean(CONTROLS_ON, value).apply()

    private companion object {
        const val AUTO_PLAY = "auto_play"
        const val START_MUTED = "start_muted"
        const val LOOP = "loop"
        const val CONTROLS_ON = "controls_on"
    }
}
