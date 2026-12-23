package com.aistudio.pianobar.kxuvzq.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.aistudio.pianobar.kxuvzq.cast.CastPermissions
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChromecastUiTest {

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

    private fun setLoggedInContent() {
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
    }

    @Test
    fun pianobarScreen_exposesCastButton() {
        setLoggedInContent()

        composeTestRule.onNodeWithTag("cast_button").assertExists()
    }

    @Test
    fun pianobarScreen_doesNotRequestCastPermissionOnOpen() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(*CastPermissions.required())

        setLoggedInContent()

        assertNull(
            "Cast permission must not be requested until the cast button is pressed",
            Shadows.shadowOf(composeTestRule.activity).lastRequestedPermission
        )
    }

    @Test
    fun castButton_withoutPermission_requestsItOnPress() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(*CastPermissions.required())
        setLoggedInContent()

        composeTestRule.onNodeWithTag("cast_button").performClick()
        composeTestRule.waitForIdle()

        val requested = Shadows.shadowOf(composeTestRule.activity)
            .lastRequestedPermission?.requestedPermissions?.toList().orEmpty()
        assertEquals(CastPermissions.required().toList(), requested)
    }

    @Test
    fun castButton_withPermission_doesNotRequestIt() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(*CastPermissions.required())
        setLoggedInContent()

        // The test host is a ComponentActivity, so MediaRouteButton.showDialog() throws because it needs a
        // FragmentActivity (the app uses AppCompatActivity). Reaching that error proves the click passed the gate.
        val error = runCatching {
            composeTestRule.onNodeWithTag("cast_button").performClick()
            composeTestRule.waitForIdle()
        }.exceptionOrNull()
        assertTrue(
            "Unexpected error: $error",
            error == null || (error is IllegalStateException &&
                error.message == "The activity must be a subclass of FragmentActivity")
        )
        assertNull(Shadows.shadowOf(composeTestRule.activity).lastRequestedPermission)
    }
}
