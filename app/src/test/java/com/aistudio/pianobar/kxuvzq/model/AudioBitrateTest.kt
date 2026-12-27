package com.aistudio.pianobar.kxuvzq.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioBitrateTest {
    @Test
    fun defaultAndFormattedBitrateUseOneFormat() {
        val track = Track(
            id = "t-1",
            title = "Song",
            artist = "Artist",
            album = "Album",
            artworkUrl = "",
            streamUrl = "",
            stationId = "s-1"
        )

        assertEquals("AAC 192 kbps", track.audioBitrate)
        assertEquals("AAC+ 64 kbps", formatAudioBitrate("aacplus", "64"))
        assertEquals("MP3 128 kbps", formatAudioBitrate("mp3", "128"))
    }
}
