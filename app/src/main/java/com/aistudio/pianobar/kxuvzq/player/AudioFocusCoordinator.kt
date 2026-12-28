package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.aistudio.pianobar.kxuvzq.AppStrings
import com.aistudio.pianobar.kxuvzq.R
import java.util.concurrent.Executor

/**
 * Coordinates Android Audio Focus and permissionless active-call detection so music never
 * resumes unexpectedly during cellular, VoIP, or Bluetooth HFP calls.
 */
class AudioFocusCoordinator(
    private val audioManager: AudioManager,
    private val mainExecutor: Executor,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val isPlaybackActiveOrBuffering: () -> Boolean = { true },
    private val onPauseRequired: (reason: String, permanent: Boolean) -> Unit,
    private val onDuckChanged: (ducked: Boolean) -> Unit,
    private val onAutoResumeAllowed: () -> Unit,
    private val onCallModeDetected: (mode: Int) -> Unit = {}
) : AudioManager.OnAudioFocusChangeListener {

    private var focusRequest: AudioFocusRequest? = null
    private var modeChangedListener: Any? = null

    @Volatile
    var hasAudioFocus: Boolean = false
        private set

    @Volatile
    private var isDucked: Boolean = false

    @Volatile
    private var shouldAutoResumeOnFocusGain: Boolean = false

    @Volatile
    private var interruptedByCall: Boolean = false

    @Volatile
    private var transientLossTimestampMs: Long = 0L

    constructor(
        context: Context,
        isPlaybackActiveOrBuffering: () -> Boolean,
        onPauseRequired: (reason: String, permanent: Boolean) -> Unit,
        onDuckChanged: (ducked: Boolean) -> Unit,
        onAutoResumeAllowed: () -> Unit,
        onCallModeDetected: (mode: Int) -> Unit = {}
    ) : this(
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager,
        mainExecutor = ContextCompat.getMainExecutor(context),
        isPlaybackActiveOrBuffering = isPlaybackActiveOrBuffering,
        onPauseRequired = onPauseRequired,
        onDuckChanged = onDuckChanged,
        onAutoResumeAllowed = onAutoResumeAllowed,
        onCallModeDetected = onCallModeDetected
    )

    fun registerListeners() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && modeChangedListener == null) {
            try {
                val listener = AudioManager.OnModeChangedListener { mode ->
                    if (isCallAudioMode(mode)) {
                        interruptedByCall = true
                        shouldAutoResumeOnFocusGain = false
                        isDucked = false
                        onCallModeDetected(mode)
                        onPauseRequired(AppStrings.get(R.string.reason_call_audio_detected, mode), false)
                    }
                }
                audioManager.addOnModeChangedListener(mainExecutor, listener)
                modeChangedListener = listener
            } catch (e: Exception) {
                Log.w(TAG, "Unable to register OnModeChangedListener: ${e.message}")
            }
        }
    }

    fun unregisterListeners() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = modeChangedListener as? AudioManager.OnModeChangedListener
            if (listener != null) {
                try {
                    audioManager.removeOnModeChangedListener(listener)
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to remove OnModeChangedListener: ${e.message}")
                }
            }
            modeChangedListener = null
        }
        abandonFocus()
    }

    /**
     * Returns true when the device is in a cellular, VoIP, ringtone, or call-screening audio
     * state, without requiring READ_PHONE_STATE or READ_CALL_LOG.
     */
    fun isCallOrCommunicationActive(): Boolean {
        val mode = try {
            audioManager.mode
        } catch (e: Exception) {
            AudioManager.MODE_NORMAL
        }
        if (isCallAudioMode(mode)) return true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val activeConfigs = audioManager.activePlaybackConfigurations
                if (activeConfigs.any { config ->
                        val usage = config.audioAttributes.usage
                        usage == AudioAttributes.USAGE_VOICE_COMMUNICATION ||
                            usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING ||
                            usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                    }
                ) {
                    return true
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to query activePlaybackConfigurations: ${e.message}")
            }
        }
        return false
    }

    /**
     * Requests permanent media audio focus and verifies no call/communication session is active.
     * When [reuseExistingFocus] is true (e.g. automatic track transitions while already playing)
     * and we already hold audio focus, we keep the active focus grant without re-requesting from
     * the background. Returns true ONLY when playback is safe and focus is granted immediately.
     */
    fun acquireFocusForPlayback(reuseExistingFocus: Boolean = false): Boolean {
        if (isCallOrCommunicationActive()) {
            interruptedByCall = true
            shouldAutoResumeOnFocusGain = false
            hasAudioFocus = false
            return false
        }

        if (reuseExistingFocus && hasAudioFocus) {
            interruptedByCall = false
            shouldAutoResumeOnFocusGain = false
            if (isDucked) {
                isDucked = false
                onDuckChanged(false)
            }
            return true
        }

        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(this)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                this,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }

        if (isCallOrCommunicationActive()) {
            interruptedByCall = true
            shouldAutoResumeOnFocusGain = false
            hasAudioFocus = false
            return false
        }

        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasAudioFocus = granted
        if (granted) {
            // Explicit user/app playback start clears any stale interruption guard.
            interruptedByCall = false
            shouldAutoResumeOnFocusGain = false
            if (isDucked) {
                isDucked = false
                onDuckChanged(false)
            }
        } else if (result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED && !interruptedByCall) {
            // Brief non-call focus holder (e.g. navigation prompt) can resume once focus is granted.
            transientLossTimestampMs = clockMs()
            shouldAutoResumeOnFocusGain = true
        } else {
            shouldAutoResumeOnFocusGain = false
        }
        return granted
    }

    fun isPlaybackPermittedNow(): Boolean {
        return hasAudioFocus && !isCallOrCommunicationActive()
    }

    fun clearPendingAutoResume() {
        shouldAutoResumeOnFocusGain = false
        interruptedByCall = false
    }

    fun abandonFocus() {
        hasAudioFocus = false
        isDucked = false
        shouldAutoResumeOnFocusGain = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req ->
                try {
                    audioManager.abandonAudioFocusRequest(req)
                } catch (e: Exception) {
                    Log.w(TAG, "Error abandoning audio focus request: ${e.message}")
                }
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(this)
        }
    }

    override fun onAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                isDucked = false
                shouldAutoResumeOnFocusGain = false
                interruptedByCall = false
                abandonFocus()
                onPauseRequired(AppStrings.get(R.string.reason_audio_focus_lost), true)
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                isDucked = false
                val wasActive = isPlaybackActiveOrBuffering()
                val callActive = isCallOrCommunicationActive()
                if (callActive || !wasActive) {
                    if (callActive) interruptedByCall = true
                    shouldAutoResumeOnFocusGain = false
                } else {
                    transientLossTimestampMs = clockMs()
                    shouldAutoResumeOnFocusGain = true
                }
                if (wasActive || callActive) {
                    onPauseRequired(
                        AppStrings.get(
                            if (callActive) R.string.reason_audio_focus_lost_call
                            else R.string.reason_audio_focus_lost_transient
                        ),
                        false
                    )
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (isCallOrCommunicationActive()) {
                    hasAudioFocus = false
                    interruptedByCall = true
                    shouldAutoResumeOnFocusGain = false
                    onPauseRequired(AppStrings.get(R.string.reason_call_audio_duck), false)
                } else {
                    isDucked = true
                    onDuckChanged(true)
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                if (isCallOrCommunicationActive()) {
                    // Never accept or resume media playback while a call/VoIP mode is still active.
                    hasAudioFocus = false
                    interruptedByCall = true
                    shouldAutoResumeOnFocusGain = false
                    return
                }
                hasAudioFocus = true
                if (isDucked) {
                    isDucked = false
                    onDuckChanged(false)
                }
                val elapsedMs = clockMs() - transientLossTimestampMs
                val safeBriefInterruption = shouldAutoResumeOnFocusGain &&
                    !interruptedByCall &&
                    elapsedMs in 0L..MAX_TRANSIENT_AUTO_RESUME_MS
                shouldAutoResumeOnFocusGain = false
                interruptedByCall = false
                if (safeBriefInterruption) {
                    onAutoResumeAllowed()
                }
            }
        }
    }

    companion object {
        private const val TAG = "AudioFocusCoordinator"

        /**
         * Brief interruptions like navigation or assistant prompts (<10s, non-call) can safely
         * auto-resume when focus returns. Longer interruptions (like phone calls or prolonged HFP
         * routing changes) never auto-resume over Bluetooth on their own.
         */
        const val MAX_TRANSIENT_AUTO_RESUME_MS = 10_000L

        fun isCallAudioMode(mode: Int, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
            if (mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_RINGTONE
            ) {
                return true
            }
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                if (mode == AudioManager.MODE_CALL_SCREENING ||
                    mode == AudioManager.MODE_COMMUNICATION_REDIRECT
                ) {
                    return true
                }
            }
            return false
        }
    }
}
