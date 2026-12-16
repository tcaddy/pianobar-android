package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.PowerManager
import androidx.core.net.toUri

/**
 * Abstraction over Android [MediaPlayer] so playback lifecycle, buffering timeouts,
 * and stall recovery can be exercised deterministically in unit tests.
 */
internal interface PlaybackEngine {
    val isPlaying: Boolean
    val currentPositionMs: Long
    val durationMs: Long

    fun setDataSourceAndPrepare(
        context: Context?,
        streamUrl: String,
        onPrepared: () -> Unit,
        onBufferingChanged: (isBuffering: Boolean) -> Unit,
        onCompletion: () -> Unit,
        onError: (what: Int, extra: Int) -> Unit
    )

    fun start()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setVolume(left: Float, right: Float)
    fun release()
}

internal class AndroidPlaybackEngine : PlaybackEngine {
    private var mediaPlayer: MediaPlayer? = null

    override val isPlaying: Boolean
        get() = mediaPlayer?.isPlaying == true

    override val currentPositionMs: Long
        get() = mediaPlayer?.currentPosition?.toLong() ?: 0L

    override val durationMs: Long
        get() = mediaPlayer?.duration?.toLong() ?: 0L

    override fun setDataSourceAndPrepare(
        context: Context?,
        streamUrl: String,
        onPrepared: () -> Unit,
        onBufferingChanged: (isBuffering: Boolean) -> Unit,
        onCompletion: () -> Unit,
        onError: (what: Int, extra: Int) -> Unit
    ) {
        val player = MediaPlayer().apply {
            context?.let { setWakeMode(it, PowerManager.PARTIAL_WAKE_LOCK) }
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            // Pandora media servers support HTTPS; enforce HTTPS for Android network security policy
            val normalized = if (streamUrl.startsWith("http://")) {
                streamUrl.replaceFirst("http://", "https://")
            } else {
                streamUrl
            }
            val streamUri = normalized.toUri()
            if (context != null) {
                setDataSource(context, streamUri)
            } else {
                setDataSource(streamUri.toString())
            }
            setOnPreparedListener { onPrepared() }
            setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> onBufferingChanged(true)
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> onBufferingChanged(false)
                }
                false
            }
            setOnCompletionListener { onCompletion() }
            setOnErrorListener { _, what, extra ->
                onError(what, extra)
                true
            }
            prepareAsync()
        }
        mediaPlayer = player
    }

    override fun start() {
        mediaPlayer?.start()
    }

    override fun pause() {
        mediaPlayer?.pause()
    }

    override fun seekTo(positionMs: Long) {
        mediaPlayer?.seekTo(positionMs.toInt())
    }

    override fun setVolume(left: Float, right: Float) {
        mediaPlayer?.setVolume(left, right)
    }

    override fun release() {
        val player = mediaPlayer
        mediaPlayer = null
        if (player != null) {
            try {
                player.reset()
                player.release()
            } catch (_: Exception) {
                // Ignore cleanup exceptions on torn-down players
            }
        }
    }
}
