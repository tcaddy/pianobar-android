package com.aistudio.pianobar.kxuvzq.ui

import android.Manifest
import android.os.Looper
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.LogType
import com.aistudio.pianobar.kxuvzq.model.PianobarLog
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.components.CliTerminalView
import com.aistudio.pianobar.kxuvzq.ui.components.HistorySheet
import com.aistudio.pianobar.kxuvzq.ui.components.LoginDialog
import com.aistudio.pianobar.kxuvzq.ui.components.SettingsSheet
import com.aistudio.pianobar.kxuvzq.ui.components.StationSelectionSheet
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComponentsCoverageTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val manager: PianobarPlayerManager
        get() = PianobarPlayerManager.getInstance()

    private fun sampleStation(
        id: String = "s-1",
        name: String = "Jazz Radio",
        quickMix: Boolean = false,
        custom: Boolean = false
    ) = Station(
        id = id,
        name = name,
        description = "Smooth jazz",
        genre = "Jazz",
        isQuickMix = quickMix,
        isCustom = custom
    )

    private fun sampleTrack(id: String = "t-1", title: String = "Song $id") = Track(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        artworkUrl = "",
        durationMs = 185_000L,
        streamUrl = "https://audio.example.com/$id.aac",
        stationId = "s-1",
        audioBitrate = "AAC 192 kbps"
    )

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
    fun loginDialog_showsErrorAndLoadingStatesAndSubmitsCredentials() {
        val loading = mutableStateOf(false)
        val error = mutableStateOf<String?>("Invalid credentials")
        var login: Pair<String, String>? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                LoginDialog(
                    isLoading = loading.value,
                    errorMessage = error.value,
                    onLogin = { user, pass -> login = user to pass }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("login_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Invalid credentials").assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_submit_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("login_email_input").performTextInput("listener@example.com")
        composeTestRule.onNodeWithTag("login_password_input").performTextInput("secret")
        composeTestRule.onNodeWithContentDescription("Show password").performClick()
        composeTestRule.onNodeWithContentDescription("Hide password").performClick()
        composeTestRule.onNodeWithTag("login_submit_button").assertIsEnabled().performClick()

        assertEquals("listener@example.com" to "secret", login)

        composeTestRule.runOnUiThread {
            loading.value = true
            error.value = null
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Connecting to Tuner…").assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_submit_button").assertIsNotEnabled()
    }

    @Test
    fun loginDialog_textComesFromStringResources() {
        val context = RuntimeEnvironment.getApplication()

        composeTestRule.setContent {
            MyApplicationTheme {
                LoginDialog(isLoading = false, errorMessage = null, onLogin = { _, _ -> })
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(context.getString(R.string.login_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(context.getString(R.string.login_subtitle)).assertIsDisplayed()
        composeTestRule.onNodeWithText(context.getString(R.string.login_email_label)).assertIsDisplayed()
        composeTestRule.onNodeWithText(context.getString(R.string.login_password_label)).assertIsDisplayed()
        composeTestRule.onNodeWithText(context.getString(R.string.login_submit)).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.login_password_show)).assertIsDisplayed()
    }

    @Test
    fun cliTerminalView_rendersStatesLogsAndExecutesCommands() {
        val logs = LogType.values().mapIndexed { index, type ->
            PianobarLog(
                timestampMs = 1_700_000_000_000L + index * 1000L,
                prefix = "[x]",
                message = "message $type",
                type = type
            )
        }
        val state = mutableStateOf(
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = sampleTrack(),
                lovedTrackIds = setOf("t-1"),
                isPlaying = true,
                durationMs = 185_000L,
                isCliMode = true
            )
        )
        val positionMs = mutableStateOf(65_000L)
        val commands = mutableListOf<String>()

        composeTestRule.setContent {
            MyApplicationTheme {
                CliTerminalView(
                    state = state.value,
                    logs = logs,
                    currentPositionMs = positionMs.value,
                    onExecuteCommand = { commands.add(it) }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("|>  Station \"Jazz Radio\" (s-1)").assertIsDisplayed()
        composeTestRule.onNodeWithText("|>  \"Song t-1\" by \"Artist t-1\" on \"Album t-1\" <3").assertIsDisplayed()
        composeTestRule.onNodeWithText("#   -02:00/03:05  [PLAYING]").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cli_btn_p").performScrollTo().performClick()
        assertEquals(listOf("p"), commands)

        composeTestRule.onNodeWithTag("cli_command_input").performTextInput("next")
        composeTestRule.onNodeWithTag("cli_submit_button").performClick()
        assertEquals(listOf("p", "next"), commands)

        // Blank command must be ignored.
        composeTestRule.onNodeWithTag("cli_submit_button").performClick()
        assertEquals(listOf("p", "next"), commands)

        composeTestRule.runOnUiThread {
            positionMs.value = 0L
            state.value = PlayerState(isBuffering = true, isCliMode = true)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("|>  No Station").assertIsDisplayed()
        composeTestRule.onNodeWithText("#   -03:00/03:00  [BUFFER]").assertIsDisplayed()

        composeTestRule.runOnUiThread {
            state.value = PlayerState(isPlaying = false, isBuffering = false, isCliMode = true)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("#   -03:00/03:00  [PAUSED]").assertIsDisplayed()
    }

    @Test
    fun historySheet_rendersEmptyThenTrackHistoryAndHandlesActions() {
        val history = mutableStateOf(emptyList<Track>())
        val dismissed = mutableListOf<Unit>()
        val played = mutableListOf<Track>()
        val toggled = mutableListOf<Track>()

        composeTestRule.setContent {
            MyApplicationTheme {
                HistorySheet(
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    history = history.value,
                    lovedTrackIds = setOf("t-1"),
                    bannedTrackIds = setOf("t-2"),
                    onDismiss = { dismissed.add(Unit) },
                    onPlayTrack = { played.add(it) },
                    onToggleLove = { toggled.add(it) }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("No history yet").assertIsDisplayed()

        composeTestRule.runOnUiThread {
            history.value = listOf(sampleTrack("t-1", "First Song"), sampleTrack("t-2", "Second Song"))
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("First Song").assertIsDisplayed()
        composeTestRule.onNodeWithText("Second Song").assertIsDisplayed()
        composeTestRule.onAllNodesWithContentDescription("Love")[0].performClick()
        assertEquals(listOf("t-1"), toggled.map { it.id })

        composeTestRule.onNodeWithTag("history_item_t-1").performClick()
        assertEquals(listOf("t-1"), played.map { it.id })
        assertEquals(1, dismissed.size)
    }

    @Test
    fun stationSelectionSheet_filtersCreatesImportsAndHandlesStationActions() {
        val stations = listOf(
            sampleStation("s-1", "Jazz Radio"),
            sampleStation("s-2", "QuickMix", quickMix = true),
            sampleStation("s-3", "My Custom", custom = true)
        )
        val selected = mutableListOf<Station>()
        val created = mutableListOf<Pair<String, String>>()
        val deleted = mutableListOf<String>()
        val quickMixToggled = mutableListOf<String>()
        val dismissed = mutableListOf<Unit>()

        composeTestRule.setContent {
            MyApplicationTheme {
                StationSelectionSheet(
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    stations = stations,
                    currentStationId = "s-2",
                    isPlaying = true,
                    onDismiss = { dismissed.add(Unit) },
                    onSelectStation = { selected.add(it) },
                    onCreateStation = { name, seed -> created.add(name to seed) },
                    onDeleteStation = { deleted.add(it) },
                    onToggleQuickMix = { quickMixToggled.add(it) }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Jazz Radio").assertIsDisplayed()
        composeTestRule.onNodeWithTag("station_card_s-1").performClick()
        assertEquals(listOf("s-1"), selected.map { it.id })
        assertEquals(1, dismissed.size)

        composeTestRule.onNodeWithTag("station_quickmix_s-1").performClick()
        assertEquals(listOf("s-1"), quickMixToggled)

        composeTestRule.onNodeWithContentDescription("Delete Station").performClick()
        assertEquals(listOf("s-3"), deleted)

        composeTestRule.onNodeWithTag("station_search_input").performTextInput("zzz")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("No stations match \"zzz\"").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Clear search").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Jazz Radio").assertIsDisplayed()

        composeTestRule.onNodeWithTag("add_station_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("station_seed_input").performTextInput("Miles Davis")
        composeTestRule.onNodeWithTag("create_station_submit")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertEquals(listOf("Miles Davis Radio" to "Miles Davis"), created)

        composeTestRule.onNodeWithText("Import")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Import Personal Stations").assertIsDisplayed()
        composeTestRule.onAllNodes(hasSetTextAction())[0].performTextInput("Daft Punk, Lo-Fi Beats Radio")
        composeTestRule.onNodeWithText("Add Stations to Tuner")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertEquals(
            listOf(
                "Daft Punk Radio" to "Daft Punk",
                "Lo-Fi Beats Radio" to "Lo-Fi Beats Radio"
            ),
            created.drop(1)
        )
    }

    @Test
    fun settingsSheet_rendersAccountStatesOptionsAndHandlesActions() {
        manager.setStateForTesting {
            PlayerState(
                isUserLoggedIn = false,
                themeId = "midnight",
                isHighQualityAudio = true
            )
        }
        var savedToast = 0
        var dismissed = 0

        composeTestRule.setContent {
            MyApplicationTheme {
                SettingsSheet(
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    onDismiss = { dismissed++ },
                    onShowSavedToast = { savedToast++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Not Signed In").assertIsDisplayed()
        composeTestRule.onNodeWithTag("save_settings_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertEquals(1, savedToast)
        assertEquals(1, dismissed)

        composeTestRule.onNodeWithTag("pandora_email_input")
            .performTextInput("listener@example.com")
        composeTestRule.onNodeWithTag("pandora_password_input")
            .performTextInput("secret")
        composeTestRule.onNodeWithTag("toggle_password_visibility_btn")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("toggle_password_visibility_btn")
            .performSemanticsAction(SemanticsActions.OnClick)

        composeTestRule.onNodeWithTag("theme_option_amber-crt")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertEquals("amber-crt", manager.state.value.themeId)

        composeTestRule.onNodeWithText("15m")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertTrue(manager.state.value.isSleepTimerActive)
        composeTestRule.onNodeWithText("Cancel")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertFalse(manager.state.value.isSleepTimerActive)

        composeTestRule.runOnUiThread {
            manager.setStateForTesting {
                it.copy(isUserLoggedIn = true, userEmail = "listener@example.com")
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pandora Account Active").assertIsDisplayed()
        composeTestRule.onNodeWithText("Logged in as: listener@example.com").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sign Out")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertFalse(manager.state.value.isUserLoggedIn)
        assertNull(manager.state.value.currentTrack)
    }

    @Test
    fun pianobarScreen_rendersModesAndOpensSheets() {
        val station = sampleStation()
        val track = sampleTrack()
        manager.setStateForTesting {
            PlayerState(
                currentStation = station,
                currentTrack = track,
                history = listOf(track),
                isPlaying = true,
                isUserLoggedIn = true,
                userEmail = "listener@example.com",
                themeId = "midnight"
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme(themeId = "midnight") {
                PianobarScreen(playerManager = manager)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("app_branding_header").assertIsDisplayed()
        composeTestRule.onNodeWithTag("play_pause_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("toggle_cli_mode_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cli_command_input").assertIsDisplayed()

        composeTestRule.onNodeWithTag("toggle_cli_mode_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("play_pause_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("open_history_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Song History").assertIsDisplayed()
        composeTestRule.onNodeWithTag("history_item_t-1").assertIsDisplayed()
    }

    @Test
    fun pianobarScreen_opensSettingsAndShowsLoginWhenLoggedOut() {
        manager.setStateForTesting {
            PlayerState(
                currentStation = sampleStation(),
                currentTrack = sampleTrack(),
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

        composeTestRule.onNodeWithTag("ai_slop_status_banner").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_settings_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Settings").assertIsDisplayed()
        composeTestRule.onNodeWithText("Appearance").performScrollTo().assertIsDisplayed()

        composeTestRule.runOnUiThread {
            manager.setStateForTesting {
                it.copy(isUserLoggedIn = false, userEmail = "", error = "Sign in required")
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("login_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sign in required").assertIsDisplayed()
    }

    @Test
    fun settingsSheet_showsAllowNotificationsWhenPermissionIsMissing() {
        composeTestRule.setContent {
            MyApplicationTheme {
                SettingsSheet(
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    onDismiss = {},
                    onShowSavedToast = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Notifications").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Allow Notifications").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Notifications are on").assertDoesNotExist()
    }

        @Test
    fun settingsSheet_showsNotificationsOnWhenPermissionIsGranted() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        composeTestRule.setContent {
            MyApplicationTheme {
                SettingsSheet(
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    onDismiss = {},
                    onShowSavedToast = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Notifications").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Notifications are on").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Allow Notifications").assertDoesNotExist()
    }

    @Test
    fun add_station_button_showsAddIcon() {
        val stations = listOf(sampleStation())
        var created = mutableListOf<Pair<String, String>>()
        composeTestRule.setContent {
            MyApplicationTheme {
                StationSelectionSheet(
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    stations = stations,
                    currentStationId = null,
                    isPlaying = false,
                    onDismiss = {},
                    onSelectStation = {},
                    onCreateStation = { _, _ -> },
                    onDeleteStation = {},
                    onToggleQuickMix = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_station_button").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Create Station").assertIsDisplayed()
    }

}
