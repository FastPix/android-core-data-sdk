package io.fastpix.data.utils

import io.fastpix.data.domain.listeners.PlayerListener
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class ScalingCalculationUtilTest {

    @Test
    fun `scaling for one interval adds to the totals so far`() {
        // A 1920x1080 source in a 960x540 player: half size, a 50% downscale for 1s
        val result = ScalingCalculationUtil.calculateScalingMetrics(
            ScalingCalculationUtil.Dimensions(960, 540, 1920, 1080),
            ScalingCalculationUtil.Accumulated(maxDownscale = 0.2, totalPlaybackTime = 4_000L, totalDownscalingTimeWeighted = 800.0),
            timeDelta = 1_000L,
        )

        assertEquals(0.5, result.downscalePercentage, 1e-9)
        assertEquals(0.0, result.upscalePercentage, 1e-9)
        assertEquals(0.5, result.maxDownscalePercentage, 1e-9)
        assertEquals(5_000L, result.totalPlaybackTime)
        assertEquals(1_300.0, result.totalDownscalingTimeWeighted, 1e-9)
    }

    @Test
    fun `the tracker accumulates across intervals`() {
        val tracker = ScalingTracker()
        tracker.collectDataForScaling(0L, 3840, 2160, 1920, 1080) // 2x upscale
        tracker.calculateScalingForCurrentInterval(2_000L)
        tracker.collectDataForScaling(2_000L, 960, 540, 1920, 1080) // 50% downscale
        tracker.calculateScalingForCurrentInterval(3_000L)

        assertEquals(3_000L, tracker.totalPlaybackTime)
        assertEquals(1.0, tracker.currentMaxUpscale, 1e-9)
        assertEquals(0.5, tracker.currentMaxDownscale, 1e-9)
        assertEquals(2_000.0, tracker.totalUpscalingTimeWeighted, 1e-9)
        assertEquals(500.0, tracker.totalDownscalingTimeWeighted, 1e-9)
    }

    private fun player(width: Int, height: Int, density: Float?) =
        mockk<PlayerListener> {
            every { playerWidth() } returns width
            every { playerHeight() } returns height
            every { playerPixelDensity() } returns density
        }

    @Test
    fun `scaling compares the player's pixels on screen with the video's`() {
        // QA's view: a 360x203 dp player on a 3x screen shows a 1024x576 video at 1080x609 pixels
        val (width, height) = player(360, 203, 3f).playerPixelSize()
        assertEquals(1080 to 609, width to height)
        val result = ScalingCalculationUtil.calculateScalingMetrics(
            ScalingCalculationUtil.Dimensions(width, height, 1024, 576),
            ScalingCalculationUtil.Accumulated(),
            timeDelta = 1_000L,
        )
        // A slight upscale, not the 65% downscale that comparing dp with pixels reported
        assertEquals(0.0, result.downscalePercentage, 1e-9)
        assertEquals(1080.0 / 1024 - 1, result.upscalePercentage, 1e-9)
    }

    @Test
    fun `without a density the player's size is taken as pixels`() {
        assertEquals(1280 to 720, player(1280, 720, null).playerPixelSize())
        assertEquals(1280 to 720, player(1280, 720, 0f).playerPixelSize())
    }
}
