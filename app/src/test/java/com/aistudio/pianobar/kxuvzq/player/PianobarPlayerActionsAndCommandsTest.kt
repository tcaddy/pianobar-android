package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.aistudio.pianobar.kxuvzq.data.PianobarPreferences
import com.aistudio.pianobar.kxuvzq.model.LogType
import com.aistudio.pianobar.kxuvzq.model.PlaylistCachePolicy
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PianobarPlayerActionsAndCommandsTest {

    private class FakePlaybackEngine : PlaybackEngine {
        var preparedCallback: (() -> Unit)? = null
        override var isPlaying: Boolean = false
        override var currentPositionMs: Long = 0L
        override var durationMs: Long = 180_000L
        var pauseCount = 0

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

    private fun sampleStation(id: String = "st-1", name: String = "Jazz Radio") = Station(
        id = id,
        name = name,
        description = "Smooth jazz",
        genre = "Jazz"
    )

    private fun sampleTrack(
        id: String,
        title: String = "Song $id",
        streamUrl: String = "https://audio.example.com/$id.aac",
        fetchedAtMs: Long = System.currentTimeMillis()
    ) = Track(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        artworkUrl = "",
        durationMs = 180_000L,
        streamUrl = streamUrl,
        stationId = "st-1",
        fetchedAtMs = fetchedAtMs
    )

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

    private fun startMockPandoraServer(
        recordedMethods: MutableList<String> = CopyOnWriteArrayList(),
        isSubscriber: Boolean = false,
        userLoginHandler: () -> String = {
            JSONObject().apply {
                put("stat", "ok")
                put("result", JSONObject().apply {
                    put("userAuthToken", "utok")
                    put("userId", "u1")
                    put("isSubscriber", isSubscriber)
                })
            }.toString()
        },
        stationsHandler: () -> JSONArray = { JSONArray() },
        rpcHandler: (method: String, requestBody: String) -> String? = { _, _ -> null },
        playlistHandler: (attempt: Int) -> List<Track> = { emptyList() }
    ): String {
        val playlistAttempt = AtomicInteger(0)
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/services/json/") { exchange ->
            val query = exchange.requestURI.rawQuery ?: ""
            val requestBody = exchange.requestBody.bufferedReader().readText()
            val method = Regex("(?:^|&)method=([^&]+)").find(query)?.groupValues?.get(1) ?: ""
            recordedMethods.add(method)

            val response = rpcHandler(method, requestBody) ?: when (method) {
                "auth.partnerLogin" -> JSONObject().apply {
                    put("stat", "ok")
                    put("result", JSONObject().apply {
                        put("partnerId", "p1")
                        put("partnerAuthToken", "ptok")
                        put("syncTime", encryptSyncTime(System.currentTimeMillis() / 1000L))
                    })
                }.toString()
                "auth.userLogin" -> userLoginHandler()
                "user.getStationList" -> JSONObject().apply {
                    put("stat", "ok")
                    put("result", JSONObject().apply {
                        put("stations", stationsHandler())
                    })
                }.toString()
                "station.getPlaylist" -> {
                    val tracks = playlistHandler(playlistAttempt.incrementAndGet())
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
                "station.addFeedback", "user.sleepSong", "bookmark.addSongBookmark" -> {
                    """{"stat":"ok","result":{}}"""
                }
                else -> """{"stat":"ok","result":{}}"""
            }

            val bytes = response.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        httpServer.start()
        server = httpServer
        return "http://127.0.0.1:${httpServer.address.port}/services/json/"
    }

    private fun createManager(
        testScope: TestScope,
        apiClient: PandoraApiClient,
        engines: MutableList<FakePlaybackEngine> = mutableListOf(),
        clockMs: () -> Long = { System.currentTimeMillis() },
        stallTimeoutMs: Long = 5_000L
    ): PianobarPlayerManager {
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val manager = PianobarPlayerManager.createForTesting(
            apiClient = apiClient,
            engineFactory = { FakePlaybackEngine().also { engines.add(it) } },
            stallTimeoutMs = stallTimeoutMs,
            endOfTrackStallMs = 3_000L,
            pollIntervalMs = 500L,
            recoveryDelaysMs = longArrayOf(60L, 120L),
            errorRetryDelayMs = 20L,
            clockMs = clockMs,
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
        return manager
    }

    private fun TestScope.awaitCondition(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            runCurrent()
            Thread.sleep(10)
        }
    }

    @Test
    fun loveTrack_affectsOnlyTheGivenTrack_andIsAddOnly() = runTest {
        val recordedMethods = CopyOnWriteArrayList<String>()
        val endpoint = startMockPandoraServer(recordedMethods = recordedMethods)
        val api = PandoraApiClient(baseEndpoint = endpoint)
        runBlocking { api.loginAndFetchStations("user@example.com", "secret") }

        val manager = createManager(this, apiClient = api)
        val current = sampleTrack("t-current")
        val historyTrack = sampleTrack("t-history").copy(stationId = "st-history")
        manager.setStateForTesting {
            it.copy(
                isUserLoggedIn = true,
                currentStation = sampleStation(),
                currentTrack = current,
                history = listOf(historyTrack)
            )
        }

        manager.loveTrack(historyTrack)
        awaitCondition { recordedMethods.count { it == "station.addFeedback" } == 1 }
        assertEquals(setOf("t-history"), manager.state.value.lovedTrackIds)
        assertEquals(1, recordedMethods.count { it == "station.addFeedback" })

        manager.loveTrack(historyTrack)
        runCurrent()
        Thread.sleep(100)
        runCurrent()
        assertEquals(setOf("t-history"), manager.state.value.lovedTrackIds)
        assertEquals(1, recordedMethods.count { it == "station.addFeedback" })
    }

    @Test
    fun bookmarkTrack_isAddOnly_andKeepsLocalState() = runTest {
        val recordedMethods = CopyOnWriteArrayList<String>()
        val endpoint = startMockPandoraServer(recordedMethods = recordedMethods)
        val api = PandoraApiClient(baseEndpoint = endpoint)
        runBlocking { api.loginAndFetchStations("user@example.com", "secret") }

        val manager = createManager(this, apiClient = api)
        manager.setStateForTesting {
            it.copy(
                isUserLoggedIn = true,
                currentStation = sampleStation(),
                currentTrack = sampleTrack("t1")
            )
        }

        manager.bookmarkTrack()
        awaitCondition { recordedMethods.count { it == "bookmark.addSongBookmark" } == 1 }
        assertTrue(manager.state.value.bookmarkedTrackIds.contains("t1"))
        assertEquals(1, recordedMethods.count { it == "bookmark.addSongBookmark" })

        manager.bookmarkTrack()
        runCurrent()
        Thread.sleep(100)
        runCurrent()
        assertTrue(manager.state.value.bookmarkedTrackIds.contains("t1"))
        assertEquals(1, recordedMethods.count { it == "bookmark.addSongBookmark" })
    }

    @Test
    fun executeTerminalCommand_dispatchesPlaybackFeedbackSleepAndHelpShortcuts() = runTest {
        val recordedMethods = CopyOnWriteArrayList<String>()
        val endpoint = startMockPandoraServer(recordedMethods = recordedMethods)
        val api = PandoraApiClient(baseEndpoint = endpoint)
        runBlocking { api.loginAndFetchStations("user@example.com", "secret") }

        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, apiClient = api, engines = engines)
        manager.setStateForTesting { it.copy(isUserLoggedIn = true, currentStation = sampleStation()) }
        manager.enqueueTracksForTesting(
            "st-1",
            listOf(sampleTrack("t1"), sampleTrack("t2"), sampleTrack("t3"), sampleTrack("t4"))
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        assertEquals("t1", manager.state.value.currentTrack?.id)
        assertTrue(manager.state.value.isPlaying)

        // '+' loves current track without skipping
        manager.executeTerminalCommand("+")
        assertTrue(manager.state.value.lovedTrackIds.contains("t1"))
        assertEquals("t1", manager.state.value.currentTrack?.id)

        // 'b' bookmarks current track
        manager.executeTerminalCommand("b")
        assertTrue(manager.state.value.bookmarkedTrackIds.contains("t1"))

        // '-' bans current track and skips to t2
        manager.executeTerminalCommand("-")
        runCurrent()
        assertTrue(manager.state.value.bannedTrackIds.contains("t1"))
        assertEquals("t2", manager.state.value.currentTrack?.id)
        engines[1].simulatePrepared()

        // 't' snoozes current track (t2) and skips to t3
        manager.executeTerminalCommand("t")
        runCurrent()
        assertEquals("t3", manager.state.value.currentTrack?.id)
        engines[2].simulatePrepared()

        // 'p' toggles pause/play
        manager.executeTerminalCommand("p")
        assertFalse(manager.state.value.isPlaying)
        manager.executeTerminalCommand("p")
        assertTrue(manager.state.value.isPlaying)

        // 'n' skips to t4
        manager.executeTerminalCommand("n")
        runCurrent()
        assertEquals("t4", manager.state.value.currentTrack?.id)

        // 'h', 's', 'help', 'sleep 5', 'sleep', and unknown command
        manager.executeTerminalCommand("h")
        assertTrue(manager.state.value.logs.any { it.prefix == "[h]" && it.message.contains("Recent Song History") })

        manager.executeTerminalCommand("s")
        assertTrue(manager.state.value.logs.any { it.prefix == "[s]" && it.message.contains("Available Stations") })

        manager.executeTerminalCommand("help")
        assertTrue(manager.state.value.logs.any { it.message.contains("Pianobar CLI Commands") })

        manager.executeTerminalCommand("sleep 5")
        assertTrue(manager.state.value.isSleepTimerActive)
        assertEquals(300L, manager.state.value.sleepTimerRemainingSeconds)

        // Toggling 'sleep' while active cancels the timer
        manager.executeTerminalCommand("sleep")
        assertFalse(manager.state.value.isSleepTimerActive)

        // Toggling 'sleep' while inactive starts 30m (1800s) timer
        manager.executeTerminalCommand("sleep")
        assertTrue(manager.state.value.isSleepTimerActive)
        assertEquals(1800L, manager.state.value.sleepTimerRemainingSeconds)
        manager.cancelSleepTimer(notify = false)

        manager.executeTerminalCommand("unknown_xyz")
        assertTrue(manager.state.value.logs.any { it.type == LogType.WARNING && it.message.contains("Unknown command") })

        val deadline = System.currentTimeMillis() + 5_000L
        while (
            (!recordedMethods.contains("station.addFeedback") ||
                !recordedMethods.contains("bookmark.addSongBookmark") ||
                !recordedMethods.contains("user.sleepSong")) &&
            System.currentTimeMillis() < deadline
        ) {
            runCurrent()
            Thread.sleep(10)
        }
        assertTrue(recordedMethods.contains("station.addFeedback"))
        assertTrue(recordedMethods.contains("bookmark.addSongBookmark"))
        assertTrue(recordedMethods.contains("user.sleepSong"))
        manager.stopPlayback()
    }

    @Test
    fun sleepTimer_countsDownAndAutoPausesPlaybackOnExpiration() = runTest {
        val endpoint = startMockPandoraServer()
        val api = PandoraApiClient(baseEndpoint = endpoint)
        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, apiClient = api, engines = engines, stallTimeoutMs = 120_000L)
        manager.setStateForTesting { it.copy(isUserLoggedIn = true, currentStation = sampleStation()) }
        manager.enqueueTracksForTesting("st-1", listOf(sampleTrack("t1")))

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        engines[0].simulatePrepared()
        assertTrue(manager.state.value.isPlaying)

        manager.startSleepTimer(minutes = 1)
        assertTrue(manager.state.value.isSleepTimerActive)
        assertEquals(60L, manager.state.value.sleepTimerRemainingSeconds)

        advanceTimeBy(30_000L)
        runCurrent()
        assertTrue(manager.state.value.isSleepTimerActive)
        assertEquals(30L, manager.state.value.sleepTimerRemainingSeconds)
        assertTrue(manager.state.value.isPlaying)

        advanceTimeBy(30_000L)
        runCurrent()
        assertFalse(manager.state.value.isSleepTimerActive)
        assertEquals(0L, manager.state.value.sleepTimerRemainingSeconds)
        assertFalse(manager.state.value.isPlaying)
        assertEquals(1, engines[0].pauseCount)
        assertTrue(manager.state.value.logs.any { it.prefix == "[z]" && it.message.contains("Sleep timer expired") })
        manager.stopPlayback()
    }

    @Test
    fun sleepTimer_persistsEndTimeAndRestoresAfterRestart() = runTest {
        val nowMs = AtomicLong(1_700_000_000_000L)
        val prefs = PianobarPreferences(context)
        prefs.clearAccount()
        prefs.sleepTimerEndAtMs = 0L
        val api = PandoraApiClient(baseEndpoint = "http://127.0.0.1:1/services/json/")

        val manager = createManager(this, apiClient = api, clockMs = { nowMs.get() })
        manager.initialize(context)
        manager.startSleepTimer(minutes = 10)
        assertTrue(manager.state.value.isSleepTimerActive)
        assertEquals(600L, manager.state.value.sleepTimerRemainingSeconds)
        assertEquals(nowMs.get() + 600_000L, prefs.sleepTimerEndAtMs)

        manager.cancelSleepTimer(notify = false)
        assertEquals(0L, prefs.sleepTimerEndAtMs)

        // Simulate a process restart 100 seconds before the timer ends
        nowMs.addAndGet(500_000L)
        prefs.sleepTimerEndAtMs = nowMs.get() + 100_000L
        val restarted = createManager(this, apiClient = api, clockMs = { nowMs.get() })
        restarted.initialize(context)
        assertTrue(restarted.state.value.isSleepTimerActive)
        assertEquals(100L, restarted.state.value.sleepTimerRemainingSeconds)

        advanceTimeBy(100_000L)
        runCurrent()
        assertFalse(restarted.state.value.isSleepTimerActive)
        assertEquals(0L, restarted.state.value.sleepTimerRemainingSeconds)
        assertEquals(0L, prefs.sleepTimerEndAtMs)
        restarted.stopPlayback()
    }

    @Test
    fun playlistCachePolicy_prunesExpiredTracksOnSelectStationAndSkipNext() = runTest {
        val nowMs = AtomicLong(1_700_000_000_000L)
        val endpoint = startMockPandoraServer { attempt ->
            listOf(
                sampleTrack("fresh-fetch-$attempt", fetchedAtMs = nowMs.get()),
                sampleTrack("fresh-fetch-next-$attempt", fetchedAtMs = nowMs.get())
            )
        }
        val api = PandoraApiClient(baseEndpoint = endpoint)
        runBlocking { api.loginAndFetchStations("user@example.com", "secret") }

        val engines = mutableListOf<FakePlaybackEngine>()
        val manager = createManager(this, apiClient = api, engines = engines, clockMs = { nowMs.get() })
        manager.setStateForTesting { it.copy(isUserLoggedIn = true) }

        val ageExpired = sampleTrack(
            id = "expired-age",
            fetchedAtMs = nowMs.get() - PlaylistCachePolicy.PLAYLIST_MAX_AGE_MS - 1_000L
        )
        val urlExpExpired = sampleTrack(
            id = "expired-exp",
            streamUrl = "https://audio.example.com/e.aac?exp=${(nowMs.get() / 1000L) - 5L}",
            fetchedAtMs = nowMs.get()
        )
        val validTrack1 = sampleTrack(
            id = "valid-1",
            streamUrl = "https://audio.example.com/v1.aac?exp=${(nowMs.get() / 1000L) + 3600L}",
            fetchedAtMs = nowMs.get()
        )
        val validTrack2 = sampleTrack(
            id = "valid-2",
            streamUrl = "https://audio.example.com/v2.aac?exp=${(nowMs.get() / 1000L) + 3600L}",
            fetchedAtMs = nowMs.get()
        )
        // Extra 3rd valid track so queue size == 3 after validTrack1 pops and doesn't immediately pre-fetch
        val validTrack3 = sampleTrack(
            id = "valid-3",
            streamUrl = "https://audio.example.com/v3.aac?exp=${(nowMs.get() / 1000L) + 3600L}",
            fetchedAtMs = nowMs.get()
        )
        val validTrack4 = sampleTrack(
            id = "valid-4",
            streamUrl = "https://audio.example.com/v4.aac?exp=${(nowMs.get() / 1000L) + 3600L}",
            fetchedAtMs = nowMs.get()
        )
        manager.enqueueTracksForTesting(
            "st-1",
            listOf(ageExpired, urlExpExpired, validTrack1, validTrack2, validTrack3, validTrack4)
        )

        manager.selectStation(sampleStation(), autoPlay = true)
        runCurrent()
        assertEquals("valid-1", manager.state.value.currentTrack?.id)
        engines[0].simulatePrepared()

        // Advance clock past playlist expiration age; remaining queued tracks (valid-2/3/4) are now stale
        nowMs.addAndGet(PlaylistCachePolicy.PLAYLIST_MAX_AGE_MS + 10_000L)
        manager.skipNext()

        val deadline = System.currentTimeMillis() + 5_000L
        while (manager.state.value.currentTrack?.id != "fresh-fetch-1" && System.currentTimeMillis() < deadline) {
            advanceTimeBy(30L)
            runCurrent()
            Thread.sleep(10)
        }

        assertEquals("fresh-fetch-1", manager.state.value.currentTrack?.id)
        assertTrue(manager.state.value.logs.any { it.message.contains("Cached playlist expired") })
        manager.stopPlayback()
    }

    @Test
    fun saveAndLoginAccount_and_logoutAccount_handleInvalidSuccessAndReset() = runTest {
        val failLoginEndpoint = startMockPandoraServer(
            userLoginHandler = {
                """{"stat":"fail","code":1002,"message":"AUTH_INVALID_USERNAME_PASSWORD"}"""
            }
        )
        val failingManager = createManager(this, apiClient = PandoraApiClient(failLoginEndpoint))
        failingManager.saveAndLoginAccount("bad@example.com", "wrong", highQuality = true)

        val errDeadline = System.currentTimeMillis() + 5_000L
        while (failingManager.state.value.isBuffering && System.currentTimeMillis() < errDeadline) {
            advanceTimeBy(30L)
            runCurrent()
            Thread.sleep(10)
        }
        assertFalse(failingManager.state.value.isUserLoggedIn)
        assertTrue(failingManager.state.value.error.orEmpty().contains("1002"))
        server?.stop(0)

        // Valid login loads & alphabetizes stations, auto-selects first non-QuickMix station, then logout clears all
        val okEndpoint = startMockPandoraServer(
            isSubscriber = true,
            stationsHandler = {
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("stationToken", "qm-tok")
                        put("stationName", "QuickMix")
                        put("isQuickMix", true)
                    })
                    put(JSONObject().apply {
                        put("stationToken", "z-tok")
                        put("stationName", "Zebra Beats")
                        put("isQuickMix", false)
                    })
                    put(JSONObject().apply {
                        put("stationToken", "a-tok")
                        put("stationName", "Ambient Mornings")
                        put("isQuickMix", false)
                    })
                }
            },
            playlistHandler = { listOf(sampleTrack("s-track-1")) }
        )
        val engines = mutableListOf<FakePlaybackEngine>()
        val okManager = createManager(this, apiClient = PandoraApiClient(okEndpoint), engines = engines)
        okManager.saveAndLoginAccount("listener@example.com", "secret", highQuality = true)

        val okDeadline = System.currentTimeMillis() + 5_000L
        while (okManager.state.value.currentTrack?.id != "s-track-1" && System.currentTimeMillis() < okDeadline) {
            advanceTimeBy(30L)
            runCurrent()
            Thread.sleep(10)
        }

        assertTrue(okManager.state.value.isUserLoggedIn)
        assertEquals(listOf("Ambient Mornings", "QuickMix", "Zebra Beats"), okManager.stations.value.map { it.name })
        assertEquals("a-tok", okManager.state.value.currentStation?.id)
        assertEquals("s-track-1", okManager.state.value.currentTrack?.id)
        assertTrue(okManager.state.value.isSubscriber)
        assertTrue(okManager.state.value.isHighQualityAudio)

        okManager.logoutAccount()
        assertFalse(okManager.state.value.isUserLoggedIn)
        assertFalse(okManager.state.value.isSubscriber)
        assertEquals("", okManager.state.value.userEmail)
        assertNull(okManager.state.value.currentStation)
        assertNull(okManager.state.value.currentTrack)
        assertTrue(okManager.stations.value.isEmpty())
    }

    @Test
    fun saveAndLoginAccount_marksFreeAccountAndDisablesHighQuality() = runTest {
        val freeEndpoint = startMockPandoraServer(
            isSubscriber = false,
            stationsHandler = {
                JSONArray().put(JSONObject().apply {
                    put("stationToken", "free-tok")
                    put("stationName", "Free Radio")
                })
            },
            playlistHandler = { listOf(sampleTrack("free-1")) }
        )
        val manager = createManager(this, apiClient = PandoraApiClient(freeEndpoint))
        manager.saveAndLoginAccount("free@example.com", "secret", highQuality = true)

        val deadline = System.currentTimeMillis() + 5_000L
        while (manager.state.value.currentTrack?.id != "free-1" && System.currentTimeMillis() < deadline) {
            advanceTimeBy(30L)
            runCurrent()
            Thread.sleep(10)
        }

        assertTrue(manager.state.value.isUserLoggedIn)
        assertFalse(manager.state.value.isSubscriber)
        assertFalse(manager.state.value.isHighQualityAudio)
        manager.stopPlayback()
        server?.stop(0)
    }

    @Test
    fun stationActions_callPandoraAndRefetchStationList() = runTest {
        val recordedMethods = CopyOnWriteArrayList<String>()
        val serverStations = mutableListOf(
            JSONObject().apply {
                put("stationToken", "qm-tok")
                put("stationId", "qm-tok")
                put("stationName", "QuickMix")
                put("isQuickMix", true)
                put("quickMixStationIds", JSONArray().put("a-tok"))
            },
            JSONObject().apply {
                put("stationToken", "a-tok")
                put("stationId", "a-tok")
                put("stationName", "Alpha Radio")
            }
        )
        val endpoint = startMockPandoraServer(
            recordedMethods = recordedMethods,
            stationsHandler = { JSONArray(serverStations.map { JSONObject(it.toString()) }) },
            playlistHandler = { listOf(sampleTrack("st-track-1")) },
            rpcHandler = { method, _ ->
                when (method) {
                    "music.search" -> JSONObject().apply {
                        put("stat", "ok")
                        put("result", JSONObject().apply {
                            put("artists", JSONArray().put(JSONObject().apply {
                                put("artistName", "Miles Davis")
                                put("musicToken", "R123")
                            }))
                        })
                    }.toString()
                    "station.createStation" -> {
                        serverStations.add(JSONObject().apply {
                            put("stationToken", "new-tok")
                            put("stationId", "new-tok")
                            put("stationName", "Miles Davis Radio")
                        })
                        JSONObject().apply {
                            put("stat", "ok")
                            put("result", JSONObject().apply {
                                put("stationToken", "new-tok")
                                put("stationId", "new-tok")
                                put("stationName", "Miles Davis Radio")
                            })
                        }.toString()
                    }
                    "station.renameStation" -> {
                        val index = serverStations.indexOfFirst { it.optString("stationToken") == "new-tok" }
                        if (index >= 0) {
                            serverStations[index] = JSONObject(serverStations[index].toString()).put("stationName", "Road Trip")
                        }
                        """{"stat":"ok","result":{}}"""
                    }
                    "user.setQuickMix" -> {
                        val quickMix = serverStations.first { it.optBoolean("isQuickMix") }
                        quickMix.put("quickMixStationIds", JSONArray().put("a-tok").put("new-tok"))
                        """{"stat":"ok","result":{}}"""
                    }
                    "station.deleteStation" -> {
                        serverStations.removeAll { it.optString("stationToken") == "new-tok" }
                        """{"stat":"ok","result":{}}"""
                    }
                    else -> null
                }
            }
        )
        val manager = createManager(this, apiClient = PandoraApiClient(endpoint))
        manager.saveAndLoginAccount("listener@example.com", "secret", highQuality = true)
        awaitCondition {
            manager.stations.value.size == 2 && manager.state.value.currentTrack?.id == "st-track-1"
        }
        assertTrue(manager.state.value.isUserLoggedIn)
        assertEquals("a-tok", manager.state.value.currentStation?.id)
        assertTrue(manager.stations.value.first { it.id == "a-tok" }.isInQuickMix)

        manager.createCustomStation("Road Trip", "Miles Davis")
        awaitCondition {
            recordedMethods.contains("station.renameStation") &&
                manager.stations.value.any { it.id == "new-tok" && it.name == "Road Trip" }
        }
        assertTrue(recordedMethods.contains("music.search"))
        assertTrue(recordedMethods.contains("station.createStation"))
        assertTrue(recordedMethods.contains("station.renameStation"))
        assertEquals("new-tok", manager.state.value.currentStation?.id)

        manager.toggleStationQuickMix("new-tok")
        awaitCondition {
            recordedMethods.contains("user.setQuickMix") &&
                manager.stations.value.any { it.id == "new-tok" && it.isInQuickMix }
        }

        manager.deleteStation("new-tok")
        awaitCondition {
            recordedMethods.contains("station.deleteStation") &&
                manager.stations.value.none { it.id == "new-tok" }
        }
        assertEquals("a-tok", manager.state.value.currentStation?.id)
        manager.stopPlayback()
        manager.logoutAccount()
        server?.stop(0)
    }

    @Test
    fun saveAndLoginAccount_emptyStationListDoesNotCreateLocalStation() = runTest {
        val recordedMethods = CopyOnWriteArrayList<String>()
        val endpoint = startMockPandoraServer(recordedMethods = recordedMethods)
        val manager = createManager(this, apiClient = PandoraApiClient(endpoint))
        manager.saveAndLoginAccount("empty@example.com", "secret", highQuality = true)
        awaitCondition {
            manager.state.value.logs.any { it.message.contains("No stations found") }
        }
        assertTrue(manager.state.value.isUserLoggedIn)
        assertTrue(manager.stations.value.isEmpty())
        assertFalse(recordedMethods.contains("station.createStation"))
        manager.logoutAccount()
        server?.stop(0)
    }
}
