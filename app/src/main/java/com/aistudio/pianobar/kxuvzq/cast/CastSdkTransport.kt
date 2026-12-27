package com.aistudio.pianobar.kxuvzq.cast

import android.content.Context
import androidx.core.net.toUri
import com.aistudio.pianobar.kxuvzq.model.Track
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage

/** Real Cast transport backed by the Google Cast SDK and a connected CastSession. */
internal class CastSdkTransport(context: Context) : CastTransport {

    private val sessionManager = CastContext.getSharedInstance(context).sessionManager
    private var listener: CastTransport.Listener? = null
    private var mediaClient: RemoteMediaClient? = null

    private val mediaCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val status = mediaClient?.mediaStatus ?: return
            if (status.playerState == MediaStatus.PLAYER_STATE_IDLE &&
                status.idleReason == MediaStatus.IDLE_REASON_FINISHED
            ) {
                listener?.onRemoteTrackEnded()
            }
        }
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = attachSession(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attachSession(session)
        override fun onSessionEnding(session: CastSession) = detachSession()
        override fun onSessionEnded(session: CastSession, sessionId: Int) = detachSession()
        override fun onSessionStartFailed(session: CastSession, error: Int) = detachSession()
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    init {
        sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
    }

    private fun attachSession(session: CastSession) {
        mediaClient?.unregisterCallback(mediaCallback)
        mediaClient = session.remoteMediaClient
        mediaClient?.registerCallback(mediaCallback)
        listener?.onCastConnected(session.castDevice?.friendlyName)
    }

    private fun detachSession() {
        mediaClient?.unregisterCallback(mediaCallback)
        mediaClient = null
        listener?.onCastDisconnected()
    }

    private fun currentClient(): RemoteMediaClient? =
        sessionManager.currentCastSession?.remoteMediaClient

    override val isConnected: Boolean
        get() = sessionManager.currentCastSession?.isConnected == true

    override val deviceName: String?
        get() = sessionManager.currentCastSession?.castDevice?.friendlyName

    override val isPlaying: Boolean
        get() = currentClient()?.isPlaying == true

    override val currentPositionMs: Long
        get() = currentClient()?.approximateStreamPosition ?: 0L

    override fun setListener(listener: CastTransport.Listener?) {
        this.listener = listener
        val session = sessionManager.currentCastSession
        if (listener != null && session?.isConnected == true) {
            attachSession(session)
        }
    }

    override fun load(track: Track, positionMs: Long, playWhenReady: Boolean) {
        val client = currentClient() ?: return
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
            putString(MediaMetadata.KEY_TITLE, track.title)
            putString(MediaMetadata.KEY_ARTIST, track.artist)
            putString(MediaMetadata.KEY_ALBUM_TITLE, track.album)
            if (track.artworkUrl.isNotBlank()) {
                addImage(WebImage(track.artworkUrl.toUri()))
            }
        }
        val mediaInfo = MediaInfo.Builder(track.streamUrl)
            .setContentUrl(track.streamUrl)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(audioContentType(track.streamUrl))
            .setMetadata(metadata)
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfo)
            .setAutoplay(playWhenReady)
            .setCurrentTime(positionMs)
            .build()
        client.load(request)
    }

    override fun play() {
        currentClient()?.play()
    }

    override fun pause() {
        currentClient()?.pause()
    }

    override fun seekTo(positionMs: Long) {
        currentClient()?.seek(positionMs)
    }

    override fun stop() {
        currentClient()?.stop()
    }

    companion object {
        internal fun audioContentType(streamUrl: String): String {
            val path = streamUrl.substringBefore('?').lowercase()
            return if (path.endsWith(".aac") || path.endsWith(".m4a") || path.endsWith(".mp4")) {
                "audio/mp4"
            } else {
                "audio/mpeg"
            }
        }
    }
}
