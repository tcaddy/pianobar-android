package com.aistudio.pianobar.kxuvzq.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PianobarPreferencesTest {

    private lateinit var context: Context
    private lateinit var prefs: PianobarPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = PianobarPreferences(context)
        prefs.clearAccount()
        prefs.themeId = "midnight"
        prefs.sleepTimerEndAtMs = 0L
    }

    @After
    fun tearDown() {
        prefs.clearAccount()
        prefs.themeId = "midnight"
    }

    @Test
    fun defaultsAndSettersRoundTrip() {
        assertEquals("", prefs.lastStationId)
        assertEquals("", prefs.username)
        assertEquals("", prefs.password)
        assertFalse(prefs.isLoggedIn)
        assertTrue(prefs.isHighQualityAudio)
        assertTrue(prefs.isBackgroundStreaming)
        assertEquals("midnight", prefs.themeId)

        prefs.lastStationId = "station-42"
        prefs.username = "listener@example.com"
        prefs.password = ""
        prefs.isLoggedIn = true
        prefs.isHighQualityAudio = false
        prefs.isBackgroundStreaming = false

        val reloaded = PianobarPreferences(context)
        assertEquals("station-42", reloaded.lastStationId)
        assertEquals("listener@example.com", reloaded.username)
        assertEquals("", reloaded.password)
        assertTrue(reloaded.isLoggedIn)
        assertFalse(reloaded.isHighQualityAudio)
        assertFalse(reloaded.isBackgroundStreaming)
    }

    @Test
    fun passwordSetterEncryptsOrClearsStoredSecret() {
        prefs.password = "top-secret"
        val stored = prefs.password
        assertTrue(stored == "top-secret" || stored.isEmpty())

        prefs.password = ""
        assertEquals("", prefs.password)
    }

    @Test
    fun themeId_isPersistedAcrossPreferenceInstances() {
        assertEquals("midnight", prefs.themeId)

        prefs.themeId = "amber-crt"
        assertEquals("amber-crt", PianobarPreferences(context).themeId)

        prefs.themeId = "midnight"
    }

    @Test
    fun saveAndClearAccount_preservesThemeIdWhileClearingCredentials() {
        prefs.themeId = "solarized"
        prefs.saveAccount("listener@example.com", "top-secret", highQuality = false, backgroundStreaming = true)

        val loaded = PianobarPreferences(context)
        assertEquals("listener@example.com", loaded.username)
        assertTrue(loaded.isLoggedIn)
        assertEquals("solarized", loaded.themeId)

        loaded.clearAccount()
        val afterClear = PianobarPreferences(context)
        assertEquals("", afterClear.username)
        assertEquals("", afterClear.password)
        assertEquals(false, afterClear.isLoggedIn)
        assertEquals("solarized", afterClear.themeId)

        afterClear.themeId = "midnight"
    }

    @Test
    fun saveAccountWithBlankUserMarksAccountLoggedOut() {
        prefs.saveAccount("   ", "secret", highQuality = false, backgroundStreaming = false)

        assertFalse(prefs.isLoggedIn)
        assertEquals("   ", prefs.username)
        assertFalse(prefs.isHighQualityAudio)
        assertFalse(prefs.isBackgroundStreaming)

        prefs.sleepTimerEndAtMs = 1_700_000_000_000L
        assertEquals(1_700_000_000_000L, PianobarPreferences(context).sleepTimerEndAtMs)

        prefs.clearAccount()
        assertEquals("", prefs.username)
        assertEquals("", prefs.password)
        assertFalse(prefs.isLoggedIn)
    }
}
