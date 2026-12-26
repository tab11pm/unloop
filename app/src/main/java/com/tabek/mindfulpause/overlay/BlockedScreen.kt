package com.tabek.mindfulpause.overlay

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tabek.mindfulpause.ui.motion.*
import com.tabek.mindfulpause.ui.theme.*
import kotlinx.coroutines.delay

/**
 * Full-screen lock over a blocked app: its icon drops into the glass capsule and the lid seals it.
 * The countdown (or "Без срока") lights up with the seal. "Назад" works from the first frame.
 */
@Composable
internal fun BlockedScreen(
    art: AppArt,
    untilMs: Long?,
    soundEnabled: Boolean,
    onBack: () -> Unit,
    onElapsed: () -> Unit,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            if (untilMs != null && nowMs >= untilMs) {
                onElapsed()
                break
            }
            delay(1000)
        }
    }

    val voice = LocalSounds.current
    val motion = motionEnabled()
    val timing = remember { CollectionTiming(1) }
    val clock = remember { Animatable(if (motion) 0f else timing.closed.toFloat()) }
    val seal = remember { Animatable(if (motion) 0f else 1f) }
    val sounds by rememberCapsuleSounds(soundEnabled)
    LaunchedEffect(motion) {
        if (!motion) {
            clock.snapTo(timing.closed.toFloat())
            seal.snapTo(1f)
            return@LaunchedEffect
        }
        var previous = clock.value
        val left = (timing.closed - previous).toInt()
        clock.animateTo(timing.closed.toFloat(), tween(left, easing = LinearEasing)) {
            timing.landingBetween(previous, value)?.let { sounds?.land(it, stack = false) }
            previous = value
        }
        if (left > 0) sounds?.seal()
        seal.animateTo(1f, tween(450, easing = LinearOutSlowInEasing))
    }

    MindfulPauseTheme {
        Box(Modifier.fillMaxSize().background(Midnight)) {
            StillSpectrum(.62f)
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp).padding(bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // The scene is drawn in 344x300 units, so this size makes the glass about 150 dp wide.
                    Capsule(listOf(art), timing, { clock.value }, { 0f },
                        Modifier.fillMaxWidth().height(390.dp))
                    Text("${art.label} заблокирован", color = Mist, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                    Column(
                        Modifier.fillMaxWidth().padding(top = 6.dp).graphicsLayer {
                            alpha = seal.value
                            translationY = 10.dp.toPx() * (1f - seal.value)
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            untilMs?.let { formatRemaining((it - nowMs).coerceAtLeast(0)) } ?: "Без срока",
                            color = TextPrimary, fontSize = 48.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.4).sp, textAlign = TextAlign.Center,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        Text(if (untilMs != null) "до открытия" else "Снять блокировку можно в Unloop",
                            color = Mist, fontSize = 17.sp, textAlign = TextAlign.Center)
                    }
                }
                Spacer(Modifier.height(20.dp))
                GlassButton("Назад", motion) { voice?.glass(); onBack() }
            }
        }
    }
}

/** "4 ч 12 мин" / "12 мин 30 с" / "45 с" from a millisecond remainder. */
private fun formatRemaining(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return when {
        h > 0 -> "$h ч $m мин"
        m > 0 -> "$m мин $s с"
        else -> "$s с"
    }
}

@Preview(widthDp = 384, heightDp = 832)
@Composable
private fun BlockedPreview() = BlockedScreen(rememberAppArt("com.google.android.youtube"),
    remember { System.currentTimeMillis() + 2_538_000 }, true, {}, {})

@Preview(widthDp = 384, heightDp = 832)
@Composable
private fun BlockedForeverPreview() = BlockedScreen(rememberAppArt("com.google.android.youtube"), null, true, {}, {})
