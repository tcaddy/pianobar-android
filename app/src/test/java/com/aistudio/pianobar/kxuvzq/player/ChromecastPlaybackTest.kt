package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.aistudio.pianobar.kxuvzq.cast.CastTransport
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.pandora.PandoraApiClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChromecastPlaybackTest {

    private class FakePlaybackEngine : PlaybackEngine {
        var preparedCallback: (() -> Unit)? = null
        override var isPlaying: Boolean = false
        override var currentPositionMs: Long = 0L
        override var durationMs: Long = 180_000L
        var pauseCount = 0
        var released = false

        override fun setDataSourceAndPrepare(
            context: Context?,
            streamUrl: String,
            onPrepared: () -> Unit,
            onBufferingChanged: (isBuffering: Boolean) -> Unit,
            onCompletion: () -> Unit,
            onError: (what: Int, extra: Int) -> Unit
        ) {
            preparedCallback = onPrepared
        }

        fun simulatePrepared() {
            preparedCallback?.invoke()
        }

        override fun start() {
            isPlaying = true
        }

        override fun pause() {
            pauseCount++
            isPlaying = false
        }

        override fun seekTo(positionMs: Long) {
            currentPositionMs = positionMs
        }

        override fun setVolume(left: Float, right: Float) = Unit

        override fun release() {
            released = true
            isPlaying = false
        }
    }

    private class FakeCastTransport : CastTransport {
        var attachedListener: CastTransport.Listener? = null
        val loadedTracks = mutableListOf<Triple<Track, Long, Boolean>>()
        var playCalls = 0
        var pauseCalls = 0
        var stopCalls = 0
        var lastSeekMs = -1L
        override var isConnected: Boolean = false
        override var deviceName: String? = null
        override var isPlaying: Boolean = false
        override var currentPositionMs: Long = 0L

        override fun setListener(listener: CastTransport.Listener?) {
            this.attachedListener = listener
        }

        override fun load(track: Track, positionMs: Long, playWhenReady: Boolean) {
            loadedTracks.add(Triple(track, positionMs, playWhenReady))
            isPlaying = playWhenReady
        }

        override fun play() {
            playCalls++
            isPlaying = true
        }

        override fun pause() {
            pauseCalls++
            isPlaying = false
        }

        override fun seekTo(positionMs: Long) {
            lastSeekMs = positionMs
            currentPositionMs = positionMs
        }

        override fun stop() {
            stopCalls++
            isPlaying = false
        }

        fun simulateConnected(name: String) {
            isConnected = true
            deviceName = name
            attachedListener?.onCastConnected(name)
        }

        fun simulateDisconnected() {
            isConnected = false
            deviceName = null
            isPlaying = false
            attachedListener?.onCastDisconnected()
        }

        fun simulateRemoteTrackEnded() {
            attachedListener?.onRemoteTrackEnded()
        }
    }

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_NORMAL
        Shadows.shadowOf(am).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    private fun sampleStation() = Station(
        id = "st-1",
        name = "Jazz Radio",
        description = "Smooth jazz",
        genre = "Jazz"
    )

    private fun sampleTrack(id: String) = Track(
        id = id,
        title = "Song $id",
        artist = "Artist $id",
        album = "Album $id",
        artworkUrl = "https://art.example.com/$id.jpg",
        durationMs = 180_000L,
        streamUrl = "https://audio.example.com/$id.aac",
        stationId = "st-1",
        audioBitrate = "AAC 192 kbps"
    )

    private fun createManager(
        testScope: TestScope,
        castTransport: FakeCastTransport,
        engines: MutableList<FakePlaybackEngine> = mutableListOf()
    ): PianobarPlayerManager {
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val manager = PianobarPlayerManager.createForTesting(
            apiClient = PandoraApiClient(baseEndpoint = "http://127.0.0.1:1/services/json/"),
            engineFactory = { FakePlaybackEngine().also { engines.add(it) } },
            stallTimeoutMs = 120_000L,
            endOfTrackStallMs = 3_000L,
            pollIntervalMs = 500L,
            recoveryDelaysMs = longArrayOf(60L, 120L),
            errorRetryDelayMs = 20L,
            clockMs = { System.currentTimeMillis() },
            mainDispatcher = dispatcher,
            castTransport = castTransport
        )
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        manager.audioFocusCoordinator = AudioFocusCoordinator(
            audioManager = am,
            mainExecutor = ContextCompat.getMainExecutor(context),
            isPlaybackActiveOrBuffering = { manager.state.value.isPlaying || manager.state.value.isBuffering },
            onPauseRequired = { reason, permanent -> manager.pauseForInterruption(reason, permanent) },
            onDuckChanged = {},
            onAutoResumeAllowed = { manager.play() }
        )
        return manager
    }

    private suspend fun TestScope.startPlayingLocal(
        manager: PianobarPlayerManager,
        engines: MutableList<FakePlaybackEngine>
    ) {
        manager.setStateForTesting { it.copy(isUserLoggedIn = true, currentStation = sampleStation()) }
        manager.enqueueTracksForTesting(
            "st-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"), sampleTrack("t3"), sampleTrack("t4"))
        )
        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines.last().simulatePrepared()
        assertEquals("t1", manager.state.value.currentTrack?.id)
        assertTrue(manager.state.value.isPlaying)
    }

    @Test
    fun castConnection_routesCurrentTrackToCastAndStopsLocalPlayback() = runTest {
        val cast = FakeCastTransport()
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, cast, engines)
        startPlayingLocal(manager, engines)

        cast.simulateConnected("Living Room TV")
        runCurrent()

        assertTrue("State must report casting", manager.state.value.isCasting)
        assertEquals("Living Room TV", manager.state.value.castDeviceName)
        assertTrue("Current track must be loaded on the cast device", cast.loadedTracks.isNotEmpty())
        assertEquals("t1", cast.loadedTracks.last().first.id)
        assertTrue("Cast load must autoplay", cast.loadedTracks.last().third)
        assertTrue("Local engine must be released when casting starts", engines.last().released)
        assertTrue("State must stay playing while casting", manager.state.value.isPlaying)
        assertTrue(
            "Connection must be logged",
            manager.state.value.logs.any { it.message.contains("Living Room TV") }
        )
        manager.stopPlayback()
    }

    @Test
    fun controlsWhileCasting_goToCastTransportInsteadOfLocalEngine() = runTest {
        val cast = FakeCastTransport()
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, cast, engines)
        startPlayingLocal(manager, engines)
        cast.simulateConnected("Kitchen Speaker")
        runCurrent()
        val engineCountBefore = engines.size

        manager.pause()
        runCurrent()
        assertEquals(1, cast.pauseCalls)
        assertFalse(manager.state.value.isPlaying)

        manager.play()
        runCurrent()
        assertEquals(1, cast.playCalls)
        assertTrue(manager.state.value.isPlaying)

        manager.seekTo(42_000L)
        runCurrent()
        assertEquals(42_000L, cast.lastSeekMs)

        manager.skipNext()
        runCurrent()
        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals("t2", cast.loadedTracks.last().first.id)
        assertEquals(
            "Skipping while casting must not create a local playback engine",
            engineCountBefore,
            engines.size
        )
        manager.stopPlayback()
    }

    @Test
    fun castDisconnect_resumesLocalPlaybackOfCurrentTrack() = runTest {
        val cast = FakeCastTransport()
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, cast, engines)
        startPlayingLocal(manager, engines)
        cast.simulateConnected("Living Room TV")
        runCurrent()

        cast.simulateDisconnected()
        runCurrent()

        assertFalse("State must clear casting flag", manager.state.value.isCasting)
        assertEquals(null, manager.state.value.castDeviceName)
        assertEquals("t1", manager.state.value.currentTrack?.id)
        assertTrue("A local playback engine must be created again", engines.size >= 2)
        engines.last().simulatePrepared()
        assertTrue("Local playback must resume after cast disconnect", manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun castConnectionWhilePaused_loadsTrackWithoutAutoplay() = runTest {
        val cast = FakeCastTransport()
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, cast, engines)
        startPlayingLocal(manager, engines)
        manager.pause()
        runCurrent()

        cast.simulateConnected("Bedroom Display")
        runCurrent()

        assertTrue(manager.state.value.isCasting)
        assertFalse("Paused playback must stay paused on cast", cast.loadedTracks.last().third)
        assertFalse(manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun remoteTrackEnded_whileCasting_skipsToNextTrackOnCast() = runTest {
        val cast = FakeCastTransport()
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, cast, engines)
        startPlayingLocal(manager, engines)
        cast.simulateConnected("Living Room TV")
        runCurrent()

        cast.simulateRemoteTrackEnded()
        runCurrent()

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals("t2", cast.loadedTracks.last().first.id)
        manager.stopPlayback()
    }
}
