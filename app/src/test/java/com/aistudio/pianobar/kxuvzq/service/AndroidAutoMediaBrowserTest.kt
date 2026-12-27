package com.aistudio.pianobar.kxuvzq.service

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import com.aistudio.pianobar.kxuvzq.MainActivity
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.data.PianobarPreferences
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidAutoMediaBrowserTest {

    private lateinit var app: Application
    private lateinit var playerManager: PianobarPlayerManager
    private var controller: ServiceController<PianobarPlaybackService>? = null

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

    @Test
    fun manifest_exposesMediaBrowserServiceAndAutomotiveMediaDescriptor() {
        val resolved = app.packageManager.queryIntentServices(
            Intent("android.media.browse.MediaBrowserService").setPackage(app.packageName),
            0
        )
        assertTrue(
            "Service must declare android.media.browse.MediaBrowserService so Android Auto can bind",
            resolved.any {
                it.serviceInfo.name == PianobarPlaybackService::class.java.name &&
                    it.serviceInfo.exported
            }
        )

        val appMetaData = app.packageManager.getApplicationInfo(
            app.packageName,
            PackageManager.GET_META_DATA
        ).metaData
        val carResourceId = appMetaData?.getInt("com.google.android.gms.car.application") ?: 0
        assertTrue("Application must declare the Android Auto automotive_app_desc meta-data", carResourceId != 0)
        assertEquals(
            "Android Auto descriptor must be @xml/automotive_app_desc",
            R.xml.automotive_app_desc,
            carResourceId
        )

        val parser = app.resources.getXml(carResourceId)
        var usesMedia = false
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "uses") {
                if (parser.getAttributeValue(null, "name") == "media") usesMedia = true
            }
        }
        assertTrue("Android Auto descriptor must declare <uses name=\"media\"/>", usesMedia)
    }

    @Test
    fun mediaBrowser_exposesRootAndStationsWithActiveSessionToken() {
        playerManager.setStateForTesting { it.copy(isUserLoggedIn = true) }
        val station = Station(id = "st-road", name = "Road Trip", description = "", genre = "Rock")
        playerManager.setStationsForTesting(listOf(station))

        val service = startService()
        assertNotNull("MediaBrowserService must publish its session token", service.sessionToken)

        val root = service.onGetRoot("com.google.android.projection.gearhead", 0, null)
        assertNotNull("Android Auto requires a non-null browser root", root)
        assertEquals(PianobarPlaybackService.BROWSER_ROOT_ID, root!!.rootId)

        val ownRoot = service.onGetRoot(app.packageName, 0, null)
        assertNotNull("The app itself must be allowed to browse", ownRoot)

        val strangerRoot = service.onGetRoot("com.example.other", 0, null)
        assertNull("Unknown apps must not get a browser root", strangerRoot)

        val result = service.browserChildren(PianobarPlaybackService.BROWSER_ROOT_ID)
        assertEquals(1, result.size)
        assertEquals(station.id, result[0].mediaId)
        assertEquals("Road Trip", result[0].description.title)
        assertTrue(
            result[0].flags and android.media.browse.MediaBrowser.MediaItem.FLAG_PLAYABLE != 0
        )
        assertTrue(service.browserChildren("unknown-parent").isEmpty())
    }

    @Test
    fun mediaBrowser_showsSignInHintWhenLoggedOut() {
        val service = startService()
        val result = service.browserChildren(PianobarPlaybackService.BROWSER_ROOT_ID)
        assertEquals(1, result.size)
        assertEquals(PianobarPlaybackService.SIGN_IN_HINT_ID, result[0].mediaId)
        assertEquals(app.getString(R.string.login_title), result[0].description.title)
        assertEquals(app.getString(R.string.auto_sign_in_subtitle), result[0].description.subtitle)
        assertTrue(
            "Sign-in hint must be a root child that Android Auto can show",
            result[0].flags and android.media.browse.MediaBrowser.MediaItem.FLAG_PLAYABLE != 0
        )
    }

    @Test
    fun mediaBrowser_hidesSignInHintWhenLoggedIn() {
        playerManager.setStateForTesting { it.copy(isUserLoggedIn = true) }
        val service = startService()
        assertTrue(service.browserChildren(PianobarPlaybackService.BROWSER_ROOT_ID).isEmpty())
    }

    @Test
    fun mediaBrowser_playFromMediaIdSignInHintOpensMainActivity() {
        val service = startService()
        mediaSessionCallback(service).onPlayFromMediaId(PianobarPlaybackService.SIGN_IN_HINT_ID, null)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val started = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Tapping the sign-in hint must open the app", started)
        assertEquals(MainActivity::class.java.name, started.component?.className)
    }

    @Test
    fun mediaBrowser_searchStationsMatchesNameAndGenre() {
        val stations = listOf(
            Station(id = "a", name = "Road Trip", description = "", genre = "Rock"),
            Station(id = "b", name = "Jazz Club", description = "", genre = "Jazz")
        )
        val service = startService()

        val genreMatches = service.searchStations("jazz", stations)
        assertEquals(1, genreMatches.size)
        assertEquals("Jazz Club", genreMatches.single().name)

        val nameMatches = service.searchStations("road", stations)
        assertEquals(1, nameMatches.size)
        assertEquals("Road Trip", nameMatches.single().name)

        assertTrue(service.searchStations("blues", stations).isEmpty())
    }

    @Test
    fun mediaBrowser_playFromSearchSelectsMatchingStation() {
        val station = Station(id = "st-road", name = "Road Trip", description = "", genre = "Rock")
        playerManager.setStationsForTesting(listOf(station))
        val other = Station(id = "other", name = "Other", description = "", genre = "Jazz")
        playerManager.setStateForTesting { it.copy(currentStation = other) }

        val service = startService()
        mediaSessionCallback(service).onPlayFromSearch("road", null)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(station.id, playerManager.state.value.currentStation?.id)
    }

    @Test
    fun mediaBrowser_playFromMediaIdSelectsRequestedStation() {
        val station = Station(id = "st-road", name = "Road Trip", description = "", genre = "Rock")
        playerManager.setStationsForTesting(listOf(station))
        val other = Station(id = "other", name = "Other", description = "", genre = "Jazz")
        playerManager.setStateForTesting { it.copy(currentStation = other) }

        val service = startService()
        mediaSessionCallback(service).onPlayFromMediaId(station.id, null)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(station.id, playerManager.state.value.currentStation?.id)
    }
}
