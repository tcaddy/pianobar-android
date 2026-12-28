package com.aistudio.pianobar.kxuvzq.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.media.browse.MediaBrowser
import android.service.media.MediaBrowserService
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.aistudio.pianobar.kxuvzq.MainActivity
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.DEFAULT_AUDIO_BITRATE
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarArtworkRenderer
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes
import com.aistudio.pianobar.kxuvzq.widget.PianobarWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class PianobarPlaybackService : MediaBrowserService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var mediaSession: MediaSession? = null
    private val playerManager = PianobarPlayerManager.getInstance()
    private var rawArtworkBitmap: Bitmap? = null
    private var currentArtworkBitmap: Bitmap? = null
    private var currentArtworkUrl: String? = null
    private var currentThemeId: String? = null
    private var artworkFetchJob: Job? = null
    private var lastFailedArtworkUrl: String? = null
    private var lastFailedArtworkAtMs: Long = 0L
    private var artworkRetryCount: Int = 0
    private var isNoisyReceiverRegistered = false
    private var lastMetadataForTesting: MediaMetadata? = null
    private var lastPlaybackStateForTesting: PlaybackState? = null
    private var lastSessionActivityForTesting: PendingIntent? = null
    private var lastMediaButtonReceiverForTesting: PendingIntent? = null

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
        private const val MAX_SERVICE_ARTWORK_COOLDOWN_RETRIES = 4
        private const val SERVICE_ARTWORK_RETRY_COOLDOWN_MS = 8_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        const val ACTION_START = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_START"
        const val ACTION_PLAY = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_PLAY"
        const val ACTION_PAUSE = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_PAUSE"
        const val ACTION_TOGGLE = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_TOGGLE"
        const val ACTION_NEXT = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_NEXT"
        const val ACTION_STOP = "com.aistudio.pianobar.kxuvzq.pianobar.ACTION_STOP"
        const val BROWSER_ROOT_ID = "root"
        const val SIGN_IN_HINT_ID = "sign_in_hint"
        const val ANDROID_AUTO_CLIENT_PACKAGE = "com.google.android.projection.gearhead"
        private const val STATION_LOAD_WAIT_MS = 5_000L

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
            var lastKey: NotificationKey? = null
            combine(playerManager.state, playerManager.positionMs) { state, positionMs -> state to positionMs }
                .collect { (state, positionMs) ->
                    syncBecomingNoisyRegistration(state.isPlaying || state.isBuffering)
                    val key = state.notificationKey()
                    if (key != lastKey) {
                        lastKey = key
                        syncArtworkAndMetadata(state)
                        updateNotification(state)
                    } else {
                        maybeRetryArtworkFetch(state)
                    }
                    updateMediaSessionPlaybackState(state, positionMs)
                }
        }
        // Refresh the car list when stations load or the login state changes.
        serviceScope.launch {
            playerManager.stations.collect { notifyChildrenChanged(BROWSER_ROOT_ID) }
        }
        serviceScope.launch {
            playerManager.state.map { it.isUserLoggedIn }.distinctUntilChanged().collect {
                notifyChildrenChanged(BROWSER_ROOT_ID)
            }
        }
    }

    private data class NotificationKey(
        val track: Track?,
        val station: Station?,
        val durationMs: Long,
        val themeId: String,
        val isPlaying: Boolean,
        val isBuffering: Boolean
    )

    private fun PlayerState.notificationKey() = NotificationKey(
        currentTrack, currentStation, durationMs, themeId, isPlaying, isBuffering
    )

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

    private fun openAppPendingIntent(): PendingIntent {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun initMediaSession() {
        val sessionActivity = openAppPendingIntent()
        lastSessionActivityForTesting = sessionActivity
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

                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
                    if (mediaId == SIGN_IN_HINT_ID) {
                        try {
                            openAppPendingIntent().send()
                        } catch (e: Exception) {
                            Log.w("PianobarService", "Could not open app from sign-in hint: ${e.message}")
                        }
                        return
                    }
                    val station = playerManager.stations.value.firstOrNull { it.id == mediaId } ?: return
                    playerManager.selectStation(station, autoPlay = true)
                }

                override fun onPlayFromSearch(query: String?, extras: Bundle?) {
                    val term = query?.trim().orEmpty()
                    if (term.isEmpty()) return
                    serviceScope.launch {
                        val station = searchStations(term, awaitStationsForSearch()).firstOrNull()
                        if (station != null) playerManager.selectStation(station, autoPlay = true)
                    }
                }
            })
            val mediaButtonReceiver = PendingIntent.getBroadcast(
                this@PianobarPlaybackService,
                0,
                Intent(this@PianobarPlaybackService, PianobarMediaButtonReceiver::class.java)
                    .setAction(Intent.ACTION_MEDIA_BUTTON),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            lastMediaButtonReceiverForTesting = mediaButtonReceiver
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setSessionActivity(sessionActivity)
            setMediaButtonReceiver(mediaButtonReceiver)
            isActive = true
        }
        sessionToken = mediaSession?.sessionToken
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot? {
        if (clientPackageName != packageName && clientPackageName != ANDROID_AUTO_CLIENT_PACKAGE) {
            Log.w("PianobarService", "Rejected media browser bind from $clientPackageName")
            return null
        }
        return BrowserRoot(BROWSER_ROOT_ID, null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowser.MediaItem>>
    ) {
        result.sendResult(browserChildren(parentId).toMutableList())
    }

    @VisibleForTesting
    internal fun browserChildren(parentId: String): List<MediaBrowser.MediaItem> {
        if (parentId != BROWSER_ROOT_ID) return emptyList()
        if (!playerManager.state.value.isUserLoggedIn) {
            val hint = MediaBrowser.MediaItem(
                MediaDescription.Builder()
                    .setMediaId(SIGN_IN_HINT_ID)
                    .setTitle(getString(R.string.login_title))
                    .setSubtitle(getString(R.string.auto_sign_in_subtitle))
                    .build(),
                MediaBrowser.MediaItem.FLAG_PLAYABLE
            )
            return listOf(hint)
        }
        return playerManager.stations.value.map { stationItem(it) }
    }

    @VisibleForTesting
    internal fun searchStations(
        query: String,
        stations: List<Station> = playerManager.stations.value
    ): List<Station> = stations.filter { matchesStation(it, query) }

    private fun matchesStation(station: Station, query: String): Boolean =
        station.name.contains(query, ignoreCase = true) ||
            station.genre.contains(query, ignoreCase = true)

    private fun stationItem(station: Station): MediaBrowser.MediaItem = MediaBrowser.MediaItem(
        MediaDescription.Builder()
            .setMediaId(station.id)
            .setTitle(station.name)
            .setSubtitle(station.genre)
            .build(),
        MediaBrowser.MediaItem.FLAG_PLAYABLE
    )

    // Stations load in the background after login; wait a short time on a cold start.
    private suspend fun awaitStationsForSearch(): List<Station> {
        if (playerManager.stations.value.isEmpty() && playerManager.state.value.isUserLoggedIn) {
            withTimeoutOrNull(STATION_LOAD_WAIT_MS) {
                playerManager.stations.first { it.isNotEmpty() }
            }
        }
        return playerManager.stations.value
    }

    private fun syncArtworkAndMetadata(state: PlayerState) {
        val track = state.currentTrack
        val trackUrl = track?.artworkUrl
        val palette = PianobarThemes.fromId(state.themeId)

        // If track artwork URL changed, clear stale bitmaps, cancel prior fetch, and load new art
        if (trackUrl != currentArtworkUrl) {
            artworkFetchJob?.cancel()
            artworkFetchJob = null
            currentArtworkUrl = trackUrl
            currentThemeId = palette.id
            rawArtworkBitmap = null
            lastFailedArtworkUrl = null
            artworkRetryCount = 0

            val placeholderArt = PianobarArtworkRenderer.renderThemedArtwork(
                context = this,
                rawArtwork = null,
                palette = palette,
                targetPx = 320,
                cornerRadiusRatio = 0.08f
            )
            currentArtworkBitmap = placeholderArt
            updateMediaMetadata(track, state, placeholderArt)

            if (!trackUrl.isNullOrBlank()) {
                startServiceArtworkFetch(trackUrl)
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
            maybeRetryArtworkFetch(state)
            // Keep existing themed artwork bitmap so lockscreen does not flicker or drop art
            updateMediaMetadata(track, state, currentArtworkBitmap)
        }
    }

    private fun maybeRetryArtworkFetch(state: PlayerState) {
        val trackUrl = state.currentTrack?.artworkUrl
        if (!trackUrl.isNullOrBlank() &&
            rawArtworkBitmap == null &&
            artworkFetchJob?.isActive != true &&
            shouldRetryArtworkFetch(trackUrl)
        ) {
            startServiceArtworkFetch(trackUrl)
        }
    }

    private fun shouldRetryArtworkFetch(url: String): Boolean {
        if (url.isBlank()) return false
        if (lastFailedArtworkUrl != url) return true
        if (artworkRetryCount >= MAX_SERVICE_ARTWORK_COOLDOWN_RETRIES) return false
        return (System.currentTimeMillis() - lastFailedArtworkAtMs) >= SERVICE_ARTWORK_RETRY_COOLDOWN_MS
    }

    private fun startServiceArtworkFetch(targetUrl: String) {
        artworkFetchJob?.cancel()
        artworkFetchJob = serviceScope.launch {
            val backoffMs = longArrayOf(0L, 450L, 1_350L)
            var loadedRaw: Bitmap? = null

            for (attempt in backoffMs.indices) {
                ensureActive()
                if (currentArtworkUrl != targetUrl ||
                    playerManager.state.value.currentTrack?.artworkUrl != targetUrl
                ) {
                    return@launch
                }
                if (attempt > 0) {
                    delay(backoffMs[attempt])
                    ensureActive()
                    if (currentArtworkUrl != targetUrl ||
                        playerManager.state.value.currentTrack?.artworkUrl != targetUrl
                    ) {
                        return@launch
                    }
                }
                loadedRaw = loadRawArtwork(targetUrl)?.takeIf { !it.isRecycled }
                if (loadedRaw != null) break
            }

            val latestState = playerManager.state.value
            if (currentArtworkUrl != targetUrl || latestState.currentTrack?.artworkUrl != targetUrl) {
                return@launch
            }

            if (loadedRaw != null) {
                rawArtworkBitmap = loadedRaw
                lastFailedArtworkUrl = null
                artworkRetryCount = 0
                val latestPalette = PianobarThemes.fromId(latestState.themeId)
                currentThemeId = latestPalette.id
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
                    context = this@PianobarPlaybackService,
                    state = latestState,
                    artworkBitmap = loadedRaw,
                    expectedArtworkUrl = targetUrl
                )
            } else {
                artworkRetryCount = if (lastFailedArtworkUrl == targetUrl) artworkRetryCount + 1 else 1
                lastFailedArtworkUrl = targetUrl
                lastFailedArtworkAtMs = System.currentTimeMillis()
            }
        }
    }

    private suspend fun loadRawArtwork(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (url.isNotBlank()) {
                val loader = Coil.imageLoader(this@PianobarPlaybackService)
                val request = ImageRequest.Builder(this@PianobarPlaybackService)
                    .data(url)
                    .allowHardware(false)
                    .build()
                val result = loader.execute(request)
                if (result is SuccessResult) {
                    val bmp = (result.drawable as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
                    if (bmp != null) return@withContext bmp
                }
            }
        } catch (e: Exception) {
            Log.w("PianobarService", "Could not load artwork from $url: ${e.message}")
        }
        null
    }

    private fun updateMediaMetadata(track: Track?, state: PlayerState, artwork: Bitmap?) {
        val stationName = state.currentStation?.name ?: getString(R.string.notification_default_station)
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

        val title = track?.title ?: getString(R.string.app_name)
        val artist = track?.artist ?: getString(R.string.app_subtitle)
        val album = track?.album ?: stationName
        val bitrate = track?.audioBitrate ?: DEFAULT_AUDIO_BITRATE

        val metadataBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, getString(R.string.track_artist_album, artist, stationName))
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, getString(R.string.media_metadata_description, bitrate))
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, themedBitmap)
            .putBitmap(MediaMetadata.METADATA_KEY_ART, themedBitmap)
            .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, themedBitmap)

        val builtMetadata = metadataBuilder.build()
        lastMetadataForTesting = builtMetadata
        mediaSession?.setMetadata(builtMetadata)
    }

    private fun updateMediaSessionPlaybackState(state: PlayerState, positionMs: Long) {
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
            .setState(playbackStateVal, positionMs, playbackSpeed)
            .build()
        lastPlaybackStateForTesting = pbState
        mediaSession?.setPlaybackState(pbState)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // This service is exported for Android Auto, so it only starts the notification.
        // Playback controls arrive through the non-exported PianobarControlReceiver.
        startForegroundNotification()
        return START_NOT_STICKY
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
        val openAppPendingIntent = openAppPendingIntent()

        // Play / Pause toggle pending intent
        val toggleIntent = Intent(this, PianobarControlReceiver::class.java).apply {
            action = ACTION_TOGGLE
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            2,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Skip next pending intent
        val nextIntent = Intent(this, PianobarControlReceiver::class.java).apply {
            action = ACTION_NEXT
        }
        val nextPendingIntent = PendingIntent.getService(
            this,
            3,
            nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Stop / Close pending intent
        val stopIntent = Intent(this, PianobarControlReceiver::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            5,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val track = state.currentTrack
        val title = track?.title ?: getString(R.string.app_name)
        val artist = track?.artist ?: getString(R.string.app_subtitle)
        val stationName = state.currentStation?.name ?: getString(R.string.station_quickmix_name)

        val isPlaying = state.isPlaying

        // Action 0: Play/Pause action button
        val playPauseIconRes = if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val playPauseLabel = getString(if (isPlaying) R.string.action_pause else R.string.action_play)
        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(this, playPauseIconRes),
            playPauseLabel,
            togglePendingIntent
        ).build()

        // Action 1: Skip Next action button
        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_skip),
            getString(R.string.action_skip),
            nextPendingIntent
        ).build()

        // Action 2: Stop / Close action
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_close),
            getString(R.string.action_close),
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
        val subtextPrefix = getString(
            if (palette.id == AiSlopPalette.id) R.string.brand_pianobar_slop else R.string.brand_pianobar
        )

        val largeArt = currentArtworkBitmap
            ?: PianobarArtworkRenderer.renderThemedArtwork(
                context = this,
                rawArtwork = rawArtworkBitmap,
                palette = palette,
                targetPx = 320,
                cornerRadiusRatio = 0.08f
            )

        builder.setContentTitle(title)
            .setContentText(getString(R.string.track_artist_album, artist, stationName))
            .setSubText(getString(R.string.track_artist_album, subtextPrefix, track?.audioBitrate ?: DEFAULT_AUDIO_BITRATE))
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
        serviceScope.cancel()
        artworkFetchJob?.cancel()
        artworkFetchJob = null
        unregisterBecomingNoisyReceiver()
        mediaSession?.release()
        playerManager.onServiceDestroyed()
        super.onDestroy()
    }

    @VisibleForTesting
    internal fun getSessionActivityForTesting(): PendingIntent? =
        mediaSession?.controller?.sessionActivity ?: lastSessionActivityForTesting

    @VisibleForTesting
    internal fun getMediaButtonReceiverForTesting(): PendingIntent? = lastMediaButtonReceiverForTesting

    @VisibleForTesting
    internal fun getMediaMetadataForTesting(): MediaMetadata? =
        mediaSession?.controller?.metadata ?: lastMetadataForTesting

    @VisibleForTesting
    internal fun getMediaPlaybackStateForTesting(): PlaybackState? =
        mediaSession?.controller?.playbackState ?: lastPlaybackStateForTesting

    @VisibleForTesting
    internal fun getArtworkSnapshotForTesting(): Triple<String?, Bitmap?, Bitmap?> =
        Triple(currentArtworkUrl, rawArtworkBitmap, currentArtworkBitmap)
}
