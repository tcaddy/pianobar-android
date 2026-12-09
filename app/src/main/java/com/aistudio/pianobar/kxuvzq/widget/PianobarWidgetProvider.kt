package com.aistudio.pianobar.kxuvzq.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.graphics.toArgb
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.aistudio.pianobar.kxuvzq.MainActivity
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.service.PianobarPlaybackService
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.AmberCrtPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.IcePalette
import com.aistudio.pianobar.kxuvzq.ui.theme.NewsprintPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarArtworkRenderer
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes
import com.aistudio.pianobar.kxuvzq.ui.theme.SolarizedPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class PianobarWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        val appContext = context.applicationContext
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(appContext)
        updateAllWidgets(appContext, playerManager.state.value)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        val appContext = context.applicationContext
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(appContext)
        pushWidgetsForIds(
            appContext = appContext,
            appWidgetManager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            state = playerManager.state.value
        )
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val appContext = context.applicationContext
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(appContext)
        pushWidgetsForIds(
            appContext = appContext,
            appWidgetManager = appWidgetManager,
            appWidgetIds = intArrayOf(appWidgetId),
            state = playerManager.state.value
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in setOf(ACTION_WIDGET_TOGGLE, ACTION_WIDGET_NEXT, ACTION_WIDGET_STOP)) {
            return
        }

        val appContext = context.applicationContext
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(appContext)

        when (action) {
            ACTION_WIDGET_STOP -> {
                playerManager.pause()
                try {
                    appContext.stopService(Intent(appContext, PianobarPlaybackService::class.java))
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to stop playback service from widget: ${e.message}")
                }
                updateAllWidgets(appContext, playerManager.state.value)
            }
            ACTION_WIDGET_TOGGLE -> {
                if (!playerManager.state.value.isUserLoggedIn) {
                    openMainActivity(appContext)
                    return
                }
                playerManager.togglePlayPause()
                val updated = playerManager.state.value
                if (updated.isPlaying || updated.isBuffering) {
                    PianobarPlaybackService.start(appContext)
                }
                updateAllWidgets(appContext, updated)
            }
            ACTION_WIDGET_NEXT -> {
                if (!playerManager.state.value.isUserLoggedIn) {
                    openMainActivity(appContext)
                    return
                }
                playerManager.skipNext()
                val updated = playerManager.state.value
                if (updated.isPlaying || updated.isBuffering) {
                    PianobarPlaybackService.start(appContext)
                }
                updateAllWidgets(appContext, updated)
            }
        }
    }

    private fun openMainActivity(context: Context) {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        try {
            context.startActivity(launchIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open MainActivity from widget: ${e.message}")
        }
    }

    private data class WidgetRenderKey(
        val trackId: String?,
        val title: String?,
        val artist: String?,
        val audioBitrate: String?,
        val artworkUrl: String?,
        val stationId: String?,
        val stationName: String?,
        val isPlaying: Boolean,
        val isBuffering: Boolean,
        val isUserLoggedIn: Boolean,
        val themeId: String
    )

    private data class CachedThemedArtwork(
        val url: String,
        val hasRawArtwork: Boolean,
        val themeId: String,
        val bitmap: Bitmap
    )

    private data class FailedArtworkFetch(
        val url: String,
        val attempts: Int,
        val lastFailureMs: Long
    )

    companion object {
        private const val TAG = "PianobarWidget"
        private const val WIDGET_ART_PX = 160
        private const val MAX_RAW_CACHE_ENTRIES = 6
        private const val MAX_FETCH_ATTEMPTS_PER_BURST = 3
        private const val MAX_COOLDOWN_RETRIES = 5
        private const val RETRY_COOLDOWN_MS = 6_000L

        const val ACTION_WIDGET_TOGGLE = "com.aistudio.pianobar.kxuvzq.widget.ACTION_TOGGLE"
        const val ACTION_WIDGET_NEXT = "com.aistudio.pianobar.kxuvzq.widget.ACTION_NEXT"
        const val ACTION_WIDGET_STOP = "com.aistudio.pianobar.kxuvzq.widget.ACTION_STOP"

        private val widgetScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private val cacheLock = Any()
        private val pushLock = Any()

        private var lastRenderKey: WidgetRenderKey? = null
        private val rawArtworkCache = object : LinkedHashMap<String, Bitmap>(MAX_RAW_CACHE_ENTRIES + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
                return size > MAX_RAW_CACHE_ENTRIES
            }
        }
        private var cachedThemedArtwork: CachedThemedArtwork? = null
        private var inFlightArtworkUrl: String? = null
        private var failedArtworkFetch: FailedArtworkFetch? = null
        private var latestRenderGeneration: Long = 0L

        private fun cachedRawArtworkForLocked(url: String?): Bitmap? {
            if (url.isNullOrBlank()) return null
            val bitmap = rawArtworkCache[url] ?: return null
            if (bitmap.isRecycled) {
                rawArtworkCache.remove(url)
                return null
            }
            return bitmap
        }

        private fun shouldRetryFailedFetchLocked(url: String): Boolean {
            if (url.isBlank() || inFlightArtworkUrl == url) return false
            val failed = failedArtworkFetch ?: return true
            if (failed.url != url) return true
            if (failed.attempts >= MAX_COOLDOWN_RETRIES) return false
            return (System.currentTimeMillis() - failed.lastFailureMs) >= RETRY_COOLDOWN_MS
        }

        private fun resolveThemedBitmapLocked(
            context: Context,
            state: PlayerState,
            rawArtwork: Bitmap?
        ): Bitmap {
            val palette = PianobarThemes.fromId(state.themeId)
            val url = state.currentTrack?.artworkUrl.orEmpty()
            val effectiveRaw = rawArtwork?.takeIf { !it.isRecycled && url.isNotBlank() }
                ?: cachedRawArtworkForLocked(url)
            val hasRaw = effectiveRaw != null
            val keyUrl = if (hasRaw) url else ""
            val existing = cachedThemedArtwork
            if (existing != null &&
                existing.url == keyUrl &&
                existing.hasRawArtwork == hasRaw &&
                existing.themeId == palette.id &&
                !existing.bitmap.isRecycled
            ) {
                return existing.bitmap
            }
            val rendered = PianobarArtworkRenderer.renderThemedArtwork(
                context = context,
                rawArtwork = effectiveRaw,
                palette = palette,
                targetPx = WIDGET_ART_PX,
                cornerRadiusRatio = 0.16f
            )
            cachedThemedArtwork = CachedThemedArtwork(
                url = keyUrl,
                hasRawArtwork = hasRaw,
                themeId = palette.id,
                bitmap = rendered
            )
            return rendered
        }

        fun updateIfStateChanged(context: Context, state: PlayerState) {
            val appContext = context.applicationContext
            val key = WidgetRenderKey(
                trackId = state.currentTrack?.id,
                title = state.currentTrack?.title,
                artist = state.currentTrack?.artist,
                audioBitrate = state.currentTrack?.audioBitrate,
                artworkUrl = state.currentTrack?.artworkUrl,
                stationId = state.currentStation?.id,
                stationName = state.currentStation?.name,
                isPlaying = state.isPlaying,
                isBuffering = state.isBuffering,
                isUserLoggedIn = state.isUserLoggedIn,
                themeId = state.themeId
            )
            val trackUrl = state.currentTrack?.artworkUrl.orEmpty()
            val shouldUpdateWidget: Boolean
            val shouldRetryArtworkOnly: Boolean
            synchronized(cacheLock) {
                if (key != lastRenderKey) {
                    lastRenderKey = key
                    shouldUpdateWidget = true
                    shouldRetryArtworkOnly = false
                } else {
                    shouldUpdateWidget = false
                    shouldRetryArtworkOnly = trackUrl.isNotBlank() &&
                        cachedRawArtworkForLocked(trackUrl) == null &&
                        shouldRetryFailedFetchLocked(trackUrl)
                }
            }
            if (shouldUpdateWidget) {
                updateAllWidgets(appContext, state)
            } else if (shouldRetryArtworkOnly) {
                ensureArtworkFetchStarted(appContext, state)
            }
        }

        fun updateAllWidgets(
            context: Context,
            state: PlayerState,
            artworkBitmap: Bitmap? = null,
            expectedArtworkUrl: String? = state.currentTrack?.artworkUrl
        ) {
            val appContext = context.applicationContext
            val trackArtworkUrl = state.currentTrack?.artworkUrl.orEmpty()
            val validSuppliedBitmap = artworkBitmap?.takeIf {
                !it.isRecycled &&
                    trackArtworkUrl.isNotBlank() &&
                    expectedArtworkUrl == trackArtworkUrl
            }
            if (artworkBitmap != null && validSuppliedBitmap == null) {
                Log.d(
                    TAG,
                    "Ignoring stale widget artwork callback (expected=$expectedArtworkUrl, active=$trackArtworkUrl)"
                )
            }

            if (validSuppliedBitmap != null) {
                synchronized(cacheLock) {
                    rawArtworkCache[trackArtworkUrl] = validSuppliedBitmap
                    if (failedArtworkFetch?.url == trackArtworkUrl) {
                        failedArtworkFetch = null
                    }
                }
            }

            val appWidgetManager = try {
                AppWidgetManager.getInstance(appContext)
            } catch (e: Exception) {
                Log.w(TAG, "AppWidgetManager unavailable: ${e.message}")
                return
            }
            val componentName = ComponentName(appContext, PianobarWidgetProvider::class.java)
            val appWidgetIds = try {
                appWidgetManager.getAppWidgetIds(componentName)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to query widget IDs: ${e.message}")
                return
            }
            if (appWidgetIds.isEmpty()) return

            pushWidgetsForIds(
                appContext = appContext,
                appWidgetManager = appWidgetManager,
                appWidgetIds = appWidgetIds,
                state = state
            )
        }

        private fun pushWidgetsForIds(
            appContext: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            state: PlayerState
        ) {
            if (appWidgetIds.isEmpty()) return
            val trackArtworkUrl = state.currentTrack?.artworkUrl.orEmpty()
            val renderGen: Long
            val rawArt: Bitmap?
            val themedArt: Bitmap

            synchronized(cacheLock) {
                latestRenderGeneration += 1L
                renderGen = latestRenderGeneration
                rawArt = cachedRawArtworkForLocked(trackArtworkUrl)
                themedArt = resolveThemedBitmapLocked(appContext, state, rawArt)
            }

            // Never hold cacheLock while acquiring pushLock or performing Binder IPC.
            synchronized(pushLock) {
                val isLatest = synchronized(cacheLock) { renderGen == latestRenderGeneration }
                if (isLatest) {
                    updateWidgetsForIds(
                        context = appContext,
                        appWidgetManager = appWidgetManager,
                        appWidgetIds = appWidgetIds,
                        state = state,
                        themedArtwork = themedArt
                    )
                }
            }

            if (rawArt == null && trackArtworkUrl.isNotBlank()) {
                ensureArtworkFetchStarted(appContext, state)
            }
        }

        private fun ensureArtworkFetchStarted(appContext: Context, state: PlayerState) {
            val targetUrl = state.currentTrack?.artworkUrl.orEmpty()
            if (targetUrl.isBlank()) return

            synchronized(cacheLock) {
                if (cachedRawArtworkForLocked(targetUrl) != null) return
                if (!shouldRetryFailedFetchLocked(targetUrl)) return
                inFlightArtworkUrl = targetUrl
            }

            widgetScope.launch {
                try {
                    val loader = Coil.imageLoader(appContext)
                    var fetchedBitmap: Bitmap? = null
                    val backoffMs = longArrayOf(0L, 450L, 1_350L)

                    for (attempt in 0 until MAX_FETCH_ATTEMPTS_PER_BURST) {
                        ensureActive()
                        if (PianobarPlayerManager.getInstance().state.value.currentTrack?.artworkUrl != targetUrl) {
                            return@launch
                        }
                        if (attempt > 0) {
                            delay(backoffMs[attempt])
                            ensureActive()
                            if (PianobarPlayerManager.getInstance().state.value.currentTrack?.artworkUrl != targetUrl) {
                                return@launch
                            }
                        }

                        val cachedNow = synchronized(cacheLock) { cachedRawArtworkForLocked(targetUrl) }
                        if (cachedNow != null) {
                            fetchedBitmap = cachedNow
                            break
                        }

                        try {
                            val request = ImageRequest.Builder(appContext)
                                .data(targetUrl)
                                .allowHardware(false)
                                .size(WIDGET_ART_PX, WIDGET_ART_PX)
                                .build()
                            val result = loader.execute(request)
                            val loaded = (result as? SuccessResult)?.drawable as? BitmapDrawable
                            val bmp = loaded?.bitmap?.takeIf { !it.isRecycled }
                            if (bmp != null) {
                                fetchedBitmap = bmp
                                break
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Widget artwork fetch attempt ${attempt + 1} failed: ${e.message}")
                        }
                    }

                    val finalBitmap = fetchedBitmap
                    if (finalBitmap != null) {
                        synchronized(cacheLock) {
                            rawArtworkCache[targetUrl] = finalBitmap
                            if (failedArtworkFetch?.url == targetUrl) {
                                failedArtworkFetch = null
                            }
                            if (inFlightArtworkUrl == targetUrl) {
                                inFlightArtworkUrl = null
                            }
                        }
                        val latestState = PianobarPlayerManager.getInstance().state.value
                        if (latestState.currentTrack?.artworkUrl == targetUrl) {
                            updateAllWidgets(
                                context = appContext,
                                state = latestState,
                                artworkBitmap = finalBitmap,
                                expectedArtworkUrl = targetUrl
                            )
                        }
                    } else {
                        synchronized(cacheLock) {
                            val prevAttempts = if (failedArtworkFetch?.url == targetUrl) {
                                failedArtworkFetch?.attempts ?: 0
                            } else {
                                0
                            }
                            failedArtworkFetch = FailedArtworkFetch(
                                url = targetUrl,
                                attempts = prevAttempts + 1,
                                lastFailureMs = System.currentTimeMillis()
                            )
                            if (inFlightArtworkUrl == targetUrl) {
                                inFlightArtworkUrl = null
                            }
                        }
                    }
                } finally {
                    synchronized(cacheLock) {
                        if (inFlightArtworkUrl == targetUrl) {
                            inFlightArtworkUrl = null
                        }
                    }
                }
            }
        }

        private fun updateWidgetsForIds(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            state: PlayerState,
            themedArtwork: Bitmap?
        ) {
            if (appWidgetIds.isEmpty()) return
            for (appWidgetId in appWidgetIds) {
                val remoteViews = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val compact = buildRemoteViewsForState(context, state, themedArtwork, isCompact = true)
                    val standard = buildRemoteViewsForState(context, state, themedArtwork, isCompact = false)
                    RemoteViews(
                        mapOf(
                            SizeF(180f, 56f) to compact,
                            SizeF(250f, 110f) to standard
                        )
                    )
                } else {
                    val options = try {
                        appWidgetManager.getAppWidgetOptions(appWidgetId)
                    } catch (_: Exception) {
                        Bundle.EMPTY
                    }
                    val minHeightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
                    val useCompact = minHeightDp in 1..95
                    buildRemoteViewsForState(context, state, themedArtwork, isCompact = useCompact)
                }
                try {
                    appWidgetManager.updateAppWidget(appWidgetId, remoteViews)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed updating widget $appWidgetId: ${e.message}")
                }
            }
        }

        @VisibleForTesting
        internal fun buildRemoteViewsForState(
            context: Context,
            state: PlayerState,
            roundedArtwork: Bitmap? = null,
            isCompact: Boolean = false
        ): RemoteViews {
            val palette = PianobarThemes.fromId(state.themeId)
            val isSlop = palette.id == AiSlopPalette.id
            val layoutId = if (isCompact) R.layout.widget_pianobar_compact else R.layout.widget_pianobar
            val views = RemoteViews(context.packageName, layoutId)

            // Theme card surface & Play button backgrounds
            views.setInt(R.id.widget_root, "setBackgroundResource", widgetBgResForTheme(palette.id))
            views.setInt(R.id.widget_btn_play_pause, "setBackgroundResource", playBtnBgResForTheme(palette.id))

            val track = state.currentTrack
            val stationName = state.currentStation?.name ?: "QuickMix"
            val title = track?.title ?: context.getString(R.string.widget_default_title)
            val artist = track?.artist ?: "Pandora Radio Client"
            val subtitle = when {
                track != null -> "$artist • $stationName"
                !state.isUserLoggedIn -> context.getString(R.string.widget_subtitle_sign_in)
                state.isBuffering -> "Tuning $stationName..."
                else -> "$artist • $stationName"
            }

            views.setTextViewText(R.id.widget_title, title)
            views.setTextColor(R.id.widget_title, palette.textPrimary.toArgb())

            views.setTextViewText(R.id.widget_subtitle, subtitle)
            views.setTextColor(R.id.widget_subtitle, palette.textSecondary.toArgb())

            if (!isCompact) {
                val subtextPrefix = if (isSlop) "✨ pianobar" else "pianobar"
                val subtext = "$subtextPrefix • ${track?.audioBitrate ?: "AAC 192k"}"
                views.setTextViewText(R.id.widget_subtext, subtext)
                views.setTextColor(
                    R.id.widget_subtext,
                    if (isSlop) palette.accent.toArgb() else palette.textSecondary.toArgb()
                )
                views.setInt(R.id.widget_music_icon, "setColorFilter", palette.accent.toArgb())
                views.setInt(R.id.widget_btn_stop, "setColorFilter", palette.textSecondary.toArgb())
            }

            val artworkToRender = roundedArtwork ?: PianobarArtworkRenderer.renderThemedPlaceholder(
                context = context,
                palette = palette,
                targetPx = WIDGET_ART_PX,
                cornerRadiusRatio = 0.16f
            )
            views.setImageViewBitmap(R.id.widget_artwork, artworkToRender)

            val isPlaying = state.isPlaying
            val playPauseIcon = if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
            val playPauseDesc = context.getString(
                if (isPlaying) R.string.widget_cd_pause else R.string.widget_cd_play
            )
            views.setImageViewResource(R.id.widget_btn_play_pause, playPauseIcon)
            views.setContentDescription(R.id.widget_btn_play_pause, playPauseDesc)
            views.setInt(
                R.id.widget_btn_play_pause,
                "setColorFilter",
                if (isSlop) palette.onAccent.toArgb() else palette.textPrimary.toArgb()
            )
            views.setInt(R.id.widget_btn_next, "setColorFilter", palette.textPrimary.toArgb())

            // Wire tap actions
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPendingIntent = PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_content_area, openAppPendingIntent)

            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                createActionPendingIntent(context, ACTION_WIDGET_TOGGLE, 101)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                createActionPendingIntent(context, ACTION_WIDGET_NEXT, 102)
            )
            if (!isCompact) {
                views.setOnClickPendingIntent(
                    R.id.widget_btn_stop,
                    createActionPendingIntent(context, ACTION_WIDGET_STOP, 103)
                )
            }

            return views
        }

        private fun widgetBgResForTheme(themeId: String): Int = when (themeId) {
            AmberCrtPalette.id -> R.drawable.widget_bg_amber_crt
            IcePalette.id -> R.drawable.widget_bg_ice
            SolarizedPalette.id -> R.drawable.widget_bg_solarized
            NewsprintPalette.id -> R.drawable.widget_bg_newsprint
            AiSlopPalette.id -> R.drawable.widget_bg_ai_slop
            else -> R.drawable.widget_bg_midnight
        }

        private fun playBtnBgResForTheme(themeId: String): Int = when (themeId) {
            AmberCrtPalette.id -> R.drawable.widget_play_btn_amber_crt
            IcePalette.id -> R.drawable.widget_play_btn_ice
            SolarizedPalette.id -> R.drawable.widget_play_btn_solarized
            NewsprintPalette.id -> R.drawable.widget_play_btn_newsprint
            AiSlopPalette.id -> R.drawable.widget_play_btn_ai_slop
            else -> R.drawable.widget_play_btn_midnight
        }

        private fun createActionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, PianobarWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        @VisibleForTesting
        internal fun createRoundedWidgetBitmap(
            source: Bitmap,
            targetPx: Int = WIDGET_ART_PX,
            cornerRadiusRatio: Float = 0.16f,
            themeId: String = PianobarThemes.DEFAULT_ID
        ): Bitmap {
            return PianobarArtworkRenderer.frameArtworkForTheme(
                source = source,
                palette = PianobarThemes.fromId(themeId),
                targetPx = targetPx,
                cornerRadiusRatio = cornerRadiusRatio
            )
        }

        @VisibleForTesting
        internal fun clearArtworkCacheForTesting() {
            synchronized(cacheLock) {
                rawArtworkCache.clear()
                cachedThemedArtwork = null
                lastRenderKey = null
                inFlightArtworkUrl = null
                failedArtworkFetch = null
                latestRenderGeneration = 0L
            }
        }

        @VisibleForTesting
        internal fun getCachedRawArtworkForTesting(url: String): Bitmap? {
            return synchronized(cacheLock) {
                cachedRawArtworkForLocked(url)
            }
        }

        @VisibleForTesting
        internal fun getLastRenderedArtworkStateForTesting(): Pair<String, Boolean>? {
            return synchronized(cacheLock) {
                cachedThemedArtwork?.let { it.url to it.hasRawArtwork }
            }
        }
    }
}
