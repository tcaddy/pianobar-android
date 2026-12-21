package com.aistudio.pianobar.kxuvzq.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.service.PianobarControlReceiver
import com.aistudio.pianobar.kxuvzq.service.PianobarPlaybackService
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarArtworkRenderer
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PianobarWidgetTest {

    private var server: HttpServer? = null

    @Before
    fun setUp() {
        PianobarWidgetProvider.clearArtworkCacheForTesting()
        Coil.reset()
    }

    @After
    fun tearDown() {
        PianobarWidgetProvider.clearArtworkCacheForTesting()
        server?.stop(0)
        server = null
        Coil.reset()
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
    fun widgetDrawablesInflateCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf(
            R.drawable.widget_bg,
            R.drawable.widget_bg_midnight,
            R.drawable.widget_bg_amber_crt,
            R.drawable.widget_bg_ice,
            R.drawable.widget_bg_solarized,
            R.drawable.widget_bg_newsprint,
            R.drawable.widget_bg_ai_slop,
            R.drawable.widget_play_btn_midnight,
            R.drawable.widget_play_btn_amber_crt,
            R.drawable.widget_play_btn_ice,
            R.drawable.widget_play_btn_solarized,
            R.drawable.widget_play_btn_newsprint,
            R.drawable.widget_play_btn_ai_slop,
            R.drawable.widget_btn_ripple,
            R.drawable.widget_play_btn_ripple,
            R.drawable.ic_icon_snooze
        ).forEach { resId ->
            assertNotNull("Widget drawable $resId should inflate", ContextCompat.getDrawable(context, resId))
        }
    }

    @Test
    fun standardWidgetLayoutFollowsNotificationMetadata() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val track = Track(
            id = "t-1",
            title = "Clair de Lune",
            artist = "Claude Debussy",
            album = "Suite bergamasque",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1",
            audioBitrate = "AAC 192 kbps"
        )
        val station = Station(
            id = "s-1",
            name = "Solo Piano Radio",
            description = "",
            genre = "Classical"
        )
        val playingState = PlayerState(
            currentStation = station,
            currentTrack = track,
            isPlaying = true,
            isUserLoggedIn = true
        )

        val remoteViews = PianobarWidgetProvider.buildRemoteViewsForState(
            context = context,
            state = playingState,
            isCompact = false
        )
        val container = FrameLayout(context)
        val view = remoteViews.apply(context, container)

        assertEquals(
            "pianobar • AAC 192 kbps",
            view.findViewById<TextView>(R.id.widget_subtext).text.toString()
        )
        assertEquals(
            "Clair de Lune",
            view.findViewById<TextView>(R.id.widget_title).text.toString()
        )
        assertEquals(
            "Claude Debussy • Solo Piano Radio",
            view.findViewById<TextView>(R.id.widget_subtitle).text.toString()
        )

        val playPauseBtn = view.findViewById<ImageButton>(R.id.widget_btn_play_pause)
        assertEquals(context.getString(R.string.widget_cd_pause), playPauseBtn.contentDescription.toString())
        assertNotNull(view.findViewById<ImageButton>(R.id.widget_btn_next))
        assertNotNull(view.findViewById<ImageButton>(R.id.widget_btn_stop))
    }

    @Test
    fun compactWidgetLayoutRendersEssentialControls() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val idleState = PlayerState(isPlaying = false, isUserLoggedIn = false)

        val remoteViews = PianobarWidgetProvider.buildRemoteViewsForState(
            context = context,
            state = idleState,
            isCompact = true
        )
        val view = remoteViews.apply(context, FrameLayout(context))

        assertEquals(
            context.getString(R.string.widget_default_title),
            view.findViewById<TextView>(R.id.widget_title).text.toString()
        )
        assertEquals(
            context.getString(R.string.widget_subtitle_sign_in),
            view.findViewById<TextView>(R.id.widget_subtitle).text.toString()
        )
        val playPauseBtn = view.findViewById<ImageButton>(R.id.widget_btn_play_pause)
        assertEquals(context.getString(R.string.widget_cd_play), playPauseBtn.contentDescription.toString())
        assertNull(view.findViewById<ImageButton>(R.id.widget_btn_stop))
    }

    @Test
    fun widgetAppliesAllThemesAndAiSlopSubtext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val track = Track(
            id = "t-2",
            title = "Gymnopédie No. 1",
            artist = "Erik Satie",
            album = "Piano Works",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1",
            audioBitrate = "AAC 192k"
        )
        com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes.all.forEach { palette ->
            val state = PlayerState(
                currentTrack = track,
                isPlaying = true,
                isUserLoggedIn = true,
                themeId = palette.id
            )
            val standardView = PianobarWidgetProvider.buildRemoteViewsForState(
                context = context,
                state = state,
                isCompact = false
            ).apply(context, FrameLayout(context))

            val titleView = standardView.findViewById<TextView>(R.id.widget_title)
            assertEquals(
                androidx.compose.ui.graphics.Color(titleView.currentTextColor),
                palette.textPrimary
            )
            val subtext = standardView.findViewById<TextView>(R.id.widget_subtext).text.toString()
            if (palette.id == "ai-slop") {
                assertTrue(subtext.startsWith("✨ pianobar"))
            } else {
                assertTrue(subtext.startsWith("pianobar"))
            }

            val compactView = PianobarWidgetProvider.buildRemoteViewsForState(
                context = context,
                state = state,
                isCompact = true
            ).apply(context, FrameLayout(context))
            assertNotNull(compactView.findViewById<ImageButton>(R.id.widget_btn_play_pause))

            val placeholder = com.aistudio.pianobar.kxuvzq.ui.theme.PianobarArtworkRenderer.renderThemedPlaceholder(
                context = context,
                palette = palette,
                targetPx = 160
            )
            assertEquals(160, placeholder.width)
            assertEquals(160, placeholder.height)
        }
    }

    @Test
    fun artworkIsScaledForBinderSafety() {
        val largeBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val rounded = PianobarWidgetProvider.createRoundedWidgetBitmap(largeBitmap, targetPx = 160)
        assertEquals(160, rounded.width)
        assertEquals(160, rounded.height)
    }

    @Test
    fun manifestRegistersAppWidgetReceiver() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
            component = ComponentName(context, PianobarWidgetProvider::class.java)
        }
        val receivers = context.packageManager.queryBroadcastReceivers(intent, 0)
        assertTrue(
            "PianobarWidgetProvider must be registered in AndroidManifest",
            receivers.any { it.activityInfo.name == PianobarWidgetProvider::class.java.name }
        )
    }

    @Test
    fun staleArtworkCallbackDoesNotPoisonCurrentSongCacheOrWidget() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowWidgetManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = shadowWidgetManager.createWidget(
            PianobarWidgetProvider::class.java,
            R.layout.widget_pianobar
        )

        val song1Url = "https://art.example/song1.jpg"
        val song2Url = "https://art.example/song2.jpg"
        val song1Bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val song2Bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
        }

        val song2State = PlayerState(
            currentStation = Station(id = "s-1", name = "Synthwave Radio", description = "", genre = "Electronic"),
            currentTrack = Track(
                id = "t-2",
                title = "Song Two",
                artist = "Artist Two",
                album = "Album Two",
                artworkUrl = song2Url,
                streamUrl = "",
                stationId = "s-1",
                audioBitrate = "AAC 192k"
            ),
            isPlaying = true,
            isUserLoggedIn = true
        )

        // Late async completion from Song 1 arrives after player already moved to Song 2
        PianobarWidgetProvider.updateAllWidgets(
            context = context,
            state = song2State,
            artworkBitmap = song1Bitmap,
            expectedArtworkUrl = song1Url
        )

        assertNull(
            "Song 1 artwork must never be cached under Song 2's URL",
            PianobarWidgetProvider.getCachedRawArtworkForTesting(song2Url)
        )
        assertEquals("" to false, PianobarWidgetProvider.getLastRenderedArtworkStateForTesting())

        val expectedPlaceholder = PianobarArtworkRenderer.renderThemedPlaceholder(
            context = context,
            palette = PianobarThemes.fromId(song2State.themeId),
            targetPx = 160,
            cornerRadiusRatio = 0.16f
        )
        val fallbackView = shadowWidgetManager.getViewFor(widgetId)
        val fallbackArt = (fallbackView.findViewById<ImageView>(R.id.widget_artwork).drawable as BitmapDrawable).bitmap
        assertEquals("Song Two", fallbackView.findViewById<TextView>(R.id.widget_title).text.toString())
        assertTrue(
            "Widget must render themed placeholder rather than Song 1's stale bitmap alongside Song 2's title",
            fallbackArt.sameAs(expectedPlaceholder)
        )

        // Real Song 2 artwork arrives
        PianobarWidgetProvider.updateAllWidgets(
            context = context,
            state = song2State,
            artworkBitmap = song2Bitmap,
            expectedArtworkUrl = song2Url
        )

        assertSame(song2Bitmap, PianobarWidgetProvider.getCachedRawArtworkForTesting(song2Url))
        assertEquals(song2Url to true, PianobarWidgetProvider.getLastRenderedArtworkStateForTesting())
        val updatedView = shadowWidgetManager.getViewFor(widgetId)
        val updatedArt = (updatedView.findViewById<ImageView>(R.id.widget_artwork).drawable as BitmapDrawable).bitmap
        assertFalse("Widget artwork should replace placeholder once real Song 2 art loads", updatedArt.sameAs(expectedPlaceholder))
    }

    @Test
    fun perUrlArtworkCacheIsolatesTracksAndClearsArtOnBlankUrl() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowWidgetManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = shadowWidgetManager.createWidget(
            PianobarWidgetProvider::class.java,
            R.layout.widget_pianobar
        )

        val url1 = "https://art.example/track-a.jpg"
        val url2 = "https://art.example/track-b.jpg"
        val bmp1 = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val bmp2 = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }

        val trackA = Track(
            id = "a",
            title = "Track A",
            artist = "Artist A",
            album = "Album A",
            artworkUrl = url1,
            streamUrl = "",
            stationId = "s-1"
        )
        val trackB = Track(
            id = "b",
            title = "Track B",
            artist = "Artist B",
            album = "Album B",
            artworkUrl = url2,
            streamUrl = "",
            stationId = "s-1"
        )
        val trackNoArt = Track(
            id = "c",
            title = "Track C",
            artist = "Artist C",
            album = "Album C",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1"
        )

        PianobarWidgetProvider.updateAllWidgets(
            context,
            PlayerState(currentTrack = trackA, isPlaying = true, isUserLoggedIn = true),
            artworkBitmap = bmp1,
            expectedArtworkUrl = url1
        )
        PianobarWidgetProvider.updateAllWidgets(
            context,
            PlayerState(currentTrack = trackB, isPlaying = true, isUserLoggedIn = true),
            artworkBitmap = bmp2,
            expectedArtworkUrl = url2
        )

        assertSame(bmp1, PianobarWidgetProvider.getCachedRawArtworkForTesting(url1))
        assertSame(bmp2, PianobarWidgetProvider.getCachedRawArtworkForTesting(url2))
        assertEquals(url2 to true, PianobarWidgetProvider.getLastRenderedArtworkStateForTesting())

        val expectedPlaceholder = PianobarArtworkRenderer.renderThemedPlaceholder(
            context = context,
            palette = PianobarThemes.fromId(PianobarThemes.DEFAULT_ID),
            targetPx = 160,
            cornerRadiusRatio = 0.16f
        )
        val viewB = shadowWidgetManager.getViewFor(widgetId)
        val artB = (viewB.findViewById<ImageView>(R.id.widget_artwork).drawable as BitmapDrawable).bitmap
        assertFalse(artB.sameAs(expectedPlaceholder))

        // Transitioning to a track with blank artworkUrl must render themed placeholder, not Track B's cached bitmap
        PianobarWidgetProvider.updateAllWidgets(
            context,
            PlayerState(currentTrack = trackNoArt, isPlaying = true, isUserLoggedIn = true)
        )
        assertEquals("" to false, PianobarWidgetProvider.getLastRenderedArtworkStateForTesting())
        val viewC = shadowWidgetManager.getViewFor(widgetId)
        val artC = (viewC.findViewById<ImageView>(R.id.widget_artwork).drawable as BitmapDrawable).bitmap
        assertEquals("Track C", viewC.findViewById<TextView>(R.id.widget_title).text.toString())
        assertTrue(artC.sameAs(expectedPlaceholder))
    }

    @Test
    fun onReceive_whenLoggedOut_opensMainActivityInsteadOfPlaying() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val manager = com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager.getInstance()
        manager.logoutAccount()
        manager.setStateForTesting { PlayerState(isUserLoggedIn = false, isPlaying = false) }

        val controlReceiver = PianobarControlReceiver()
        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_TOGGLE)
        )
        val launchedToggle = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Logged-out toggle tap should launch MainActivity", launchedToggle)
        assertEquals(com.aistudio.pianobar.kxuvzq.MainActivity::class.java.name, launchedToggle.component?.className)

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_NEXT)
        )
        val launchedNext = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Logged-out next tap should launch MainActivity", launchedNext)
        assertEquals(com.aistudio.pianobar.kxuvzq.MainActivity::class.java.name, launchedNext.component?.className)

        manager.logoutAccount()
        manager.setStateForTesting { PlayerState() }
    }

    @Test
    fun onReceive_whenLoggedIn_dispatchesToggleNextAndStop() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val am = app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        am.mode = android.media.AudioManager.MODE_NORMAL
        Shadows.shadowOf(am).setNextFocusRequestResponse(android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        val manager = com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager.getInstance()
        val station = Station(id = "st-w", name = "Widget Radio", description = "", genre = "Jazz")
        val t1 = Track(id = "tw-1", title = "Widget Song 1", artist = "A1", album = "Al1", artworkUrl = "", streamUrl = "https://audio.example.com/1.aac", stationId = "st-w")
        val t2 = Track(id = "tw-2", title = "Widget Song 2", artist = "A2", album = "Al2", artworkUrl = "", streamUrl = "https://audio.example.com/2.aac", stationId = "st-w")
        manager.logoutAccount()
        manager.setStateForTesting {
            PlayerState(isUserLoggedIn = true, currentStation = station, currentTrack = t1, isPlaying = false, isBuffering = false)
        }
        manager.enqueueTracksForTesting("st-w", listOf(t2))

        val controlReceiver = PianobarControlReceiver()

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_TOGGLE)
        )
        assertTrue("Logged-in toggle should initiate playback/buffering", manager.state.value.isBuffering || manager.state.value.isPlaying)

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_NEXT)
        )
        assertEquals("tw-2", manager.state.value.currentTrack?.id)

        controlReceiver.onReceive(
            app,
            Intent(app, PianobarControlReceiver::class.java).setAction(PianobarPlaybackService.ACTION_STOP)
        )
        assertFalse(manager.state.value.isPlaying)
        assertFalse(manager.state.value.isBuffering)

        manager.logoutAccount()
        manager.setStateForTesting { PlayerState() }
    }

    @Test
    fun widgetArtworkFetch_loadsRemoteArtworkAndRendersIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val png = createPngBytes(Color.RED)
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/widget-art.png") { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, png.size.toLong())
            exchange.responseBody.use { it.write(png) }
        }
        httpServer.start()
        server = httpServer
        val artworkUrl = "http://127.0.0.1:${httpServer.address.port}/widget-art.png"
        val shadowWidgetManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = shadowWidgetManager.createWidget(
            PianobarWidgetProvider::class.java,
            R.layout.widget_pianobar
        )
        val manager = PianobarPlayerManager.getInstance()
        val station = Station(id = "s-art", name = "Art Radio", description = "", genre = "Electronic")
        val track = Track(
            id = "t-art",
            title = "Art Song",
            artist = "Art Artist",
            album = "Art Album",
            artworkUrl = artworkUrl,
            streamUrl = "",
            stationId = "s-art"
        )
        val state = PlayerState(
            currentStation = station,
            currentTrack = track,
            isPlaying = true,
            isUserLoggedIn = true
        )
        manager.logoutAccount()
        manager.setStateForTesting { state }

        PianobarWidgetProvider.updateAllWidgets(context, state)

        val deadline = System.currentTimeMillis() + 5_000L
        while (
            (PianobarWidgetProvider.getCachedRawArtworkForTesting(artworkUrl) == null ||
                PianobarWidgetProvider.getLastRenderedArtworkStateForTesting() != (artworkUrl to true)) &&
            System.currentTimeMillis() < deadline
        ) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(30)
        }

        assertNotNull(
            "Widget should fetch artwork through Coil",
            PianobarWidgetProvider.getCachedRawArtworkForTesting(artworkUrl)
        )
        assertEquals(artworkUrl to true, PianobarWidgetProvider.getLastRenderedArtworkStateForTesting())
        assertNotNull(shadowWidgetManager.getViewFor(widgetId))

        manager.logoutAccount()
        manager.setStateForTesting { PlayerState() }
    }

    @Test
    fun widgetArtworkFetch_failureKeepsPlaceholderAndCachesNoArtwork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/missing.png") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        httpServer.start()
        server = httpServer
        val artworkUrl = "http://127.0.0.1:${httpServer.address.port}/missing.png"
        Shadows.shadowOf(AppWidgetManager.getInstance(context)).createWidget(
            PianobarWidgetProvider::class.java,
            R.layout.widget_pianobar
        )
        val manager = PianobarPlayerManager.getInstance()
        val station = Station(id = "s-art", name = "Art Radio", description = "", genre = "Electronic")
        val track = Track(
            id = "t-art",
            title = "Art Song",
            artist = "Art Artist",
            album = "Art Album",
            artworkUrl = artworkUrl,
            streamUrl = "",
            stationId = "s-art"
        )
        val state = PlayerState(
            currentStation = station,
            currentTrack = track,
            isPlaying = true,
            isUserLoggedIn = true
        )
        manager.logoutAccount()
        manager.setStateForTesting { state }

        PianobarWidgetProvider.updateAllWidgets(context, state)
        // Three failed attempts with 0ms, 450ms and 1350ms backoff.
        Thread.sleep(4_000L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertNull(PianobarWidgetProvider.getCachedRawArtworkForTesting(artworkUrl))
        assertEquals("" to false, PianobarWidgetProvider.getLastRenderedArtworkStateForTesting())

        manager.logoutAccount()
        manager.setStateForTesting { PlayerState() }
    }

    @Test
    fun providerLifecycleAndUpdateIfStateChanged_renderWidget() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowWidgetManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = shadowWidgetManager.createWidget(
            PianobarWidgetProvider::class.java,
            R.layout.widget_pianobar
        )
        val manager = PianobarPlayerManager.getInstance()
        manager.logoutAccount()
        manager.setStateForTesting { PlayerState(isPlaying = false, isUserLoggedIn = false) }

        val provider = PianobarWidgetProvider()
        provider.onReceive(context, Intent())
        provider.onReceive(context, Intent("com.example.UNKNOWN"))
        provider.onEnabled(context)
        provider.onUpdate(context, AppWidgetManager.getInstance(context), intArrayOf(widgetId))
        provider.onAppWidgetOptionsChanged(
            context,
            AppWidgetManager.getInstance(context),
            widgetId,
            Bundle.EMPTY
        )
        val idleState = manager.state.value
        PianobarWidgetProvider.updateIfStateChanged(context, idleState)
        PianobarWidgetProvider.updateIfStateChanged(context, idleState)

        provider.onReceive(context, Intent(PianobarPlaybackService.ACTION_STOP))
        assertNotNull(shadowWidgetManager.getViewFor(widgetId))

        manager.logoutAccount()
        manager.setStateForTesting { PlayerState() }
    }
}
