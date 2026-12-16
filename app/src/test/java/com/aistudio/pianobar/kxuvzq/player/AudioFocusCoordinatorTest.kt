package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.pandora.PandoraApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioFocusCoordinatorTest {

    private lateinit var context: Context
    private lateinit var audioManager: AudioManager
    private lateinit var shadowAudioManager: ShadowAudioManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        shadowAudioManager = Shadows.shadowOf(audioManager)
        audioManager.mode = AudioManager.MODE_NORMAL
        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    @Test
    fun acquireFocus_blockedWhileCallOrCommunicationModeActive() {
        val callModes = listOf(
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE,
            AudioManager.MODE_CALL_SCREENING,
            AudioManager.MODE_COMMUNICATION_REDIRECT
        )
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            onPauseRequired = { _, _ -> },
            onDuckChanged = {},
            onAutoResumeAllowed = {}
        )

        callModes.forEach { mode ->
            audioManager.mode = mode
            assertTrue("Expected call mode $mode to be detected", coordinator.isCallOrCommunicationActive())
            assertFalse("Expected focus acquisition to be blocked in mode $mode", coordinator.acquireFocusForPlayback())
            assertFalse(coordinator.hasAudioFocus)
            assertFalse(coordinator.isPlaybackPermittedNow())
        }

        audioManager.mode = AudioManager.MODE_NORMAL
        assertFalse(coordinator.isCallOrCommunicationActive())
        assertTrue(coordinator.acquireFocusForPlayback())
        assertTrue(coordinator.hasAudioFocus)
        assertTrue(coordinator.isPlaybackPermittedNow())
    }

    @Test
    fun acquireFocus_rejectsDelayedOrFailedFocusResponses() {
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            onPauseRequired = { _, _ -> },
            onDuckChanged = {},
            onAutoResumeAllowed = {}
        )

        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        assertFalse(coordinator.acquireFocusForPlayback())
        assertFalse(coordinator.hasAudioFocus)

        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertFalse(coordinator.acquireFocusForPlayback())
        assertFalse(coordinator.hasAudioFocus)

        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        assertTrue(coordinator.acquireFocusForPlayback())
        assertTrue(coordinator.hasAudioFocus)
    }

    @Test
    fun longTransientLoss_neverAutoResumesWhenFocusReturns() {
        var nowMs = 10_000L
        var isPlaying = true
        var pauseCount = 0
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            clockMs = { nowMs },
            isPlaybackActiveOrBuffering = { isPlaying },
            onPauseRequired = { _, _ ->
                isPlaying = false
                pauseCount++
            },
            onDuckChanged = {},
            onAutoResumeAllowed = { autoResumeCount++ }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(1, pauseCount)
        assertFalse(isPlaying)

        // Simulate a ~60s interruption (e.g., Bluetooth routing / call)
        nowMs += 60_000L
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals("Long transient interruptions must not auto-resume", 0, autoResumeCount)
        assertFalse(isPlaying)
    }

    @Test
    fun transientLossDuringCall_neverAutoResumesEvenWhenBrief() {
        var nowMs = 10_000L
        var isPlaying = true
        var pauseCount = 0
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            clockMs = { nowMs },
            isPlaybackActiveOrBuffering = { isPlaying },
            onPauseRequired = { _, _ ->
                isPlaying = false
                pauseCount++
            },
            onDuckChanged = {},
            onAutoResumeAllowed = { autoResumeCount++ }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        audioManager.mode = AudioManager.MODE_IN_CALL
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(1, pauseCount)

        // Even if focus comes back only 2s later after call mode clears, do not auto-resume
        nowMs += 2_000L
        audioManager.mode = AudioManager.MODE_NORMAL
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals("Call-triggered interruptions must require explicit resume", 0, autoResumeCount)
    }

    @Test
    fun briefNonCallTransientLoss_autoResumesWithinSafetyWindow() {
        var nowMs = 5_000L
        var isPlaying = true
        var pauseCount = 0
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            clockMs = { nowMs },
            isPlaybackActiveOrBuffering = { isPlaying },
            onPauseRequired = { _, _ ->
                isPlaying = false
                pauseCount++
            },
            onDuckChanged = {},
            onAutoResumeAllowed = {
                isPlaying = true
                autoResumeCount++
            }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(1, pauseCount)

        nowMs += 3_000L
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals(1, autoResumeCount)
        assertTrue(isPlaying)
    }

    @Test
    fun focusGainWhileCallStillActive_doesNotGrantFocusOrAutoResume() {
        var nowMs = 5_000L
        var isPlaying = true
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            clockMs = { nowMs },
            isPlaybackActiveOrBuffering = { isPlaying },
            onPauseRequired = { _, _ -> isPlaying = false },
            onDuckChanged = {},
            onAutoResumeAllowed = { autoResumeCount++ }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)

        nowMs += 1_500L
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertFalse(coordinator.hasAudioFocus)
        assertFalse(coordinator.isPlaybackPermittedNow())
        assertEquals(0, autoResumeCount)
    }

    @Test
    fun duckingRestoresVolumeWithoutRestarting_unlessCallIsActive() {
        var duckedState: Boolean? = null
        var pauseCount = 0
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            isPlaybackActiveOrBuffering = { true },
            onPauseRequired = { _, _ -> pauseCount++ },
            onDuckChanged = { duckedState = it },
            onAutoResumeAllowed = { autoResumeCount++ }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(true, duckedState)
        assertEquals(0, pauseCount)

        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(false, duckedState)
        assertEquals(0, autoResumeCount)

        // If a call is active when a duck event arrives, pause instead of ducking
        audioManager.mode = AudioManager.MODE_IN_CALL
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(1, pauseCount)
        assertFalse(coordinator.hasAudioFocus)
    }

    @Test
    fun permanentFocusLoss_pausesAndNeverAutoResumes() {
        var nowMs = 1_000L
        var permanentPauseCalled = false
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            clockMs = { nowMs },
            isPlaybackActiveOrBuffering = { true },
            onPauseRequired = { _, permanent -> permanentPauseCalled = permanent },
            onDuckChanged = {},
            onAutoResumeAllowed = { autoResumeCount++ }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(permanentPauseCalled)
        assertFalse(coordinator.hasAudioFocus)

        nowMs += 1_000L
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(0, autoResumeCount)
    }

    @Test
    fun playerManager_blocksPlayDuringCallAndPausesOnBecomingNoisy() {
        val manager = PianobarPlayerManager.createForTesting(PandoraApiClient())
        var pauseReason: String? = null
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            isPlaybackActiveOrBuffering = { manager.state.value.isPlaying },
            onPauseRequired = { reason, permanent ->
                pauseReason = reason
                manager.pauseForInterruption(reason, abandonFocus = permanent)
            },
            onDuckChanged = {},
            onAutoResumeAllowed = {}
        )
        manager.audioFocusCoordinator = coordinator
        manager.setStateForTesting {
            it.copy(
                currentTrack = Track(
                    id = "t1",
                    title = "Song One",
                    artist = "Artist One",
                    album = "Album One",
                    artworkUrl = "",
                    durationMs = 180_000L,
                    streamUrl = "https://audio.pandora.com/stream.mp4",
                    stationId = "s1"
                ),
                isPlaying = false,
                isBuffering = false
            )
        }

        // Simulate phone call active while Bluetooth car stereo sends PLAY
        audioManager.mode = AudioManager.MODE_IN_CALL
        manager.play()

        assertFalse("Playback must remain paused during active call", manager.state.value.isPlaying)
        assertTrue(
            "Expected warning log explaining blocked playback",
            manager.state.value.logs.any { it.prefix == "[!]" && it.message.contains("Blocked") }
        )

        // Simulate playing track then Bluetooth headset disconnecting (BECOMING_NOISY)
        audioManager.mode = AudioManager.MODE_NORMAL
        manager.setStateForTesting { it.copy(isPlaying = true) }
        manager.pauseFromBecomingNoisy()

        assertFalse(manager.state.value.isPlaying)
        assertTrue(
            manager.state.value.logs.any { it.prefix == "[!]" && it.message.contains("Bluetooth/headset") }
        )
        // Also ensure interruption callback wires cleanly
        manager.setStateForTesting { it.copy(isPlaying = true) }
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(manager.state.value.isPlaying)
        assertTrue(pauseReason?.isNotBlank() == true)
    }

    @Test
    fun reuseExistingFocus_keepsPlayingAcrossTrackTransitionsWhenNoCallActive() {
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            onPauseRequired = { _, _ -> },
            onDuckChanged = {},
            onAutoResumeAllowed = {}
        )

        assertTrue(coordinator.acquireFocusForPlayback(reuseExistingFocus = false))
        assertTrue(coordinator.hasAudioFocus)

        // Simulate Android denying a fresh background request later on a track change
        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertTrue(
            "Track advance while already holding focus must not re-fail in background",
            coordinator.acquireFocusForPlayback(reuseExistingFocus = true)
        )
        assertTrue(coordinator.hasAudioFocus)

        // However, if a phone call starts, reuseExistingFocus must still block immediately
        audioManager.mode = AudioManager.MODE_IN_CALL
        assertFalse(coordinator.acquireFocusForPlayback(reuseExistingFocus = true))
        assertFalse(coordinator.hasAudioFocus)
    }

    @Test
    fun delayedFocusOnNonCallInterruption_autoResumesWithinWindowAndStaysBlockedInCall() {
        var nowMs = 1_000L
        var autoResumeCount = 0

        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            clockMs = { nowMs },
            isPlaybackActiveOrBuffering = { true },
            onPauseRequired = { _, _ -> },
            onDuckChanged = {},
            onAutoResumeAllowed = { autoResumeCount++ }
        )

        // Delayed focus due to a brief non-call sound should resume once granted within 10s
        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        assertFalse(coordinator.acquireFocusForPlayback(reuseExistingFocus = false))

        nowMs += 2_000L
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(1, autoResumeCount)

        // If delayed focus takes longer than 10s, do not surprise-resume
        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        assertFalse(coordinator.acquireFocusForPlayback(reuseExistingFocus = false))
        nowMs += 15_000L
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(1, autoResumeCount)
    }

    @Test
    fun trackTransitionWithHeldFocus_doesNotBlockNextTrackInPlayerManager() {
        val manager = PianobarPlayerManager.createForTesting(PandoraApiClient())
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            isPlaybackActiveOrBuffering = { manager.state.value.isPlaying || manager.state.value.isBuffering },
            onPauseRequired = { reason, permanent ->
                manager.pauseForInterruption(reason, abandonFocus = permanent)
            },
            onDuckChanged = {},
            onAutoResumeAllowed = {}
        )
        manager.audioFocusCoordinator = coordinator
        assertTrue(coordinator.acquireFocusForPlayback(reuseExistingFocus = false))

        // Background focus requests fail on this OS, but we already hold focus from active session
        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val nextTrack = Track(
            id = "t2",
            title = "Song Two",
            artist = "Artist Two",
            album = "Album Two",
            artworkUrl = "",
            durationMs = 200_000L,
            streamUrl = "https://audio.pandora.com/song2.mp4",
            stationId = "s1"
        )
        manager.playTrack(nextTrack, reuseExistingFocus = true)

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertFalse(
            "Next track should not be blocked when focus is already held",
            manager.state.value.logs.any { it.prefix == "[!]" && it.message.contains("Blocked") }
        )
        manager.stopPlayback()
    }

    @Test
    fun activeCallPlaybackConfigurations_blockFocusAndClearWhenIdle() {
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            onPauseRequired = { _, _ -> },
            onDuckChanged = {},
            onAutoResumeAllowed = {}
        )
        shadowAudioManager.setActivePlaybackConfigurationsFor(
            listOf(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .build()
            ),
            false
        )

        assertTrue(coordinator.isCallOrCommunicationActive())
        assertFalse(coordinator.acquireFocusForPlayback())

        shadowAudioManager.setActivePlaybackConfigurationsFor(emptyList(), false)
        assertFalse(coordinator.isCallOrCommunicationActive())
        assertTrue(coordinator.acquireFocusForPlayback())
    }

    @Test
    fun reuseDuckedFocus_restoresVolumeAndAbandonClearsState() {
        val duckStates = mutableListOf<Boolean>()
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            onPauseRequired = { _, _ -> },
            onDuckChanged = { duckStates.add(it) },
            onAutoResumeAllowed = {}
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(duckStates.last())

        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertTrue(coordinator.acquireFocusForPlayback(reuseExistingFocus = true))
        assertFalse(duckStates.last())

        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(duckStates.last())
        shadowAudioManager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        assertTrue(coordinator.acquireFocusForPlayback())
        assertFalse(duckStates.last())

        coordinator.abandonFocus()
        coordinator.clearPendingAutoResume()
        assertFalse(coordinator.hasAudioFocus)
        assertFalse(coordinator.isPlaybackPermittedNow())
    }

    @Test
    fun transientLossWhileInactive_doesNotPauseOrAutoResume() {
        var pauses = 0
        var resumes = 0
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            isPlaybackActiveOrBuffering = { false },
            onPauseRequired = { _, _ -> pauses++ },
            onDuckChanged = {},
            onAutoResumeAllowed = { resumes++ }
        )

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        coordinator.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertEquals(0, pauses)
        assertEquals(0, resumes)
    }

    @Test
    fun registerAndUnregisterListeners_handleCallModeChanges() {
        val detectedModes = mutableListOf<Int>()
        val pauses = mutableListOf<Pair<String, Boolean>>()
        val coordinator = AudioFocusCoordinator(
            audioManager = audioManager,
            mainExecutor = ContextCompat.getMainExecutor(context),
            onPauseRequired = { reason, permanent -> pauses.add(reason to permanent) },
            onDuckChanged = {},
            onAutoResumeAllowed = {},
            onCallModeDetected = { detectedModes.add(it) }
        )

        coordinator.registerListeners()
        val field = AudioFocusCoordinator::class.java.getDeclaredField("modeChangedListener")
        field.isAccessible = true
        val listener = field.get(coordinator) as? AudioManager.OnModeChangedListener
        if (listener != null) {
            listener.onModeChanged(AudioManager.MODE_IN_CALL)
            assertEquals(listOf(AudioManager.MODE_IN_CALL), detectedModes)
            assertTrue(pauses.isNotEmpty())
        }

        assertTrue(coordinator.acquireFocusForPlayback())
        coordinator.unregisterListeners()
        assertFalse(coordinator.hasAudioFocus)
    }
}

