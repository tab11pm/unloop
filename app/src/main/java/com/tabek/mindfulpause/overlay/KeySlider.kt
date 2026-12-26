package com.tabek.mindfulpause.overlay

import androidx.compose.animation.core.*
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.tabek.mindfulpause.ui.motion.*
import com.tabek.mindfulpause.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

// A notch sounds once per drag. Skip intermediate clicks on a fast flick.
internal class KeyNotches(initial: Float, downAt: Long) {
    private var furthest = (initial * 4).toInt()
    private var lastTick = downAt

    fun crossed(progress: Float, now: Long): Boolean {
        val notch = (progress * 4).toInt()
        if (notch <= furthest) return false
        furthest = notch
        if (now - lastTick < 70L || progress >= Motion.UNLOCK) return false
        lastTick = now
        return true
    }
}

@Composable
internal fun KeySlider(
    art: AppArt, remaining: Int, motion: Boolean, onContinue: () -> Unit, breathing: Boolean,
    onKeyTick: (Float) -> Unit = {},
) {
    val ready by rememberUpdatedState(!breathing && remaining == 0)
    val seconds = remember { remaining.coerceAtLeast(1) }
    val confirm by rememberUpdatedState(onContinue)
    val tick by rememberUpdatedState(onKeyTick)
    val scope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var seating by remember { mutableStateOf(false) }
    var animation by remember { mutableStateOf<Job?>(null) }
    val coin = remember { CoinPainter() }
    val wave = if (motion) rememberInfiniteTransition(label = "Стрелки").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1900, easing = LinearEasing)), label = "Волна",
    ) else null

    fun settle(success: Boolean) {
        if (seating) return
        animation?.cancel()
        seating = success
        val end = if (success) 1f else 0f
        animation = scope.launch {
            if (motion) {
                val duration = if (success) Motion.KEY_SEAT else Motion.KEY_RESET
                animate(progress, end, animationSpec = tween(duration, easing = LinearOutSlowInEasing)) { value, _ ->
                    progress = value
                }
            } else progress = end
            if (success) confirm()
        }
    }

    Box(Modifier.fillMaxSize()
        .semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = "Продолжить, проведите вправо"
            if (ready) onClick("Продолжить") { settle(true); true } else {
                stateDescription = if (breathing) "Пауза" else "Продолжить через $remaining с"
                disabled()
            }
        }
        .onKeyEvent {
            if (ready && (it.key == Key.Enter || it.key == Key.Spacebar || it.key == Key.DirectionCenter)) {
                if (it.type == KeyEventType.KeyUp) settle(true)
                true
            } else false
        }
        .focusable(ready)
        .pointerInput(motion) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val travel = size.width - 2 * EDGE.dp.toPx()
                val coin = EDGE.dp.toPx() + progress * travel
                if (!ready || seating || travel <= 0 || abs(down.position.x - coin) > 40.dp.toPx()
                    || down.position.y !in 0f..size.height.toFloat()) return@awaitEachGesture
                animation?.cancel()
                val initial = progress
                val notches = KeyNotches(initial, down.uptimeMillis)
                tick(initial)
                var dragging = false
                var released = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val delta = change.position - down.position
                        if (!dragging) {
                            if (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) break
                            if (abs(delta.x) > viewConfiguration.touchSlop) dragging = true
                        }
                        if (dragging) {
                            progress = (initial + delta.x / travel).unit()
                            if (notches.crossed(progress, change.uptimeMillis)) tick(progress)
                            change.consume()
                        }
                        if (!change.pressed) {
                            released = dragging && event.type == PointerEventType.Release
                            break
                        }
                    }
                } finally {
                    settle(unlocks(progress, released))
                }
            }
        }
        .drawWithCache {
            val dp = 1.dp.toPx()
            val width = size.width / dp
            val height = size.height / dp
            val rim = PortalRim()
            val glow = Brush.radialGradient(listOf(Iris.copy(.7f), Iris.copy(0f)), Offset.Zero, 42f)
            val span = width - 2 * EDGE
            onDrawBehind {
                val p = progress
                val coinX = EDGE + p * span
                scale(dp, dp, Offset.Zero) {
                    val available = if (breathing) 0f else 1f - remaining.toFloat() / seconds
                    repeat(CHEVRONS) { i ->
                        val tip = Offset(EDGE + 33f + (span - 62f) * i / (CHEVRONS - 1), height / 2)
                        if (tip.x < coinX + 27f) return@repeat
                        val light = when {
                            !ready -> .12f + .24f * (available * CHEVRONS - i).unit()
                            wave == null -> .6f
                            else -> .2f + .8f * chevronLight(wave.value, i)
                        }
                        for (side in -1..1 step 2) {
                            drawLine(Color(0xFFF1F5FF).copy(light), tip + Offset(-5.5f, side * 5.5f), tip, 1.9f, StrokeCap.Round)
                        }
                    }
                    val near = ((p - .55f) / .35f).smooth()
                    translate(width - EDGE, height / 2) {
                        rotate(-14f, Offset.Zero) {
                            val open = 1f + .3f * near
                            with(rim) { draw(20f * open, (11f + 4f * near) * open, .4f + p, if (ready) .8f + .2f * near else .4f) }
                        }
                    }
                    // Past the threshold the app is drawn into the portal instead of covering it.
                    val sunk = ((p - .88f) / .12f).smooth()
                    translate(coinX, height / 2) {
                        if (p > 0f) drawCircle(glow, 42f, Offset.Zero, (p * 3f).unit() * (1f - sunk))
                        scale(.69f * (1f - .72f * sunk), Offset.Zero) { with(coin) { coin(art, yaw = .5f * sunk) } }
                        if (!ready) drawCircle(Midnight.copy(.5f), 23f, Offset.Zero)
                    }
                }
            }
        },
    )
}

// Distance from either end to the resting centre of the coin and of the portal.
private const val EDGE = 32f
private const val CHEVRONS = 9

/** A crest of light runs along the arrows towards the portal, then rests. */
internal fun chevronLight(wave: Float, index: Int): Float {
    val u = (wave - index * .068f + 1f) % 1f
    return when {
        u < .22f -> u / .22f
        u < .55f -> 1f - (u - .22f) / .33f
        else -> 0f
    }
}
