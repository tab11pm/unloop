package com.tabek.mindfulpause.overlay

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class OverlayFrameClockTest {
    private class Vsync(var alive: Boolean) : MonotonicFrameClock {
        var frames = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            if (!alive) awaitCancellation()
            frames++
            return onFrame(System.nanoTime())
        }
    }

    @Test fun framesGoOnWithoutVsyncAndReturnToIt() = runBlocking {
        val vsync = Vsync(alive = false)
        val clock = OverlayFrameClock(vsync)
        val times = withTimeout(3000) { List(5) { clock.withFrameNanos { it } } }
        assertEquals(times.sorted().distinct(), times)
        assertEquals(0, vsync.frames)
        vsync.alive = true
        assertTrue(clock.withFrameNanos { it } >= times.last())
        assertEquals(1, vsync.frames)
    }

    @Test fun aFrameRunsOnceAndKeepsItsError() = runBlocking {
        var runs = 0
        val clock = OverlayFrameClock(Vsync(alive = true))
        val error = runCatching { clock.withFrameNanos { runs++; error("boom") } }.exceptionOrNull()
        assertEquals("boom", error?.message)
        assertEquals(1, runs)
    }
}
