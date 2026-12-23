package com.aistudio.pianobar.kxuvzq.cast

import com.aistudio.pianobar.kxuvzq.model.Track

/** Abstraction over the Cast SDK so playback routing can be tested without Play services. */
internal interface CastTransport {
    val isConnected: Boolean
    val deviceName: String?
    val isPlaying: Boolean
    val currentPositionMs: Long

    fun setListener(listener: Listener?)
    fun load(track: Track, positionMs: Long, playWhenReady: Boolean)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun stop()

    interface Listener {
        fun onCastConnected(deviceName: String?)
        fun onCastDisconnected()
        fun onRemoteTrackEnded()
    }
}
