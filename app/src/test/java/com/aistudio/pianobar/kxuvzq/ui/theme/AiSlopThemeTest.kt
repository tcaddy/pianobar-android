package com.aistudio.pianobar.kxuvzq.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.ui.components.NowPlayingCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiSlopThemeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun aiSlopTheme_rendersSlopBentoAndStatusBanner() {
        composeTestRule.setContent {
            MyApplicationTheme(themeId = "ai-slop") {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AiSlopStatusBanner(isPlaying = true, isBuffering = false)
                    NowPlayingCard(
                        state = PlayerState(isPlaying = true, themeId = "ai-slop"),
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
        composeTestRule.onNodeWithTag("ai_slop_status_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ai_slop_bento_strip").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun midnightTheme_doesNotRenderAiSlopChrome() {
        composeTestRule.setContent {
            MyApplicationTheme(themeId = "midnight") {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = PlayerState(isPlaying = true, themeId = "midnight"),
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
        composeTestRule.onNodeWithTag("ai_slop_bento_strip").assertDoesNotExist()
    }

    @Test
    fun nowPlayingCard_tiredAndBookmarkButtonsInvokeCallbacksWhenTrackPresent() {
        var tiredClicked = 0
        var bookmarkClicked = 0
        val track = Track(
            id = "t-99",
            title = "Nocturne",
            artist = "Chopin",
            album = "Nocturnes",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1"
        )
        composeTestRule.setContent {
            MyApplicationTheme(themeId = "midnight") {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = PlayerState(currentTrack = track, isPlaying = true, themeId = "midnight"),
                        onTogglePlayPause = {},
                        onSkipNext = {},
                        onLoveTrack = {},
                        onBanTrack = {},
                        onBookmarkTrack = { bookmarkClicked++ },
                        onExplainTrack = {},
                        onSeek = {},
                        onOpenStationSelect = {},
                        onTiredTrack = { tiredClicked++ }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tired_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.onNodeWithTag("bookmark_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, tiredClicked)
        assertEquals(1, bookmarkClicked)
    }

    @Test
    fun nowPlayingCard_tiredAndBookmarkButtonsDisabledWithoutTrack() {
        composeTestRule.setContent {
            MyApplicationTheme(themeId = "midnight") {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = PlayerState(currentTrack = null, isPlaying = false, themeId = "midnight"),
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
        composeTestRule.onNodeWithTag("tired_button")
            .performScrollTo()
            .assertIsNotEnabled()
        composeTestRule.onNodeWithTag("bookmark_button")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun nowPlayingCard_tiredSharesTransportRowAndBookmarkSitsBelowExplainWithBookmarkedLabel() {
        val track = Track(
            id = "t-layout",
            title = "Blue in Green",
            artist = "Miles Davis",
            album = "Kind of Blue",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1"
        )
        composeTestRule.setContent {
            MyApplicationTheme(themeId = "midnight") {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = PlayerState(
                            currentTrack = track,
                            isPlaying = true,
                            bookmarkedTrackIds = setOf("t-layout"),
                            themeId = "midnight"
                        ),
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

        val skipBounds = composeTestRule.onNodeWithTag("skip_next_button").performScrollTo().fetchSemanticsNode().boundsInRoot
        val tiredBounds = composeTestRule.onNodeWithTag("tired_button").fetchSemanticsNode().boundsInRoot
        val skipCenterY = (skipBounds.top + skipBounds.bottom) / 2f
        val tiredCenterY = (tiredBounds.top + tiredBounds.bottom) / 2f
        assertTrue(
            "tired_button must align horizontally in the transport row",
            kotlin.math.abs(skipCenterY - tiredCenterY) < 40f
        )

        composeTestRule.onNodeWithTag("bookmark_button").performScrollTo().assertIsDisplayed()
        val explainBounds = composeTestRule.onNodeWithTag("explain_song_button").fetchSemanticsNode().boundsInRoot
        val bookmarkBounds = composeTestRule.onNodeWithTag("bookmark_button").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "bookmark_button must sit full-width below explain_song_button",
            bookmarkBounds.top >= explainBounds.bottom &&
                kotlin.math.abs(bookmarkBounds.width - explainBounds.width) < 2f
        )
        composeTestRule.onNodeWithTag("bookmark_button")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("bookmark_button").fetchSemanticsNode().let { node ->
            val texts = node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            assertTrue(
                "Bookmarked track should show 'Bookmarked' label",
                texts.any { it.text == "Bookmarked" }
            )
        }
    }

    @Test
    fun allSeriousThemes_renderNowPlayingCardWithoutAiSlopChrome() {
        val seriousThemes = listOf("midnight", "amber-crt", "ice", "solarized", "newsprint")
        val themeState = androidx.compose.runtime.mutableStateOf(seriousThemes.first())
        val track = Track(
            id = "t-theme",
            title = "Aria",
            artist = "Bach",
            album = "Goldberg",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1"
        )
        composeTestRule.setContent {
            MyApplicationTheme(themeId = themeState.value) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NowPlayingCard(
                        state = PlayerState(currentTrack = track, isPlaying = false, themeId = themeState.value),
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

        seriousThemes.forEach { themeId ->
            composeTestRule.runOnUiThread { themeState.value = themeId }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("ai_slop_bento_strip").assertDoesNotExist()
            composeTestRule.onNodeWithTag("play_pause_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("tired_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("bookmark_button").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun aiSlopStatusBanner_rendersBufferingAndIdleStates() {
        composeTestRule.setContent {
            MyApplicationTheme(themeId = "ai-slop") {
                Column {
                    AiSlopStatusBanner(isPlaying = false, isBuffering = true)
                    AiSlopStatusBanner(isPlaying = false, isBuffering = false)
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("QUANTUM GENOME SYNCING...").assertIsDisplayed()
        composeTestRule.onNodeWithText("NEURAL STANDBY · READY TO SHIP").assertIsDisplayed()
    }
}
