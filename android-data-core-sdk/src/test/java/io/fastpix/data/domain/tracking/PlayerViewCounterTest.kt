package io.fastpix.data.domain.tracking

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class PlayerViewCounterTest {

    @Before
    fun setUp() = PlayerViewCounter.reset()

    @Test
    fun `the first view on a player is 1 and each later view adds one`() {
        assertEquals(0, PlayerViewCounter.count)
        assertEquals(1, PlayerViewCounter.onViewBegin())
        assertEquals(2, PlayerViewCounter.onViewBegin())
        assertEquals(2, PlayerViewCounter.count)
    }

    @Test
    fun `a new player starts again`() {
        PlayerViewCounter.onViewBegin()
        PlayerViewCounter.reset()
        assertEquals(1, PlayerViewCounter.onViewBegin())
    }
}
