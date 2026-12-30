package com.aistudio.pianobar.kxuvzq.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
class SlopTerminalLabelTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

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
    fun slopTheme_toggleButtonShowsMaterialNotTerminal() {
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
                themeId = "ai-slop"
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme(themeId = "ai-slop") {
                PianobarScreen(playerManager = manager)
            }
        }
        composeTestRule.waitForIdle()

        // When AI Slop theme is active, the toggle button should show "Material"
        // (the mode_toggle_material string "M3 UI") not "Terminal" to prevent
        // the label from pushing the gear icon out of view
        composeTestRule.onNodeWithTag("toggle_cli_mode_btn").assertExists()
        composeTestRule.onNodeWithText("M3 UI").assertExists()
    }
}
