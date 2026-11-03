package io.fastpix.data.utils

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
}
