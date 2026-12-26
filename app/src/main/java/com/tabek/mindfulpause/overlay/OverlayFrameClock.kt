package com.tabek.mindfulpause.overlay

import android.view.View
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Samsung drops animation callbacks of a process it considers invisible ("stop animation in
 * background states") and learns about an overlay only after it is added. If the first frame comes
 * earlier, nobody asks for the next one and Compose waits forever with the window over the phone.
 * This clock goes on by itself when [vsync] is silent and returns to it as soon as it answers.
 */
internal class OverlayFrameClock(private val vsync: MonotonicFrameClock) : MonotonicFrameClock {
    private var patience = PATIENCE_MS
    private var last = 0L

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        var result: Result<R>? = null
        fun frame(time: Long) {
            last = maxOf(last, time)
            result = runCatching { onFrame(last) }
        }
        withTimeoutOrNull(patience) { vsync.withFrameNanos(::frame) }
        patience = if (result != null) PATIENCE_MS else STALLED_MS
        if (result == null) frame(System.nanoTime())
        return result!!.getOrThrow()
    }
}

private const val PATIENCE_MS = 100L
private const val STALLED_MS = 32L // two vsyncs, so a revived one always wins

@OptIn(ExperimentalComposeUiApi::class)
internal fun View.overlayComposition(lifecycle: Lifecycle): CompositionContext {
    val ui = AndroidUiDispatcher.Main
    return createLifecycleAwareWindowRecomposer(ui + OverlayFrameClock(ui[MonotonicFrameClock]!!), lifecycle)
}
