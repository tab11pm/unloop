package com.tabek.mindfulpause.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.tabek.mindfulpause.ui.motion.InterfaceSounds
import com.tabek.mindfulpause.ui.motion.LocalSounds
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.view.HapticFeedbackConstants
import com.tabek.mindfulpause.ui.motion.WindowDecision
import com.tabek.mindfulpause.ui.motion.Motion
import com.tabek.mindfulpause.ui.motion.mediaSoundPool
import com.tabek.mindfulpause.ui.motion.rememberAppArt
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.tabek.mindfulpause.R
import com.tabek.mindfulpause.data.Choice
import com.tabek.mindfulpause.data.EventLog
import com.tabek.mindfulpause.data.getLongestTotal
import com.tabek.mindfulpause.data.getUsageStats
import com.tabek.mindfulpause.data.hasUsageStatsPermission
import com.tabek.mindfulpause.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the full-screen pause overlay shown over a tracked app.
 *
 * The overlay is a WindowManager view (TYPE_APPLICATION_OVERLAY) rather than
 * an Activity, so it can appear instantly on top of the social app without a
 * task switch. Compose needs lifecycle / saved-state / viewmodel owners that
 * an Activity would normally provide, so this class supplies minimal ones.
 */
class PauseOverlayController(
    private val context: Context,
    private val repo: SettingsRepository,
    private val eventLog: EventLog,
    private val scope: CoroutineScope,
) {
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: View? = null
    private var activeOwner: OverlayLifecycleOwner? = null

    var isReminderShowing: Boolean = false
        private set
    private var transition by mutableStateOf<Choice?>(null)
    val isRevealing get() = transition == Choice.CONTINUED
    val isRewarding get() = transition == Choice.REFLECTED

    val isShowing: Boolean get() = rootView != null

    // Keep short cues alive after the user closes the window.
    private val loadedSounds = mutableSetOf<Int>()
    private val sounds = runCatching {
        mediaSoundPool(2)?.apply {
            setOnLoadCompleteListener { _, id, status -> if (status == 0) loadedSounds.add(id) }
        }
    }.getOrNull()
    private fun loadSound(raw: Int) = runCatching { sounds?.load(context, raw, 1) }.getOrNull() ?: 0
    private val glassId = loadSound(R.raw.exit_glass)
    private val burstId = if (Motion.ORBIT_EXIT) loadSound(R.raw.orbit_burst) else 0
    private val tickId = loadSound(R.raw.key_tick)
    private val unlockId = loadSound(R.raw.key_unlock)
    private val rushId = loadSound(R.raw.portal)
    private var rushStream = 0
    // Owned here, not by a window: the glass of "Назад" outlives the screen it closes.
    private val interfaceSounds = InterfaceSounds(context)

    fun release() {
        dismiss()
        sounds?.release()
        interfaceSounds.release()
    }

    private fun playSound(id: Int, gain: Float, rate: Float = 1f): Int {
        if (id !in loadedSounds) return 0
        return runCatching { sounds?.play(id, gain, gain, 1, 0, rate) }.getOrNull() ?: 0
    }

    /** Held while a window covers the app: its video stops, and a stopped video does not follow the user home. */
    private var silence: AudioFocusRequest? = null
    private val audio = context.getSystemService(AudioManager::class.java)

    private fun silenceApp() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener { change ->
                // The app underneath has only now started its video. Shorter losses are calls and prompts.
                if (change == AudioManager.AUDIOFOCUS_LOSS) rootView?.postDelayed({ requestSilence() }, 300)
            }
            .build()
        silence = request
        requestSilence()
    }

    private fun requestSilence() {
        silence?.let { request -> runCatching { audio.requestAudioFocus(request) } }
    }

    private fun endSilence() {
        silence?.let { request -> runCatching { audio.abandonAudioFocusRequest(request) } }
        silence = null
    }

    private var player: MediaPlayer? = null
    private var queuedVoice: MediaPlayer? = null

    private fun loadClip(clip: Int): MediaPlayer? = runCatching {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(if (clip == R.raw.portal) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        MediaPlayer.create(context, clip, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)
    }.getOrNull()

    private fun playClip(clip: MediaPlayer?, volume: Float = 1f) {
        stopClip()
        player = clip
        try {
            player?.apply {
                setVolume(volume, volume)
                setOnCompletionListener { if (it === player) stopClip() }
                start()
            }
        } catch (_: RuntimeException) {
            stopClip()
        }
    }

    private fun stopClip() {
        player?.release()
        player = null
    }

    fun show(
        targetPackage: String,
        onContinue: () -> Unit,
        onExit: () -> Unit,
    ) {
        if (isShowing) return

        scope.launch {
            val config = repo.pauseConfig.first()
            if (isShowing) return@launch

            val lifecycleOwner = OverlayLifecycleOwner().apply { onCreate(); onResume() }

            val decision = WindowDecision()
            fun openHome(burst: Boolean) {
                if (!decision.takeExit(activeOwner === lifecycleOwner)) return
                if (burst && config.exitSound) playSound(burstId, .72f)
                onExit()
                if (burst && activeOwner === lifecycleOwner && !releaseInput()) dismiss(lifecycleOwner)
            }

            fun finish() {
                openHome(burst = false)
                dismiss(lifecycleOwner)
            }

            fun choose(choice: Choice) {
                val exiting = choice == Choice.REFLECTED
                val animated = ValueAnimator.areAnimatorsEnabled()
                val orbit = exiting && animated && Motion.ORBIT_EXIT
                if (!decision.accept(activeOwner === lifecycleOwner, waitForBurst = orbit)) return
                rootView?.performHapticFeedback(
                    if (exiting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
                    else HapticFeedbackConstants.VIRTUAL_KEY
                )
                if (config.exitSound) {
                    if (exiting) playSound(glassId, .78f, .93f)
                    else playSound(unlockId, .63f)
                }
                scope.launch {
                    if (exiting) repo.incrementReflected() else repo.incrementContinued()
                    eventLog.record(System.currentTimeMillis(), targetPackage, choice)
                }
                // Commit the choice on release. Only the sphere defers navigation to its burst.
                if (!orbit) {
                    if (exiting) onExit() else onContinue()
                }
                if (activeOwner !== lifecycleOwner) return
                if (!animated || (exiting && !orbit && !releaseInput())) {
                    dismiss(lifecycleOwner)
                    return
                }
                stopClip()
                transition = choice
                if (!exiting && config.exitSound) rushStream = playSound(rushId, .29f, 1.72f)
                // A suspended frame clock must never leave the accepted app covered.
                val duration = if (exiting) Motion.EXIT_REWARD else Motion.DIVE
                rootView?.postDelayed({ finish() }, duration * 2L)
            }

            val loadVoice = scope.launch(Dispatchers.IO) {
                val sound = loadClip(R.raw.pause1_huli_nado)
                // The window can close while the decoder is opening.
                withContext(Dispatchers.Main.immediate + NonCancellable) {
                    if (activeOwner === lifecycleOwner && transition == null) queuedVoice = sound else sound?.release()
                }
            }
            val composeView = ComposeView(context).apply {
                setViewTreeLifecycleOwner(lifecycleOwner)
                setViewTreeViewModelStoreOwner(lifecycleOwner)
                setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                setParentCompositionContext(overlayComposition(lifecycleOwner.lifecycle))
                // Intercept BACK so the user can't escape the pause without choosing.
                isFocusableInTouchMode = true
                setOnKeyListener { _, keyCode, ev ->
                    if (keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                        true // swallow
                    } else false
                }
                setContent {
                    val art = rememberAppArt(targetPackage)
                    // Ready long before the flight through the portal ends.
                    val week by produceState<Long?>(null) {
                        value = readUsage { getUsageStats(context)[targetPackage] }
                    }
                    PauseScreen(
                        config = config,
                        art = art,
                        weekMs = week,
                        transition = transition,
                        onRevealed = { finish() },
                        onBurst = { openHome(burst = true) },
                        onContinue = { choose(Choice.CONTINUED) },
                        onExit = { choose(Choice.REFLECTED) },
                        onKeyTick = { progress ->
                            if (config.exitSound && activeOwner === lifecycleOwner && transition == null) {
                                playSound(tickId, .46f, .82f + .38f * progress)
                            }
                        },
                        onPortal = {
                            if (activeOwner === lifecycleOwner) playClip(loadClip(R.raw.portal), .65f)
                        },
                        onArrival = {
                            loadVoice.join()
                            if (activeOwner === lifecycleOwner && transition == null) {
                                playClip(queuedVoice)
                                queuedVoice = null
                            }
                        },
                        readVoicePositionMs = {
                            if (activeOwner !== lifecycleOwner) null
                            else runCatching { player?.currentPosition }.getOrNull()
                        },
                    )
                }
            }

            val params = buildLayoutParams()
            try {
                windowManager.addView(composeView, params)
                composeView.requestFocus()
                rootView = composeView
                activeOwner = lifecycleOwner
                silenceApp()
            } catch (t: Throwable) {
                // Overlay permission revoked mid-flight, etc. Fail open: let the
                // user into the app rather than getting stuck.
                lifecycleOwner.onDestroy()
                onContinue()
            }
        }
    }

    /**
     * Show the full-screen "blocked" lock for [targetPackage]. [untilMs] is when
     * the block lifts (null = indefinite). The countdown self-dismisses and
     * returns home when it reaches zero.
     */
    fun showBlocked(
        targetPackage: String,
        untilMs: Long?,
        onBack: () -> Unit,
    ) {
        if (isShowing) return

        val lifecycleOwner = OverlayLifecycleOwner().apply { onCreate(); onResume() }

        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setParentCompositionContext(overlayComposition(lifecycleOwner.lifecycle))
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                    onBack()
                    dismiss(lifecycleOwner)
                    true
                } else false
            }
            setContent {
                val sound = soundEnabled()
                CompositionLocalProvider(LocalSounds provides interfaceSounds.takeIf { sound }) { BlockedScreen(
                    art = rememberAppArt(targetPackage),
                    untilMs = untilMs,
                    soundEnabled = sound,
                    onBack = {
                        onBack()
                        dismiss(lifecycleOwner)
                    },
                    onElapsed = {
                        // Block expired while on screen — let the user proceed.
                        onBack()
                        dismiss(lifecycleOwner)
                    },
                ) }
            }
        }

        try {
            windowManager.addView(composeView, buildLayoutParams())
            composeView.requestFocus()
            rootView = composeView
            activeOwner = lifecycleOwner
            silenceApp()
        } catch (t: Throwable) {
            lifecycleOwner.onDestroy()
            onBack()
        }
    }

    /** A separate decision screen: reminders do not count as new app opens. */
    fun showReminder(targetPackage: String, sessionMinutes: Int, onSnooze: () -> Unit, onExit: () -> Unit) {
        if (isShowing) return
        val owner = OverlayLifecycleOwner().apply { onCreate(); onResume() }
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setParentCompositionContext(overlayComposition(owner.lifecycle))
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, _ -> keyCode == KeyEvent.KEYCODE_BACK }
            setContent {
                val sound = soundEnabled()
                CompositionLocalProvider(LocalSounds provides interfaceSounds.takeIf { sound }) { ReminderScreen(
                    art = rememberAppArt(targetPackage),
                    sessionMinutes = sessionMinutes,
                    loadHistory = { readUsage { getLongestTotal(context, targetPackage) } },
                    onExit = { dismiss(); onExit() },
                    onSnooze = { dismiss(); onSnooze() },
                ) }
            }
        }
        try {
            windowManager.addView(view, buildLayoutParams())
            rootView = view
            activeOwner = owner
            silenceApp()
            isReminderShowing = true
            view.requestFocus()
        } catch (_: Throwable) {
            owner.onDestroy()
            // Fail open; retry only after the snooze interval.
            onSnooze()
        }
    }

    @Composable
    private fun soundEnabled(): Boolean =
        remember { repo.pauseConfig.map { it.exitSound } }.collectAsState(false).value

    /** Usage is a bonus on these screens. Without access or data they simply show less. */
    private suspend fun <T> readUsage(read: () -> T?): T? = withContext(Dispatchers.IO) {
        if (hasUsageStatsPermission(context)) runCatching(read).getOrNull() else null
    }

    // As soon as Home opens it receives touches through the last sparks.
    private fun releaseInput(): Boolean {
        val view = rootView ?: return false
        return runCatching {
            val params = view.layoutParams as WindowManager.LayoutParams
            params.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.alpha = context.getSystemService(InputManager::class.java)
                    ?.maximumObscuringOpacityForTouch ?: return false
            }
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            windowManager.updateViewLayout(view, params)
            true
        }.getOrDefault(false)
    }

    fun dismiss() = dismiss(null)

    private fun dismiss(owner: OverlayLifecycleOwner?) {
        if (owner != null && activeOwner !== owner) return
        rootView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) { /* already detached */ }
        }
        rootView = null
        transition = null
        if (rushStream != 0) {
            runCatching { sounds?.stop(rushStream) }
            rushStream = 0
        }
        stopClip()
        endSilence()
        queuedVoice?.release()
        queuedVoice = null
        isReminderShowing = false
        (activeOwner ?: owner)?.onDestroy()
        activeOwner = null
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val type =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            // FLAG_NOT_TOUCH_MODAL is intentionally omitted so we capture all
            // touches; FLAG_WATCH_OUTSIDE not needed. We DO need focus to grab BACK.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
    }
}

/**
 * Minimal lifecycle + saved-state + viewmodel owner so a ComposeView can live
 * inside a WindowManager view (which has no Activity behind it).
 */
private class OverlayLifecycleOwner :
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val viewModelStore = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    fun onCreate() {
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun onResume() {
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
