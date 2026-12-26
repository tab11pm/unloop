package com.tabek.mindfulpause.overlay

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tabek.mindfulpause.data.*
import com.tabek.mindfulpause.ui.motion.*
import com.tabek.mindfulpause.ui.theme.*
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asked in the middle of a session. First the app swallows the days it has already cost,
 * and only then come the question and the buttons.
 */
@Composable
internal fun ReminderScreen(
    art: AppArt,
    sessionMinutes: Int,
    loadHistory: suspend () -> TimeSince?,
    onExit: () -> Unit,
    onSnooze: () -> Unit,
) {
    val motion = motionEnabled()
    var history by remember { mutableStateOf<TimeSince?>(null) }
    val loss = history?.let { Loss.of(it.ms) }
    val timing = remember(history) { swallowTiming(history) }
    val clock = remember { Animatable(0f) }
    val ask = remember { Animatable(0f) }
    val sounds by rememberUpdatedState(LocalSounds.current)
    LaunchedEffect(Unit) {
        // Keep the choice reachable whatever happens: no history or no animations means no wait.
        val loading = async { loadHistory() }
        history = withTimeoutOrNull(1500) { loading.await() }
        // The timing of this composition still belongs to the empty history.
        val plan = swallowTiming(history)
        val end = plan.end
        if (motion && history?.let { Loss.of(it.ms) } != null) {
            withFrameNanos { }
            var eaten = 0
            clock.animateTo(end, tween(end.toInt(), easing = LinearEasing)) {
                val now = plan.arrived(value)
                if (now > eaten) sounds?.gulp(now, plan.embers)
                eaten = now
            }
            delay(500)
            sounds?.rise()
            ask.animateTo(1f, tween(ASK, easing = LinearEasing))
        } else {
            clock.snapTo(end)
            ask.snapTo(1f)
        }
    }
    val arrived by remember(timing) { derivedStateOf { timing.arrived(clock.value) } }
    val asking by remember { derivedStateOf { ask.value > 0f } }
    var controlsHeight by remember { mutableIntStateOf(0) }

    MindfulPauseTheme {
        Box(Modifier.fillMaxSize().background(Midnight)) {
            StillSpectrum(.4f)
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp).padding(bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                        // Alone on the screen until the question arrives, then make room for it.
                        translationY = controlsHeight / 2f * (1f - FastOutSlowInEasing.transform((ask.value / .7f).unit()))
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    SwallowRing(art, timing, { clock.value },
                        Modifier.weight(1f, fill = false).sizeIn(maxWidth = 260.dp, maxHeight = 260.dp).aspectRatio(1f))
                    Spacer(Modifier.height(18.dp))
                    history?.let { since -> loss?.let { LossText(it, timing.shown(arrived), since, art.label) } }
                    val now = sessionMinutes.coerceAtLeast(1)
                    Text(
                        (if (loss != null) "и ещё " else "") + "$now ${minutesWord(now)} только что",
                        color = LossNow, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 10.dp).graphicsLayer {
                            alpha = if (loss == null) ask.value else if (arrived >= timing.embers) 1f else 0f
                        },
                    )
                }
                // Measured from the start, but out of touch and accessibility until it is time to choose.
                Column(
                    Modifier.fillMaxWidth().onSizeChanged { controlsHeight = it.height }.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) { if (asking) placeable.place(0, 0) }
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val rise = { index: Int -> LinearOutSlowInEasing.transform(((ask.value - .22f - index * .12f) / .5f).unit()) }
                    fun Modifier.rising(index: Int) = graphicsLayer {
                        alpha = rise(index)
                        translationY = 22.dp.toPx() * (1f - rise(index))
                    }
                    Text("Ты уже закончил свои дела?", color = TextPrimary, fontSize = 24.sp, lineHeight = 31.sp,
                        fontWeight = FontWeight.SemiBold, letterSpacing = (-.5).sp, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 20.dp).semantics { heading() }.rising(0))
                    Spacer(Modifier.height(24.dp))
                    Box(Modifier.rising(1)) { GlassButton("Выйти", motion) { sounds?.glass(); onExit() } }
                    Spacer(Modifier.height(24.dp))
                    OutlinedButton(
                        onClick = tapping(onSnooze),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 54.dp).rising(2),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Mist.copy(.18f)),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = Midnight.copy(.4f), contentColor = TextPrimary),
                    ) {
                        Text("Ещё ${ReminderConfig.SNOOZE_DURATION_TEXT}", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun LossText(loss: Loss, shown: Int, since: TimeSince, label: String) {
    val start = remember(since) { formatDate(since.sinceMs, System.currentTimeMillis()) }
    Column(
        Modifier.clearAndSetSemantics {
            contentDescription = "Ты уже потерял ${loss.label(loss.count)} жизни в $label с $start"
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Ты уже потерял", color = Mist, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Text(loss.label(shown), color = TextPrimary, fontSize = 58.sp, lineHeight = 68.sp,
            fontWeight = FontWeight.Bold, letterSpacing = (-2).sp, textAlign = TextAlign.Center)
        Text("жизни в $label с $start", color = Mist, fontSize = 18.sp, lineHeight = 24.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

private val LossNow = androidx.compose.ui.graphics.Color(0xFFFFA594)
private const val ASK = 1150

private fun swallowTiming(history: TimeSince?) =
    LossTiming(history?.let { Loss.of(it.ms) }?.count ?: 0, 12, hold = 600f, maxStep = 220f, flight = 1200f, span = 2400f)

@Preview(widthDp = 384, heightDp = 832)
@Composable
private fun ReminderPreview() = CompositionLocalProvider(LocalSounds provides rememberInterfaceSounds(true)) {
    ReminderScreen(rememberAppArt("com.google.android.youtube"), 5,
        { TimeSince(7 * EventLog.DAY_MS, 1_767_214_800_000) }, {}, {})
}

@Preview(widthDp = 384, heightDp = 832)
@Composable
private fun ReminderWithoutHistoryPreview() = ReminderScreen(rememberAppArt("com.google.android.youtube"), 5, { null }, {}, {})
