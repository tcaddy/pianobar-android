package com.aistudio.pianobar.kxuvzq.ui

import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChromecastUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val manager: PianobarPlayerManager
        get() = PianobarPlayerManager.getInstance()

    @Before
    fun setUp() {
        manager.cancelSleepTimer(notify = false)
        manager.setStateForTesting { PlayerState() }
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
    fun pianobarScreen_exposesCastButton() {
        manager.setStateForTesting {
            PlayerState(
                currentStation = Station("s-1", "Jazz Radio", "Smooth jazz", "Jazz"),
                currentTrack = Track(
                    id = "t-1",
                    title = "Song t-1",
                    artist = "Artist t-1",
                    album = "Album t-1",
                    artworkUrl = "",
                    streamUrl = "https://audio.example.com/t-1.aac",
                    stationId = "s-1"
                ),
                isPlaying = true,
                isUserLoggedIn = true,
                themeId = "midnight"
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme(themeId = "midnight") {
                PianobarScreen(playerManager = manager)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("cast_button").assertExists()
    }
}
