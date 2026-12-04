package com.aistudio.pianobar.kxuvzq.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.aistudio.pianobar.kxuvzq.MainActivity
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarArtworkRenderer
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes
import com.aistudio.pianobar.kxuvzq.widget.PianobarWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PianobarPlaybackService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var mediaSession: MediaSession? = null
    private val playerManager = PianobarPlayerManager.getInstance()
    private var rawArtworkBitmap: Bitmap? = null
    private var currentArtworkBitmap: Bitmap? = null
    private var currentArtworkUrl: String? = null
    private var currentThemeId: String? = null
    private var isNoisyReceiverRegistered = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                playerManager.pauseFromBecomingNoisy()
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "pianobar_playback_channel"
        const val NOTIFICATION_ID = 4041

        @Volatile
        var isRunning: Boolean = false
            private set

        const val ACTION_START = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_START"
        const val ACTION_PLAY = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_PLAY"
        const val ACTION_PAUSE = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_PAUSE"
        const val ACTION_TOGGLE = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_TOGGLE"
        const val ACTION_NEXT = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_NEXT"
        const val ACTION_STOP = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_STOP"

        fun start(context: Context) {
            val intent = Intent(context, PianobarPlaybackService::class.java).apply {
                action = ACTION_START
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e("PianobarService", "Error starting playback service", e)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        playerManager.initialize(applicationContext)
        createNotificationChannel()
        initMediaSession()

        // Sync with player state
        serviceScope.launch {
            playerManager.state.collect { state ->
                syncBecomingNoisyRegistration(state.isPlaying || state.isBuffering)
                syncArtworkAndMetadata(state)
                updateMediaSessionPlaybackState(state)
                updateNotification(state)
            }
        }
    }

    private fun syncBecomingNoisyRegistration(isPlaying: Boolean) {
        if (isPlaying && !isNoisyReceiverRegistered) {
            try {
                ContextCompat.registerReceiver(
                    this,
                    becomingNoisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                isNoisyReceiverRegistered = true
            } catch (e: Exception) {
                Log.w("PianobarService", "Failed to register ACTION_AUDIO_BECOMING_NOISY: ${e.message}")
            }
        } else if (!isPlaying && isNoisyReceiverRegistered) {
            unregisterBecomingNoisyReceiver()
        }
    }

    private fun unregisterBecomingNoisyReceiver() {
        if (isNoisyReceiverRegistered) {
            try {
                unregisterReceiver(becomingNoisyReceiver)
            } catch (e: Exception) {
                Log.w("PianobarService", "Failed to unregister ACTION_AUDIO_BECOMING_NOISY: ${e.message}")
            }
            isNoisyReceiverRegistered = false
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSession(this, "PianobarSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    playerManager.play()
                }

                override fun onPause() {
                    playerManager.pause()
                }

                override fun onSkipToNext() {
                    playerManager.skipNext()
                }

                override fun onSeekTo(pos: Long) {
                    playerManager.seekTo(pos)
                }

                override fun onStop() {
                    playerManager.pause()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            })
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            isActive = true
        }
    }

    private fun syncArtworkAndMetadata(state: PlayerState) {
        val track = state.currentTrack
        val trackUrl = track?.artworkUrl
        val palette = PianobarThemes.fromId(state.themeId)

        // If track artwork URL changed, fetch raw bitmap asynchronously and apply current theme
        if (trackUrl != currentArtworkUrl) {
            currentArtworkUrl = trackUrl
            currentThemeId = palette.id
            serviceScope.launch {
                val loadedRaw = if (!trackUrl.isNullOrBlank()) loadRawArtwork(trackUrl) else null
                rawArtworkBitmap = loadedRaw
                val latestState = playerManager.state.value
                val latestPalette = PianobarThemes.fromId(latestState.themeId)
                val themedArt = PianobarArtworkRenderer.renderThemedArtwork(
                    context = this@PianobarPlaybackService,
                    rawArtwork = loadedRaw,
                    palette = latestPalette,
                    targetPx = 320,
                    cornerRadiusRatio = 0.08f
                )
                currentArtworkBitmap = themedArt
                updateMediaMetadata(latestState.currentTrack, latestState, themedArt)
                updateNotification(latestState)
                PianobarWidgetProvider.updateAllWidgets(
                    this@PianobarPlaybackService,
                    latestState,
                    loadedRaw
                )
            }
        } else if (palette.id != currentThemeId || currentArtworkBitmap == null) {
            // Theme changed (or first metadata pass): re-render lockscreen art with new theme immediately
            currentThemeId = palette.id
            val themedArt = PianobarArtworkRenderer.renderThemedArtwork(
                context = this,
                rawArtwork = rawArtworkBitmap,
                palette = palette,
                targetPx = 320,
                cornerRadiusRatio = 0.08f
            )
            currentArtworkBitmap = themedArt
            updateMediaMetadata(track, state, themedArt)
            updateNotification(state)
        } else {
            // Keep existing themed artwork bitmap so lockscreen does not flicker or drop art
            updateMediaMetadata(track, state, currentArtworkBitmap)
        }
    }

    private suspend fun loadRawArtwork(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (url.isNotBlank()) {
                val loader = ImageLoader(this@PianobarPlaybackService)
                val request = ImageRequest.Builder(this@PianobarPlaybackService)
                    .data(url)
                    .allowHardware(false)
                    .build()
                val result = loader.execute(request)
                if (result is SuccessResult) {
                    val bmp = (result.drawable as? BitmapDrawable)?.bitmap
                    if (bmp != null) return@withContext bmp
                }
            }
        } catch (e: Exception) {
            Log.w("PianobarService", "Could not load artwork from $url: ${e.message}")
        }
        null
    }

    private fun updateMediaMetadata(track: Track?, state: PlayerState, artwork: Bitmap?) {
        val stationName = state.currentStation?.name ?: "Pianobar Radio"
        val palette = PianobarThemes.fromId(state.themeId)
        val themedBitmap = artwork
            ?: currentArtworkBitmap
            ?: PianobarArtworkRenderer.renderThemedArtwork(
                context = this,
                rawArtwork = rawArtworkBitmap,
                palette = palette,
                targetPx = 320,
                cornerRadiusRatio = 0.08f
            )

        val title = track?.title ?: "Pianobar"
        val artist = track?.artist ?: "Pandora Radio Client"
        val album = track?.album ?: stationName
        val bitrate = track?.audioBitrate ?: "AAC 192k"

        val metadataBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "$artist • $stationName")
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, "Pianobar Pandora Client • $bitrate")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, themedBitmap)
            .putBitmap(MediaMetadata.METADATA_KEY_ART, themedBitmap)
            .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, themedBitmap)

        mediaSession?.setMetadata(metadataBuilder.build())
    }

    private fun updateMediaSessionPlaybackState(state: PlayerState) {
        val playbackStateVal = when {
            state.isPlaying -> PlaybackState.STATE_PLAYING
            state.isBuffering -> PlaybackState.STATE_BUFFERING
            else -> PlaybackState.STATE_PAUSED
        }

        val playbackSpeed = if (state.isPlaying) 1.0f else 0.0f
        val pbState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_STOP
            )
            .setState(playbackStateVal, state.currentPositionMs, playbackSpeed)
            .build()
        mediaSession?.setPlaybackState(pbState)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundNotification()
            }
            ACTION_PLAY -> playerManager.play()
            ACTION_PAUSE -> playerManager.pause()
            ACTION_TOGGLE -> playerManager.togglePlayPause()
            ACTION_NEXT -> playerManager.skipNext()
            ACTION_STOP -> {
                playerManager.pause()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val notification = buildNotification(playerManager.state.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: PlayerState) {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(state))
        } catch (e: Exception) {
            Log.e("PianobarService", "Error notifying status", e)
        }
    }

    private fun buildNotification(state: PlayerState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Play / Pause toggle pending intent
        val toggleIntent = Intent(this, PianobarPlaybackService::class.java).apply {
            action = ACTION_TOGGLE
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            2,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Skip next pending intent
        val nextIntent = Intent(this, PianobarPlaybackService::class.java).apply {
            action = ACTION_NEXT
        }
        val nextPendingIntent = PendingIntent.getService(
            this,
            3,
            nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Stop / Close pending intent
        val stopIntent = Intent(this, PianobarPlaybackService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            5,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val track = state.currentTrack
        val title = track?.title ?: "Pianobar"
        val artist = track?.artist ?: "Pandora Radio Client"
        val stationName = state.currentStation?.name ?: "QuickMix"

        val isPlaying = state.isPlaying

        // Action 0: Play/Pause action button
        val playPauseIconRes = if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val playPauseLabel = if (isPlaying) "Pause (p)" else "Play (p)"
        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(this, playPauseIconRes),
            playPauseLabel,
            togglePendingIntent
        ).build()

        // Action 1: Skip Next action button
        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_skip),
            "Skip (n)",
            nextPendingIntent
        ).build()

        // Action 2: Stop / Close action
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_close),
            "Close",
            stopPendingIntent
        ).build()

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val mediaStyle = Notification.MediaStyle()
            // Compact view displays Play/Pause and Skip Next
            .setShowActionsInCompactView(0, 1)
        mediaSession?.let { mediaStyle.setMediaSession(it.sessionToken) }

        val palette = PianobarThemes.fromId(state.themeId)
        val subtextPrefix = if (palette.id == AiSlopPalette.id) "✨ pianobar" else "pianobar"

        val largeArt = currentArtworkBitmap
            ?: PianobarArtworkRenderer.renderThemedArtwork(
                context = this,
                rawArtwork = rawArtworkBitmap,
                palette = palette,
                targetPx = 320,
                cornerRadiusRatio = 0.08f
            )

        builder.setContentTitle(title)
            .setContentText("$artist • $stationName")
            .setSubText("$subtextPrefix • ${track?.audioBitrate ?: "AAC 192k"}")
            .setSmallIcon(R.drawable.ic_notif_music)
            .setColor(palette.accent.toArgb())
            .setLargeIcon(largeArt)
            .setContentIntent(openAppPendingIntent)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying || state.isBuffering)
            // 0: Play / Pause
            .addAction(playPauseAction)
            // 1: Skip Next
            .addAction(nextAction)
            // 2: Stop / Close
            .addAction(stopAction)
            .setStyle(mediaStyle)

        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = getString(R.string.notification_channel_name)
            val descriptionText = getString(R.string.notification_channel_desc)
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        isRunning = false
        unregisterBecomingNoisyReceiver()
        mediaSession?.release()
        playerManager.onServiceDestroyed()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
