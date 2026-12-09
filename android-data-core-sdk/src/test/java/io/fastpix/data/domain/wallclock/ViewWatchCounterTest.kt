package io.fastpix.data.domain.wallclock

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewWatchCounterTest {

    @After
    fun tearDown() = ViewWatchCounter.destroy()

    @Test
    fun `counts running time exactly, without pauses, and keeps part-ticks`() {
        ViewWatchCounter.destroy()
        ViewWatchCounter.start()
        Thread.sleep(130)
        ViewWatchCounter.pause()
        val first = ViewWatchCounter.value
        // A 250 ms tick counter would have counted nothing here
        assertTrue("$first", first in 120..400)

        Thread.sleep(150) // paused: not counted
        assertEquals(first, ViewWatchCounter.value)

        ViewWatchCounter.start()
        ViewWatchCounter.start() // a second start while running changes nothing
        Thread.sleep(130)
        ViewWatchCounter.pause()
        assertTrue("${ViewWatchCounter.value}", ViewWatchCounter.value - first in 120..400)
    }

    @Test
    fun `reset while running counts again from zero`() {
        ViewWatchCounter.destroy()
        ViewWatchCounter.start()
        Thread.sleep(100)
        ViewWatchCounter.reset()
        assertTrue(ViewWatchCounter.value < 50)
        Thread.sleep(60)
        assertTrue(ViewWatchCounter.value >= 50)
    }
}
