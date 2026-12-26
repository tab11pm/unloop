package com.tabek.mindfulpause.ui.motion

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.tabek.mindfulpause.R

internal fun mediaSoundPool(streams: Int): SoundPool? = runCatching {
    SoundPool.Builder().setMaxStreams(streams).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
}.getOrNull()

@Composable
internal fun rememberCapsuleSounds(enabled: Boolean): State<CapsuleSounds?> {
    val context = LocalContext.current
    val sounds = remember { mutableStateOf<CapsuleSounds?>(null) }
    DisposableEffect(context, enabled) {
        val pool = if (enabled) mediaSoundPool(1) else null
        sounds.value = pool?.let { runCatching { CapsuleSounds(context, it) }.getOrNull() }
        onDispose { pool?.release() }
    }
    return sounds
}

internal class CapsuleSounds(context: Context, private val pool: SoundPool) {
    private val drop = pool.load(context, R.raw.capsule_drop, 1)
    private val close = pool.load(context, R.raw.capsule_close, 1)

    fun land(slot: Int, stack: Boolean) {
        // A fuller capsule sounds higher. The final stack lands as one heavier object.
        play(drop, if (stack) .58f else .46f, if (stack) .86f else .96f + slot * .018f)
    }

    fun seal() = play(close, .66f, 1f)

    private fun play(id: Int, gain: Float, rate: Float) {
        // SoundPool skips unloaded samples. Never replay a missed contact from a callback.
        runCatching { pool.play(id, gain, gain, 1, 0, rate) }
    }
}

/** Sounds of the current screen, or null while "Звуки интерфейса" is off. */
internal val LocalSounds = staticCompositionLocalOf<InterfaceSounds?> { null }

@Composable
internal fun rememberInterfaceSounds(enabled: Boolean): InterfaceSounds? {
    val context = LocalContext.current
    val sounds = remember(context, enabled) { if (enabled) InterfaceSounds(context) else null }
    DisposableEffect(sounds) { onDispose { sounds?.release() } }
    return sounds
}

/** Wraps a button action that has no sound of its own. */
@Composable
internal fun tapping(action: () -> Unit): () -> Unit {
    val sounds = LocalSounds.current
    return { sounds?.tap(); action() }
}

/** Every action and every animation of the interface has a voice here. Samples: design/interface-sounds.py */
internal class InterfaceSounds(context: Context) {
    private val pool = mediaSoundPool(6)
    private val load = { raw: Int -> runCatching { pool?.load(context, raw, 1) }.getOrNull() ?: 0 }
    private val tapId = load(R.raw.ui_tap)
    private val emberId = load(R.raw.ui_ember)
    private val gulpId = load(R.raw.ui_gulp)
    private val riseId = load(R.raw.ui_rise)
    private val glassId = load(R.raw.exit_glass)
    private val closeId = load(R.raw.capsule_close)

    fun tap() = play(tapId, .42f, 1f)
    fun toggle(on: Boolean) = play(tapId, .48f, if (on) 1.18f else .84f)
    fun glass() = play(glassId, .78f, .93f)
    fun open() = play(riseId, .34f, 1.7f)
    fun close() = play(closeId, .34f, 1.15f)
    fun rise() = play(riseId, .46f, 1f)

    /** A day falls out of the year. Each next one is lower, like something running out. */
    fun day(n: Int, of: Int) = play(emberId, .30f, 1.3f - .55f * n / of.coerceAtLeast(1))

    /** The app swallows a day and gets heavier. */
    fun gulp(n: Int, of: Int) = play(gulpId, .40f, 1.25f - .40f * n / of.coerceAtLeast(1))

    /** A bar grows: the taller it is, the higher it sounds. */
    fun bar(level: Float) = play(emberId, .24f, .75f + .75f * level.unit())

    /** The heaviest bar turns red. */
    fun peak() = play(gulpId, .42f, .8f)

    fun release() { pool?.release() }

    private fun play(id: Int, gain: Float, rate: Float) {
        if (id != 0) runCatching { pool?.play(id, gain, gain, 1, 0, rate) }
    }
}
