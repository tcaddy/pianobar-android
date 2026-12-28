package com.aistudio.pianobar.kxuvzq.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.ui.components.NowPlayingCard
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NowPlayingCardCoverageTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleTrack(
        id: String = "t-1",
        album: String = "Album",
        year: String = "2024",
        artworkUrl: String = ""
    ) = Track(
        id = id,
        title = "Song $id",
        artist = "Artist $id",
        album = album,
        artworkUrl = artworkUrl,
        streamUrl = "",
        stationId = "s-1",
        year = year
    )

    @Test
    fun nowPlayingCard_invokesAllActionsAndShowsActiveFeedbackStates() {
        var toggles = 0
        var skips = 0
        var loves = 0
        var bans = 0
        var bookmarks = 0
        var explains = 0
        var opens = 0
        var tires = 0
        var seeked: Long? = null
        val station = Station(id = "s-1", name = "Jazz Radio", description = "", genre = "Jazz")
        val track = sampleTrack()
        val state = PlayerState(
            currentStation = station,
            currentTrack = track,
            isPlaying = true,
            durationMs = 180_000L,
            lovedTrackIds = setOf(track.id),
            bannedTrackIds = setOf(track.id),
            bookmarkedTrackIds = setOf(track.id)
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = state,
                        currentPositionMs = 30_000L,
                        onTogglePlayPause = { toggles++ },
                        onSkipNext = { skips++ },
                        onLoveTrack = { loves++ },
                        onBanTrack = { bans++ },
                        onBookmarkTrack = { bookmarks++ },
                        onExplainTrack = { explains++ },
                        onSeek = { seeked = it },
                        onOpenStationSelect = { opens++ },
                        onTiredTrack = { tires++ }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("Love Song (+)").assertExists()
        composeTestRule.onNodeWithContentDescription("Ban Song (-)").assertExists()
        composeTestRule.onNodeWithText("Bookmarked").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("love_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("ban_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("play_pause_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("skip_next_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("tired_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("explain_song_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("bookmark_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("station_selector_chip")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("playback_progress_slider")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(0.5f) }
        composeTestRule.waitForIdle()

        assertEquals(1, toggles)
        assertEquals(1, skips)
        assertEquals(1, loves)
        assertEquals(1, bans)
        assertEquals(1, bookmarks)
        assertEquals(1, explains)
        assertEquals(1, opens)
        assertEquals(1, tires)
        assertNotNull("Slider seek callback must run on progress change finish", seeked)
    }

    @Test
    fun nowPlayingCard_rendersBufferingMissingTrackAndMetadataVariants() {
        val state = mutableStateOf(
            PlayerState(
                currentTrack = null,
                isPlaying = false,
                isBuffering = false,
                durationMs = 500L
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = state.value,
                        onTogglePlayPause = {},
                        onSkipNext = {},
                        onLoveTrack = {},
                        onBanTrack = {},
                        onBookmarkTrack = {},
                        onExplainTrack = {},
                        onSeek = {},
                        onOpenStationSelect = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Select a Station to Play").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pianobar").assertIsDisplayed()
        composeTestRule.onNodeWithText("Music Genome Stream").assertExists()
        composeTestRule.onNodeWithText("Select Station").assertExists()
        composeTestRule.onNodeWithText("• Pianobar").assertExists()
        composeTestRule.onNodeWithText("00:01").assertExists()
        composeTestRule.onNodeWithTag("explain_song_button").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithTag("bookmark_button").performScrollTo().assertIsNotEnabled()

        composeTestRule.runOnUiThread {
            state.value = PlayerState(currentTrack = null, isBuffering = true)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Loading Track...").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retrieving metadata from Pandora...").assertIsDisplayed()

        composeTestRule.runOnUiThread {
            state.value = PlayerState(
                currentStation = Station(id = "s-1", name = "Jazz Radio", description = "", genre = "Jazz"),
                currentTrack = sampleTrack(album = "", year = "2020"),
                isPlaying = false
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("2020").assertExists()
        composeTestRule.onNodeWithContentDescription("Play (p)").assertExists()
        composeTestRule.onNodeWithContentDescription("Generic Music Note").assertExists()

        composeTestRule.runOnUiThread {
            state.value = state.value.copy(
                currentTrack = sampleTrack(album = "Album Only", year = "")
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Album Only").assertExists()

        composeTestRule.runOnUiThread {
            state.value = state.value.copy(
                currentTrack = sampleTrack(album = "", year = "")
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Jazz").assertExists()

        composeTestRule.runOnUiThread {
            state.value = state.value.copy(
                currentTrack = sampleTrack(artworkUrl = "file:///missing-artwork.png")
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("album_artwork_image").assertExists()
    }
}
