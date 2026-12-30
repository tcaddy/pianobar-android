package com.aistudio.pianobar.kxuvzq.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.components.NowPlayingCard
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvRemoteSupportTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val manager: PianobarPlayerManager
        get() = PianobarPlayerManager.getInstance()

    private fun sampleStation() = Station(
        id = "s-1",
        name = "Jazz Radio",
        description = "Smooth jazz",
        genre = "Jazz"
    )

    private fun sampleTrack() = Track(
        id = "t-1",
        title = "Blue in Green",
        artist = "Miles Davis",
        album = "Kind of Blue",
        artworkUrl = "https://example.com/art.jpg",
        durationMs = 180_000L,
        streamUrl = "https://audio.example.com/t-1.aac",
        stationId = "s-1",
        year = "1959"
    )

    @Before
    fun setUp() {
        manager.cancelSleepTimer(notify = false)
        manager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = sampleTrack(),
                isPlaying = true,

                durationMs = 180_000L,
                isUserLoggedIn = true,
                userEmail = "listener@example.com",
                themeId = "midnight"
            )
        }
    }

    @After
    fun tearDown() {
        manager.cancelSleepTimer(notify = false)
        manager.logoutAccount()
        manager.setTheme("midnight")
        manager.setStateForTesting { PlayerState() }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    @Config(qualifiers = "normal")
    fun isTelevisionDevice_returnsFalseOnPhoneUiMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(isTelevisionDevice(context))
    }

    @Test
    @Config(qualifiers = "television")
    fun isTelevisionDevice_returnsTrueOnTelevisionUiMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(isTelevisionDevice(context))
    }

    @Test
    fun handleRemoteKeyEvent_dispatchesMediaKeysAndIgnoresKeyUp() {
        var toggleCount = 0
        var nextCount = 0
        val seekTargets = mutableListOf<Long>()

        fun send(code: Int, action: Int = AndroidKeyEvent.ACTION_DOWN, isPlaying: Boolean = true, pos: Long = 30_000L): Boolean =
            handleRemoteKeyEvent(
                keyEvent = KeyEvent(AndroidKeyEvent(action, code)),
                isPlaying = isPlaying,
                currentPositionMs = pos,
                durationMs = 180_000L,
                onTogglePlayPause = { toggleCount++ },
                onSkipNext = { nextCount++ },
                onSeek = { seekTargets.add(it) }
            )

        assertFalse(send(AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, action = AndroidKeyEvent.ACTION_UP))
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(1, toggleCount)

        // Play when already playing is a no-op (still consumed); play when paused toggles.
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_PLAY, isPlaying = true))
        assertEquals(1, toggleCount)
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_PLAY, isPlaying = false))
        assertEquals(2, toggleCount)

        // Pause when already paused is a no-op (still consumed); pause when playing toggles.
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_PAUSE, isPlaying = false))
        assertEquals(2, toggleCount)
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_PAUSE, isPlaying = true))
        assertEquals(3, toggleCount)

        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_NEXT))
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_SKIP_FORWARD))
        assertEquals(2, nextCount)

        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD, pos = 175_000L))
        assertTrue(send(AndroidKeyEvent.KEYCODE_MEDIA_REWIND, pos = 5_000L))
        assertEquals(listOf(180_000L, 0L), seekTargets)

        assertFalse(send(AndroidKeyEvent.KEYCODE_A))
    }

    @Test
    fun handleSliderDpadKeyEvent_stepsByTenSecondsAndClamps() {
        val seekTargets = mutableListOf<Long>()

        val rightConsumed = handleSliderDpadKeyEvent(
            keyEvent = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)),
            currentPositionMs = 20_000L,
            durationMs = 180_000L,
            onSeek = { seekTargets.add(it) }
        )
        val leftConsumed = handleSliderDpadKeyEvent(
            keyEvent = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_LEFT)),
            currentPositionMs = 20_000L,
            durationMs = 180_000L,
            onSeek = { seekTargets.add(it) }
        )
        val upConsumed = handleSliderDpadKeyEvent(
            keyEvent = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_UP)),
            currentPositionMs = 20_000L,
            durationMs = 180_000L,
            onSeek = { seekTargets.add(it) }
        )
        val keyUpConsumed = handleSliderDpadKeyEvent(
            keyEvent = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)),
            currentPositionMs = 20_000L,
            durationMs = 180_000L,
            onSeek = { seekTargets.add(it) }
        )

        assertTrue(rightConsumed)
        assertTrue(leftConsumed)
        assertFalse(upConsumed)
        assertFalse(keyUpConsumed)
        assertEquals(listOf(30_000L, 10_000L), seekTargets)
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun pianobarScreen_onTvUsesSideBySideLayoutAndFocusesPlayPause() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalIsTv provides true) {
                MyApplicationTheme(themeId = "midnight") {
                    PianobarScreen(playerManager = manager)
                }
            }
        }
        composeTestRule.waitForIdle()

        val artworkBounds = composeTestRule.onNodeWithTag("album_artwork_image").getUnclippedBoundsInRoot()
        val playPauseNode = composeTestRule.onNodeWithTag("play_pause_button")
        val playBounds = playPauseNode.getUnclippedBoundsInRoot()
        val bookmarkBounds = composeTestRule.onNodeWithTag("bookmark_button").getUnclippedBoundsInRoot()

        assertTrue(
            "On TV landscape, Play/Pause ($playBounds) must sit to the right of artwork ($artworkBounds)",
            playBounds.left > artworkBounds.right
        )
        assertTrue(
            "On a 960x540 TV screen, Bookmark button ($bookmarkBounds) must fit vertically without scrolling",
            bookmarkBounds.bottom <= 540.dp
        )
        playPauseNode.assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun pianobarScreen_onPhoneKeepsStackedLayout() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalIsTv provides false) {
                MyApplicationTheme(themeId = "midnight") {
                    PianobarScreen(playerManager = manager)
                }
            }
        }
        composeTestRule.waitForIdle()

        val artworkBounds = composeTestRule.onNodeWithTag("album_artwork_image").getUnclippedBoundsInRoot()
        val playBounds = composeTestRule.onNodeWithTag("play_pause_button").getUnclippedBoundsInRoot()

        assertTrue(
            "On portrait phone, Play/Pause ($playBounds) must stay stacked below artwork ($artworkBounds)",
            playBounds.top >= artworkBounds.bottom
        )
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun nowPlayingCard_onTvDpadRightOnSliderSeeksForwardTenSeconds() {
        val seekTargets = mutableListOf<Long>()
        val requester = FocusRequester()

        composeTestRule.setContent {
            CompositionLocalProvider(LocalIsTv provides true) {
                MyApplicationTheme(themeId = "midnight") {
                    Box(modifier = Modifier.size(960.dp, 540.dp)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            NowPlayingCard(
                                state = manager.state.value,
                                currentPositionMs = 40_000L,
                                onTogglePlayPause = {},
                                onSkipNext = {},
                                onLoveTrack = {},
                                onBanTrack = {},
                                onBookmarkTrack = {},
                                onExplainTrack = {},
                                onSeek = { seekTargets.add(it) },
                                onOpenStationSelect = {},
                                playPauseFocusRequester = requester
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("playback_progress_slider")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("playback_progress_slider")
            .performKeyPress(KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)))
        composeTestRule.waitForIdle()

        assertEquals(listOf(50_000L), seekTargets)
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun pianobarScreen_onTvMediaPlayPauseKeyTogglesPlayback() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalIsTv provides true) {
                MyApplicationTheme(themeId = "midnight") {
                    PianobarScreen(playerManager = manager)
                }
            }
        }
        composeTestRule.waitForIdle()
        assertTrue(manager.state.value.isPlaying)

        composeTestRule.onRoot()
            .performKeyPress(KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
        composeTestRule.waitForIdle()

        assertFalse("MEDIA_PLAY_PAUSE remote button should pause active playback", manager.state.value.isPlaying)
    }
}
