package com.aistudio.pianobar.kxuvzq.service

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import com.aistudio.pianobar.kxuvzq.MainActivity
import com.aistudio.pianobar.kxuvzq.data.PianobarPreferences
import com.aistudio.pianobar.kxuvzq.model.LogType
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarArtworkRenderer
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PianobarPlaybackServiceTest {

    private lateinit var app: Application
    private lateinit var playerManager: PianobarPlayerManager
    private var controller: ServiceController<PianobarPlaybackService>? = null
    private var server: HttpServer? = null

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        PianobarPreferences(app).clearAccount()
        playerManager = PianobarPlayerManager.getInstance()
        playerManager.logoutAccount()
        playerManager.setStateForTesting { PlayerState() }
        Coil.reset()
    }

    @After
    fun tearDown() {
        controller?.destroy()
        controller = null
        playerManager.logoutAccount()
        playerManager.setStateForTesting { PlayerState() }
        PianobarPreferences(app).clearAccount()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        server?.stop(0)
        server = null
        Coil.reset()
    }

    private fun startService(): PianobarPlaybackService {
        val intent = Intent(app, PianobarPlaybackService::class.java).apply {
            action = PianobarPlaybackService.ACTION_START
        }
        val ctrl = Robolectric.buildService(PianobarPlaybackService::class.java, intent)
            .create()
            .startCommand(0, 0)
        controller = ctrl
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        return ctrl.get()
    }

    private fun sampleStation() = Station(
        id = "station-svc",
        name = "Classical Piano",
        description = "Calm keys",
        genre = "Classical"
    )

    private fun sampleTrack(id: String, title: String, artist: String, artworkUrl: String = "") = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album $id",
        artworkUrl = artworkUrl,
        durationMs = 210_000L,
        streamUrl = "https://audio.example.com/$id.aac",
        stationId = "station-svc",
        audioBitrate = "AAC 192k"
    )

    private fun mediaSessionCallback(service: PianobarPlaybackService): MediaSession.Callback {
        val sessionField = PianobarPlaybackService::class.java.getDeclaredField("mediaSession")
        sessionField.isAccessible = true
        val session = sessionField.get(service) as MediaSession
        val handlerField = MediaSession::class.java.getDeclaredField("mCallback").apply {
            isAccessible = true
        }
        val handler = handlerField.get(session) ?: error("MediaSession callback handler not found")
        val callbackField = handler.javaClass.declaredFields.firstOrNull {
            MediaSession.Callback::class.java.isAssignableFrom(it.type)
        } ?: error("MediaSession callback field not found")
        callbackField.isAccessible = true
        return callbackField.get(handler) as MediaSession.Callback
    }

    private fun createPngBytes(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    @Test
    fun destroy_cancelsServiceScope() {
        val service = startService()
        val scopeField = PianobarPlaybackService::class.java.getDeclaredField("serviceScope").apply {
            isAccessible = true
        }
        val scope = scopeField.get(service) as CoroutineScope
        assertTrue("Service scope must be active while the service runs", scope.isActive)

        controller?.destroy()
        controller = null
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse("Service scope must be cancelled in onDestroy", scope.isActive)
    }

    @Test
    fun manifest_controlReceiverIsNotExported() {
        val info = app.packageManager.getReceiverInfo(
            ComponentName(app, PianobarControlReceiver::class.java),
            0
        )
        assertFalse("Playback control receiver must stay private to the app", info.exported)
    }

    @Test
    fun startCommand_ignoresPlaybackControlActionsSentToExportedService() {
        val t1 = sampleTrack("t-keep", "Song One", "Artist One")
        val t2 = sampleTrack("t-skip", "Song Two", "Artist Two")
        playerManager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = t1,
                isPlaying = true,
                isUserLoggedIn = true
            )
        }
        playerManager.enqueueTracksForTesting("station-svc", listOf(t2))

        val service = startService()
        val actions = listOf(
            PianobarPlaybackService.ACTION_PLAY,
            PianobarPlaybackService.ACTION_PAUSE,
            PianobarPlaybackService.ACTION_TOGGLE,
            PianobarPlaybackService.ACTION_NEXT,
            PianobarPlaybackService.ACTION_STOP
        )
        actions.forEach { action ->
            service.onStartCommand(
                Intent(app, PianobarPlaybackService::class.java).setAction(action),
                0,
                0
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }

        assertTrue("Playback must keep running", playerManager.state.value.isPlaying)
        assertEquals("t-keep", playerManager.state.value.currentTrack?.id)
    }

    @Test
    fun nullIntentRestart_doesNotCrash_andIsNotSticky() {
        val service = startService()
        val result = service.onStartCommand(null, 0, 1)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(android.app.Service.START_NOT_STICKY, result)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull(Shadows.shadowOf(nm).getNotification(PianobarPlaybackService.NOTIFICATION_ID))
    }

    @Test
    fun progressTicks_doNotRebuildNotificationOrMetadata() {
        playerManager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = sampleTrack("t-tick", "Song One", "Artist One"),
                isPlaying = true,
                isUserLoggedIn = true
            )
        }
        val service = startService()
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notificationBefore = Shadows.shadowOf(nm).getNotification(PianobarPlaybackService.NOTIFICATION_ID)
        val metadataBefore = service.getMediaMetadataForTesting()
        assertNotNull(notificationBefore)
        assertNotNull(metadataBefore)

        playerManager.setPositionForTesting(42_000L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertSame(
            "Progress ticks must not rebuild the notification",
            notificationBefore,
            Shadows.shadowOf(nm).getNotification(PianobarPlaybackService.NOTIFICATION_ID)
        )
        assertSame(
            "Progress ticks must not rebuild MediaMetadata",
            metadataBefore,
            service.getMediaMetadataForTesting()
        )
        assertEquals(42_000L, service.getMediaPlaybackStateForTesting()?.position)

        playerManager.addLog("[i]", "log line", LogType.INFO)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertSame(
            "Log lines must not rebuild the notification",
            notificationBefore,
            Shadows.shadowOf(nm).getNotification(PianobarPlaybackService.NOTIFICATION_ID)
        )
        assertSame(
            "Log lines must not rebuild MediaMetadata",
            metadataBefore,
            service.getMediaMetadataForTesting()
        )

        playerManager.setStateForTesting { it.copy(isPlaying = false) }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertNotSame(
            "Play state change must rebuild the notification",
            notificationBefore,
            Shadows.shadowOf(nm).getNotification(PianobarPlaybackService.NOTIFICATION_ID)
        )
    }

    @Test
    fun mediaSession_opensAppWhenMediaCardIsTapped() {
        val service = startService()
        val sessionActivity = service.getSessionActivityForTesting()
        assertNotNull("MediaSession must have a session activity", sessionActivity)
        val savedIntent = Shadows.shadowOf(sessionActivity!!).getSavedIntent()
        assertEquals(MainActivity::class.java.name, savedIntent.component?.className)
        assertEquals(app.packageName, savedIntent.component?.packageName)
    }

    @Test
    fun mediaSession_registersMediaButtonReceiver() {
        val service = startService()
        val receiver = service.getMediaButtonReceiverForTesting()
        assertNotNull("MediaSession must have a media button receiver", receiver)
        val savedIntent = Shadows.shadowOf(receiver!!).getSavedIntent()
        assertEquals(PianobarMediaButtonReceiver::class.java.name, savedIntent.component?.className)
        assertEquals(Intent.ACTION_MEDIA_BUTTON, savedIntent.action)
    }

    @Test
    fun notificationExposesStrictlyThreeActions_andNeverIncludesLoveOrBan() {
        val track = sampleTrack("t-1", "Clair de Lune", "Claude Debussy")
        playerManager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = track,
                isPlaying = true,
                isUserLoggedIn = true
            )
        }

        startService()

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = Shadows.shadowOf(nm).getNotification(PianobarPlaybackService.NOTIFICATION_ID)
        assertNotNull("Expected active playback notification", notification)

        val actions = notification!!.actions
        assertNotNull(actions)
        assertEquals("Notification must contain strictly Play/Pause, Skip, Close", 3, actions!!.size)

        val titles = actions.map { it.title.toString() }
        assertEquals(listOf("Pause (p)", "Skip (n)", "Close"), titles)
        actions.forEach { action ->
            val target = Shadows.shadowOf(action.actionIntent).getSavedIntent()
            assertEquals(
                "Notification actions must go to the private control receiver",
                PianobarControlReceiver::class.java.name,
                target.component?.className
            )
        }
        titles.forEach { label ->
            val lower = label.lowercase()
            assertFalse("Notification must never include Love (+): $label", lower.contains("love") || lower.contains("+"))
            assertFalse("Notification must never include Ban (-): $label", lower.contains("ban") || lower.contains("-"))
        }

        val extras = notification.extras
        assertEquals("Clair de Lune", extras.getString(android.app.Notification.EXTRA_TITLE))
        assertTrue(extras.getString(android.app.Notification.EXTRA_TEXT).orEmpty().contains("Claude Debussy"))
    }

    @Test
    fun becomingNoisyBroadcast_pausesActivePlayingAndBufferingStates() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_NORMAL
        Shadows.shadowOf(am).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        playerManager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = sampleTrack("t-noisy", "Nocturne", "Chopin"),
                isPlaying = true,
                isUserLoggedIn = true
            )
        }

        val service = startService()

        // Receiver must be registered while playing; verify broadcast pauses playback
        val registeredReceivers = Shadows.shadowOf(app).registeredReceivers
        val noisyWrapper = registeredReceivers.firstOrNull { wrapper ->
            wrapper.intentFilter.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        assertNotNull("Becoming-noisy receiver must be registered during playback", noisyWrapper)

        noisyWrapper!!.broadcastReceiver.onReceive(service, Intent("other.action"))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(playerManager.state.value.isPlaying)

        noisyWrapper.broadcastReceiver.onReceive(service, Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse("Playback must pause on ACTION_AUDIO_BECOMING_NOISY", playerManager.state.value.isPlaying)
        assertTrue(
            playerManager.logs.value.any {
                it.type == LogType.WARNING && it.message.contains("Bluetooth/headset")
            }
        )

        // Also stays armed while buffering (pre-prepared stream)
        playerManager.setStateForTesting {
            it.copy(isPlaying = false, isBuffering = true)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val bufferingNoisyWrapper = Shadows.shadowOf(app).registeredReceivers.firstOrNull { wrapper ->
            wrapper.intentFilter.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        assertNotNull("Becoming-noisy receiver must remain registered while buffering", bufferingNoisyWrapper)

        bufferingNoisyWrapper!!.broadcastReceiver.onReceive(service, Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse("Buffering must pause on ACTION_AUDIO_BECOMING_NOISY", playerManager.state.value.isBuffering)
    }

    @Test
    fun trackTransition_updatesMediaSessionMetadataAndClearsStaleArtworkImmediately() {
        val redPng = createPngBytes(Color.RED)
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/art1.png") { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, redPng.size.toLong())
            exchange.responseBody.use { it.write(redPng) }
        }
        httpServer.createContext("/art2.png") { exchange ->
            // Art 2 is unavailable -> should keep placeholder, never art1 bitmap
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        httpServer.start()
        server = httpServer
        val baseUrl = "http://127.0.0.1:${httpServer.address.port}"
        val art1Url = "$baseUrl/art1.png"
        val art2Url = "$baseUrl/art2.png"

        playerManager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = sampleTrack("t-1", "Song One", "Artist One", artworkUrl = art1Url),
                isPlaying = true,
                isUserLoggedIn = true
            )
        }

        val service = startService()

        // Wait briefly for Coil + HTTP fetch of Song 1's artwork
        val deadline = System.currentTimeMillis() + 5_000L
        while (service.getArtworkSnapshotForTesting().second == null && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertNotNull("Expected raw artwork to load for Song One", service.getArtworkSnapshotForTesting().second)
        val meta1 = service.getMediaMetadataForTesting()
        assertEquals("Song One", meta1?.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Artist One", meta1?.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertEquals(PlaybackState.STATE_PLAYING, service.getMediaPlaybackStateForTesting()?.state)

        // Transition immediately to Song Two whose artwork 404s
        playerManager.setStateForTesting {
            it.copy(
                currentTrack = sampleTrack("t-2", "Song Two", "Artist Two", artworkUrl = art2Url),
                isPlaying = false,
                isBuffering = true
            )
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val (url2, raw2, current2) = service.getArtworkSnapshotForTesting()
        assertEquals(art2Url, url2)
        assertNull("Stale raw artwork from Song One must be cleared immediately on track change", raw2)
        assertNotNull(current2)

        val expectedPlaceholder = PianobarArtworkRenderer.renderThemedArtwork(
            context = app,
            rawArtwork = null,
            palette = PianobarThemes.fromId(PianobarThemes.DEFAULT_ID),
            targetPx = 320,
            cornerRadiusRatio = 0.08f
        )
        assertTrue(
            "Lockscreen bitmap must immediately reset to themed placeholder instead of Song One's art",
            current2!!.sameAs(expectedPlaceholder)
        )

        val meta2 = service.getMediaMetadataForTesting()
        assertEquals("Song Two", meta2?.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Artist Two", meta2?.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertEquals(PlaybackState.STATE_BUFFERING, service.getMediaPlaybackStateForTesting()?.state)
    }

    @Test
    fun startCommandAndMediaSessionCallbacks_dispatchPlaybackControls() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_NORMAL
        Shadows.shadowOf(am).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        val station = sampleStation()
        val t1 = sampleTrack("cmd-1", "Song One", "Artist One")
        val t2 = sampleTrack("cmd-2", "Song Two", "Artist Two")
        val t3 = sampleTrack("cmd-3", "Song Three", "Artist Three")
        val t4 = sampleTrack("cmd-4", "Song Four", "Artist Four")
        val t5 = sampleTrack("cmd-5", "Song Five", "Artist Five")
        val t6 = sampleTrack("cmd-6", "Song Six", "Artist Six")

        playerManager.setStateForTesting {
            PlayerState(
                currentStation = station,
                currentTrack = t1,
                isPlaying = true,
                isUserLoggedIn = true
            )
        }
        // Keep more than two queued tracks so skipNext does not start a real Pandora fetch.
        playerManager.enqueueTracksForTesting(station.id, listOf(t2, t3, t4, t5, t6))

        val service = startService()
        val controlReceiver = PianobarControlReceiver()
        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_PAUSE)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(playerManager.state.value.isPlaying)

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_PLAY)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(playerManager.state.value.isPlaying || playerManager.state.value.isBuffering)

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_TOGGLE)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_NEXT)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals("cmd-2", playerManager.state.value.currentTrack?.id)

        val callback = mediaSessionCallback(service)
        callback.onPlay()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(playerManager.state.value.isPlaying || playerManager.state.value.isBuffering)

        callback.onPause()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(playerManager.state.value.isPlaying)

        callback.onSkipToNext()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(playerManager.state.value.currentTrack)

        callback.onSeekTo(42_000L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_STOP)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(playerManager.state.value.isPlaying)

        callback.onStop()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(playerManager.state.value.isPlaying)
    }
}
