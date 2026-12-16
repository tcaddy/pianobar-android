package com.aistudio.pianobar.kxuvzq.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCachePolicyTest {

    private fun track(url: String, fetchedAtMs: Long = 1_700_000_000_000L) = Track(
        id = "t-1",
        title = "Song",
        artist = "Artist",
        album = "Album",
        artworkUrl = "",
        streamUrl = url,
        stationId = "s-1",
        fetchedAtMs = fetchedAtMs
    )

    @Test
    fun millisecondExpiryAndBlankQueryAreHandled() {
        val nowMs = 1_700_000_000_000L

        assertFalse(
            PlaylistCachePolicy.isTrackExpired(
                track("https://audio.example/track.aac?expires=${nowMs + 60_000L}", nowMs),
                nowMs
            )
        )
        assertTrue(
            PlaylistCachePolicy.isTrackExpired(
                track("https://audio.example/track.aac?expires=${nowMs + 5_000L}", nowMs),
                nowMs
            )
        )
        assertFalse(
            PlaylistCachePolicy.isTrackExpired(
                track("https://audio.example/track.aac?", nowMs),
                nowMs
            )
        )
        assertFalse(
            PlaylistCachePolicy.isTrackExpired(
                track("https://audio.example/track.aac", nowMs),
                nowMs
            )
        )
    }

    @Test
    fun queueIsExpiredWhenAnyTrackIsExpired() {
        val nowMs = 1_700_000_000_000L
        val fresh = track("https://audio.example/fresh.aac", nowMs)
        val stale = track("https://audio.example/stale.aac", nowMs - PlaylistCachePolicy.PLAYLIST_MAX_AGE_MS - 1L)

        assertFalse(PlaylistCachePolicy.isQueueExpired(listOf(fresh), nowMs))
        assertTrue(PlaylistCachePolicy.isQueueExpired(listOf(fresh, stale), nowMs))
    }
}
