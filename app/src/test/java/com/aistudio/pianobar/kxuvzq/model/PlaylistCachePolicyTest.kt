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
    fun freshTrackWithoutExpiryParam_isNotExpired() {
        val fetchedAt = 1_700_000_000_000L
        val now = fetchedAt + (10L * 60L * 1000L) // 10 minutes old
        val track = track("https://audio.example/track.aac", fetchedAtMs = fetchedAt)

        assertFalse(PlaylistCachePolicy.isTrackExpired(track, nowMs = now))
    }

    @Test
    fun trackOlderThanMaxAge_isExpired() {
        val fetchedAt = 1_700_000_000_000L
        val now = fetchedAt + PlaylistCachePolicy.PLAYLIST_MAX_AGE_MS
        val track = track("https://audio.example/track.aac", fetchedAtMs = fetchedAt)

        assertTrue(PlaylistCachePolicy.isTrackExpired(track, nowMs = now))
    }

    @Test
    fun trackWithSecondsExpirationParams_respects30sSafetyMargin() {
        val nowSec = 1_700_000_000L
        val nowMs = nowSec * 1000L
        val fetchedAt = nowMs - 60_000L

        // Expires in 60s -> outside 30s safety margin -> still valid
        val validE = track(
            "https://audio.example/stream?e=${nowSec + 60}&token=abc",
            fetchedAtMs = fetchedAt
        )
        assertFalse(PlaylistCachePolicy.isTrackExpired(validE, nowMs = nowMs))

        // Expires in 25s -> inside 30s safety margin -> treated as expired
        val expiringSoonExp = track(
            "https://audio.example/stream?foo=1&exp=${nowSec + 25}",
            fetchedAtMs = fetchedAt
        )
        assertTrue(PlaylistCachePolicy.isTrackExpired(expiringSoonExp, nowMs = nowMs))

        // Already expired using EXPIRES (case-insensitive)
        val alreadyExpired = track(
            "https://audio.example/stream?EXPIRES=${nowSec - 5}",
            fetchedAtMs = fetchedAt
        )
        assertTrue(PlaylistCachePolicy.isTrackExpired(alreadyExpired, nowMs = nowMs))
    }

    @Test
    fun queueIsExpiredWhenAnyTrackIsExpired() {
        val nowMs = 1_700_000_000_000L
        val fresh = track("https://audio.example/fresh.aac", nowMs)
        val stale = track("https://audio.example/stale.aac", nowMs - PlaylistCachePolicy.PLAYLIST_MAX_AGE_MS - 1L)

        assertFalse(PlaylistCachePolicy.isQueueExpired(listOf(fresh), nowMs))
        assertFalse(PlaylistCachePolicy.isQueueExpired(emptyList(), nowMs))
        assertTrue(PlaylistCachePolicy.isQueueExpired(listOf(fresh, stale), nowMs))
    }
}
