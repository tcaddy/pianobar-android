package com.aistudio.pianobar.kxuvzq.service

import android.app.Application
import android.content.Intent
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaButtonReceiverTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun manifest_exposesMediaButtonReceiverToTheSystem() {
        val resolved = app.packageManager.queryBroadcastReceivers(
            Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(app.packageName),
            0
        )
        assertTrue(
            "Manifest must export a receiver for android.intent.action.MEDIA_BUTTON",
            resolved.any {
                it.activityInfo.name == PianobarMediaButtonReceiver::class.java.name &&
                    it.activityInfo.exported
            }
        )
    }

    @Test
    fun mediaButton_startsPlaybackServiceWhenProcessWasKilled() {
        val receiver = PianobarMediaButtonReceiver()
        receiver.onReceive(
            app,
            Intent(app, PianobarMediaButtonReceiver::class.java)
                .setAction(Intent.ACTION_MEDIA_BUTTON)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        )

        val started = Shadows.shadowOf(app).nextStartedService
        assertEquals(PianobarPlaybackService::class.java.name, started?.component?.className)
        assertEquals(PianobarPlaybackService.ACTION_START, started?.action)
    }

    @Test
    fun mediaButton_ignoresKeyUpSoPlaybackStartsOnlyOnce() {
        val receiver = PianobarMediaButtonReceiver()
        receiver.onReceive(
            app,
            Intent(app, PianobarMediaButtonReceiver::class.java)
                .setAction(Intent.ACTION_MEDIA_BUTTON)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
        )

        assertNull(Shadows.shadowOf(app).nextStartedService)
    }
}
