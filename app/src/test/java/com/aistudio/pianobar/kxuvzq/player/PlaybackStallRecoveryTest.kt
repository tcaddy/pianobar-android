package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.aistudio.pianobar.kxuvzq.model.LogType
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.pandora.PandoraApiClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackStallRecoveryTest {

    private class FakePlaybackEngine : PlaybackEngine {
        var preparedCallback: (() -> Unit)? = null
        var bufferingCallback: ((Boolean) -> Unit)? = null
        var completionCallback: (() -> Unit)? = null
        var errorCallback: ((Int, Int) -> Unit)? = null

        var preparedStreamUrl: String? = null
        var startCount = 0
        var pauseCount = 0
        var releaseCount = 0
        var startException: RuntimeException? = null

        override var isPlaying: Boolean = false
        override var currentPositionMs: Long = 0L
        override var durationMs: Long = 180_000L

        override fun setDataSourceAndPrepare(
            context: Context?,
            streamUrl: String,
            onPrepared: () -> Unit,
            onBufferingChanged: (isBuffering: Boolean) -> Unit,
            onCompletion: () -> Unit,
            onError: (what: Int, extra: Int) -> Unit
        ) {
            preparedStreamUrl = streamUrl
            preparedCallback = onPrepared
            bufferingCallback = onBufferingChanged
            completionCallback = onCompletion
            errorCallback = onError
        }

        fun simulatePrepared(durationMs: Long = this.durationMs) {
            this.durationMs = durationMs
            preparedCallback?.invoke()
        }

        fun simulateBuffering(isBuffering: Boolean) {
            bufferingCallback?.invoke(isBuffering)
        }

        fun simulateError(what: Int = -38, extra: Int = 0) {
            isPlaying = false
            errorCallback?.invoke(what, extra)
        }

        override fun start() {
            startException?.let { throw it }
            startCount++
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
            releaseCount++
            isPlaying = false
        }
    }

    private lateinit var context: Context
    private var server: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_NORMAL
        Shadows.shadowOf(am).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    @After
    fun tearDown() {
        server?.stop(0)
        server = null
    }

    private fun sampleStation(id: String = "station-1") = Station(
        id = id,
        name = "Test Radio",
        description = "Test Station",
        genre = "Jazz"
    )

    private fun sampleTrack(
        id: String,
        title: String = "Song $id",
        durationMs: Long = 180_000L
    ) = Track(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        artworkUrl = "",
        durationMs = durationMs,
        streamUrl = "https://audio.example.com/$id.aac",
        stationId = "station-1"
    )

    private fun createManager(
        testScope: TestScope,
        apiClient: PandoraApiClient = PandoraApiClient(),
        engines: MutableList<FakePlaybackEngine>
    ): PianobarPlayerManager {
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val manager = PianobarPlayerManager.createForTesting(
            apiClient = apiClient,
            engineFactory = { FakePlaybackEngine().also { engines.add(it) } },
            stallTimeoutMs = 150L,
            endOfTrackStallMs = 100L,
            pollIntervalMs = 25L,
            recoveryDelaysMs = longArrayOf(60L, 120L, 240L),
            errorRetryDelayMs = 20L,
            mainDispatcher = dispatcher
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
        val station = sampleStation()
        manager.setStateForTesting {
            it.copy(
                isUserLoggedIn = true,
                currentStation = station
            )
        }
        return manager
    }

    private fun encryptSyncTime(unixSec: Long): String {
        val plain = "abcd$unixSec".toByteArray(Charsets.UTF_8)
        val paddedLen = if (plain.size % 8 == 0) plain.size else plain.size + (8 - plain.size % 8)
        val padded = ByteArray(paddedLen)
        System.arraycopy(plain, 0, padded, 0, plain.size)
        val cipher = Cipher.getInstance("Blowfish/ECB/NoPadding")
        val key = SecretKeySpec("R=U!LH\$O2B#".toByteArray(Charsets.UTF_8), "Blowfish")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.doFinal(padded).joinToString("") { "%02x".format(it) }
    }

    private fun startMockPlaylistServer(
        onPlaylistRequest: (attempt: Int) -> List<Track>
    ): String {
        val playlistCounter = AtomicInteger(0)
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/services/json/") { exchange ->
            val query = exchange.requestURI.rawQuery ?: ""
            exchange.requestBody.bufferedReader().readText()
            val method = Regex("(?:^|&)method=([^&]+)").find(query)?.groupValues?.get(1) ?: ""
            val body = when (method) {
                "auth.partnerLogin" -> JSONObject().apply {
                    put("stat", "ok")
                    put("result", JSONObject().apply {
                        put("partnerId", "p1")
                        put("partnerAuthToken", "ptok")
                        put("syncTime", encryptSyncTime(System.currentTimeMillis() / 1000L))
                    })
                }.toString()
                "auth.userLogin" -> JSONObject().apply {
                    put("stat", "ok")
                    put("result", JSONObject().apply {
                        put("userAuthToken", "utok")
                        put("userId", "u1")
                    })
                }.toString()
                "user.getStationList" -> JSONObject().apply {
                    put("stat", "ok")
                    put("result", JSONObject().apply {
                        put("stations", JSONArray())
                    })
                }.toString()
                "station.getPlaylist" -> {
                    val tracks = onPlaylistRequest(playlistCounter.incrementAndGet())
                    val items = JSONArray()
                    tracks.forEach { tr ->
                        items.put(JSONObject().apply {
                            put("songName", tr.title)
                            put("artistName", tr.artist)
                            put("albumName", tr.album)
                            put("trackToken", tr.id)
                            put("songDuration", tr.durationMs / 1000L)
                            put("audioUrl", tr.streamUrl)
                        })
                    }
                    JSONObject().apply {
                        put("stat", "ok")
                        put("result", JSONObject().apply { put("items", items) })
                    }.toString()
                }
                else -> """{"stat":"ok","result":{}}"""
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        httpServer.start()
        server = httpServer
        return "http://127.0.0.1:${httpServer.address.port}/services/json/"
    }

    @Test
    fun prepareTimeout_automaticallySkipsToNextTrackAndStartsPlaying() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting(
            "station-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"), sampleTrack("t3"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()

        assertEquals("t1", manager.state.value.currentTrack?.id)
        assertEquals(1, engines.size)

        // Track 1 never calls onPrepared -> prepare watchdog triggers after 150ms
        advanceTimeBy(160L)
        runCurrent()

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals(2, engines.size)
        assertEquals(1, engines[0].releaseCount)

        engines[1].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        assertFalse(manager.state.value.isBuffering)
        manager.stopPlayback()
    }

    @Test
    fun bufferingStallTimeout_automaticallySkipsToNextTrack() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting(
            "station-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"), sampleTrack("t3"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        engines[0].currentPositionMs = 20_000L
        engines[0].simulateBuffering(true)
        engines[0].isPlaying = false
        assertTrue(manager.state.value.isBuffering)

        // Buffering never finishes -> buffering watchdog skips to t2
        advanceTimeBy(160L)
        runCurrent()

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals(2, engines.size)
        engines[1].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun midSongFrozenPosition_automaticallySkipsWithoutManualIntervention() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting(
            "station-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"), sampleTrack("t3"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        engines[0].currentPositionMs = 45_000L

        // Progress ticks advance position to 45_000, then position stays frozen for > 150ms
        advanceTimeBy(200L)
        runCurrent()

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals(2, engines.size)
        assertTrue(manager.state.value.logs.any { it.type == LogType.WARNING && it.message.contains("Playback stalled") })
        manager.stopPlayback()
    }

    @Test
    fun silentEngineStopDuringActivePlayback_automaticallyRecoversToNextTrack() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting(
            "station-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"), sampleTrack("t3"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)

        // Player dies/stops silently mid-song without onCompletion, onError, or buffering callback
        engines[0].currentPositionMs = 52_000L
        engines[0].isPlaying = false

        advanceTimeBy(200L)
        runCurrent()

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals(2, engines.size)
        engines[1].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun endOfTrackStallWithoutCompletionCallback_advancesCleanlyAsCompletion() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting(
            "station-1",
            listOf(sampleTrack("t1", durationMs = 180_000L), sampleTrack("t2"), sampleTrack("t3"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared(durationMs = 180_000L)

        // Position reaches 178_900ms (inside final 3s window) and stops without OnCompletionListener
        engines[0].currentPositionMs = 178_900L
        advanceTimeBy(160L)
        runCurrent()

        assertEquals("t2", manager.state.value.currentTrack?.id)
        assertEquals(2, engines.size)
        assertTrue(manager.state.value.logs.any { it.message.contains("Advancing to next song") })
        manager.stopPlayback()
    }

    @Test
    fun errorWhilePaused_doesNotLeaveBrokenEngineOnResumePlay() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting(
            "station-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)

        // User pauses, then underlying MediaPlayer errors while idle (dead TCP socket)
        manager.pause()
        assertFalse(manager.state.value.isPlaying)
        engines[0].simulateError(-38, 0)
        runCurrent()

        // Pressing Play must cleanly re-create an engine and start playing instead of failing silently
        manager.play()
        runCurrent()
        assertEquals(2, engines.size)
        engines[1].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun playRecoveringFromThrowingEngineStart_rebuildsPlayerCleanly() = runTest {
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, engines = engines)
        manager.enqueueTracksForTesting("station-1", listOf(sampleTrack("t1")))

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        manager.pause()

        // Simulate MediaPlayer.start() throwing IllegalStateException on resume
        engines[0].startException = IllegalStateException("Player in error state")
        manager.play()
        runCurrent()

        assertEquals(2, engines.size)
        engines[1].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun transientPlaylistOutage_autoRecoversWithoutManualSkip() = runTest {
        val tunerHealthy = AtomicBoolean(false)
        val endpoint = startMockPlaylistServer {
            if (tunerHealthy.get()) {
                listOf(sampleTrack("recovered-1", "Recovered Track"), sampleTrack("recovered-2"))
            } else {
                emptyList()
            }
        }
        val api = PandoraApiClient(baseEndpoint = endpoint)
        runBlocking { api.loginAndFetchStations("user@example.com", "secret") }

        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, apiClient = api, engines = engines)

        // Initial station selection fails to get tracks (tuner down transiently)
        manager.selectStation(sampleStation(), autoPlay = true)
        val failDeadline = System.currentTimeMillis() + 5_000L
        while (manager.state.value.isBuffering && System.currentTimeMillis() < failDeadline) {
            advanceTimeBy(50L)
            runCurrent()
            Thread.sleep(10)
        }
        assertFalse(manager.state.value.isPlaying)

        // Now Pandora comes back; bounded auto-recovery timer triggers without manual Next/Play
        tunerHealthy.set(true)
        val recoverDeadline = System.currentTimeMillis() + 5_000L
        while (manager.state.value.currentTrack?.id != "recovered-1" && System.currentTimeMillis() < recoverDeadline) {
            advanceTimeBy(30L)
            runCurrent()
            Thread.sleep(10)
        }

        assertEquals("recovered-1", manager.state.value.currentTrack?.id)
        assertNotNull(engines.lastOrNull())
        engines.last().simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        manager.stopPlayback()
    }

    @Test
    fun replenishReturningEmptyDuringTransition_handsOffToFetchPlaylistAndPlaysNextTrack() = runTest {
        val endpoint = startMockPlaylistServer { attempt ->
            when (attempt) {
                // First call is background checkAndReplenishPlaylist -> returns empty
                1 -> emptyList()
                // Second call is handoff fetchPlaylistAndPlay -> returns new batch
                else -> listOf(sampleTrack("handoff-1", "Handoff Track"), sampleTrack("handoff-2"))
            }
        }
        val api = PandoraApiClient(baseEndpoint = endpoint)
        runBlocking { api.loginAndFetchStations("user@example.com", "secret") }

        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, apiClient = api, engines = engines)
        manager.enqueueTracksForTesting("station-1", listOf(sampleTrack("t1")))

        // Selecting station consumes t1 (queue now 0 <= 2), kicking off checkAndReplenishPlaylist
        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()

        // t1 completes immediately while replenish is in-flight (or returns empty)
        engines[0].completionCallback?.invoke()

        val deadline = System.currentTimeMillis() + 5_000L
        while (manager.state.value.currentTrack?.id != "handoff-1" && System.currentTimeMillis() < deadline) {
            advanceTimeBy(30L)
            runCurrent()
            Thread.sleep(10)
        }

        assertEquals("handoff-1", manager.state.value.currentTrack?.id)
        assertTrue(engines.size >= 2)
        engines.last().simulatePrepared()
        assertTrue(manager.state.value.isPlaying)
        manager.stopPlayback()
    }
}
