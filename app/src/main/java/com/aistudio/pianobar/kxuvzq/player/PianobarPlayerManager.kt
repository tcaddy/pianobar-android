package com.aistudio.pianobar.kxuvzq.player

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.aistudio.pianobar.kxuvzq.AppStrings
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.cast.CastSdkTransport
import com.aistudio.pianobar.kxuvzq.cast.CastTransport
import com.aistudio.pianobar.kxuvzq.data.PianobarPreferences
import com.aistudio.pianobar.kxuvzq.data.StationRepository
import com.aistudio.pianobar.kxuvzq.model.LogType
import com.aistudio.pianobar.kxuvzq.model.PianobarLog
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.model.PlaylistCachePolicy
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.pandora.PandoraApiClient
import com.aistudio.pianobar.kxuvzq.pandora.PandoraAuthResult
import com.aistudio.pianobar.kxuvzq.pandora.PandoraResult
import com.aistudio.pianobar.kxuvzq.service.PianobarPlaybackService
import com.aistudio.pianobar.kxuvzq.widget.PianobarWidgetProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

class PianobarPlayerManager internal constructor(
    private val pandoraApiClient: PandoraApiClient =
        PandoraApiClient(),
    private val engineFactory: () -> PlaybackEngine = { AndroidPlaybackEngine() },
    private val stallTimeoutMs: Long = STREAM_TIMEOUT_MS,
    private val endOfTrackStallMs: Long = END_OF_TRACK_STALL_MS,
    private val pollIntervalMs: Long = PROGRESS_POLL_INTERVAL_MS,
    private val recoveryDelaysMs: LongArray = DEFAULT_RECOVERY_DELAYS_MS,
    private val errorRetryDelayMs: Long = ERROR_RETRY_DELAY_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val castTransportOverride: CastTransport? = null,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main
) {

    private val scope = CoroutineScope(mainDispatcher + Job())
    private var castTransport: CastTransport? = null
    private var playbackEngine: PlaybackEngine? = null
    private var progressJob: Job? = null
    private var streamWatchdogJob: Job? = null
    private var bufferingWatchdogJob: Job? = null
    private var networkRecoveryJob: Job? = null
    private var recoveryJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var appContext: Context? = null
    private var preferences: PianobarPreferences? = null

    private val _stations = MutableStateFlow<List<Station>>(StationRepository.defaultStations)
    val stations: StateFlow<List<Station>> = _stations.asStateFlow()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<PianobarLog>>(emptyList())
    val logs: StateFlow<List<PianobarLog>> = _logs.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    // Live FIFO track queue per station token/id (matching pianobar's linked-list playlist)
    private val stationPlaylistQueues = mutableMapOf<String, ArrayDeque<Track>>()
    private var isFetchingPlaylist = false
    private var playlistFetchJob: Job? = null
    private var activeFetchStationId: String? = null
    private var pendingAutoPlayForStationId: String? = null
    private var activePlaylistFetchToken: Long = 0L

    // Network failure & expired playlist detection state
    private var currentPlaybackAttemptId: Long = 0L
    private var consecutivePlaybackFailures: Int = 0
    private var hasTriedFreshPlaylistInFailureStreak: Boolean = false
    private var autoRecoveryRoundsUsed: Int = 0
    @Volatile
    private var networkInvalidatedPlaylist: Boolean = false
    @Volatile
    private var waitingForNetworkRecovery: Boolean = false
    private var needsInitialLoginSync: Boolean = false
    private var pendingLoginUser: String? = null
    private var pendingLoginPass: String? = null
    private var pendingLoginHq: Boolean = true

    // Callbacks for service synchronization
    var onStateChanged: ((PlayerState) -> Unit)? = null

    internal var audioFocusCoordinator: AudioFocusCoordinator? = null

    @Volatile
    private var startWhenPreparedForAttempt: Boolean = true

    @Volatile
    private var isCurrentPlayerPrepared: Boolean = false

    @Volatile
    private var pausedByUserOrInterruption: Boolean = false

    private var transitionWakeLock: PowerManager.WakeLock? = null

    init {
        castTransportOverride?.let {
            castTransport = it
            attachCastTransport(it)
        }
    }

    private fun attachCastTransport(transport: CastTransport) {
        transport.setListener(object : CastTransport.Listener {
            override fun onCastConnected(deviceName: String?) = handleCastConnected(deviceName)
            override fun onCastDisconnected() = handleCastDisconnected()
            override fun onRemoteTrackEnded() {
                if (_state.value.isCasting) skipNext()
            }
        })
    }

    private fun handleCastConnected(deviceName: String?) {
        val snapshot = _state.value
        if (snapshot.isCasting) return
        val label = deviceName?.takeIf { it.isNotBlank() } ?: tr(R.string.cast_default_device)
        val track = snapshot.currentTrack
        val wasActive = snapshot.isPlaying || snapshot.isBuffering || playbackEngine?.isPlaying == true
        val position = playbackEngine?.currentPositionMs ?: _positionMs.value
        val shouldPlay = wasActive && !pausedByUserOrInterruption

        pausedByUserOrInterruption = !shouldPlay
        startWhenPreparedForAttempt = shouldPlay
        audioFocusCoordinator?.clearPendingAutoResume()
        audioFocusCoordinator?.abandonFocus()
        releaseTransitionWakeLock()
        stopPlayback()

        if (track != null) {
            castTransport?.load(track, position.coerceAtLeast(0L), shouldPlay)
        }
        _state.update {
            it.copy(
                isCasting = true,
                castDeviceName = label,
                isPlaying = track != null && shouldPlay,
                isBuffering = false,
                durationMs = track?.durationMs ?: it.durationMs
            )
        }
        if (track != null) {
            _positionMs.value = position.coerceAtLeast(0L)
        }
        addLog("[c]", tr(R.string.log_cast_connected, label), LogType.INFO)
        notifyState()
        if (track != null && shouldPlay) {
            startProgressTracker(currentPlaybackAttemptId, track)
        }
    }

    private fun handleCastDisconnected() {
        val snapshot = _state.value
        if (!snapshot.isCasting) return
        val track = snapshot.currentTrack
        val wasActive = snapshot.isPlaying || snapshot.isBuffering
        val position = _positionMs.value

        _state.update { it.copy(isCasting = false, castDeviceName = null, isPlaying = false, isBuffering = false) }
        stopPlayback()
        addLog("[c]", tr(R.string.log_cast_disconnected), LogType.INFO)
        if (track != null && wasActive && !pausedByUserOrInterruption) {
            playTrack(track, reuseExistingFocus = true, startPositionMs = position)
        } else {
            notifyState()
        }
    }

    private fun playTrackOnCast(track: Track) {
        recoveryJob?.cancel()
        recoveryJob = null
        stopPlayback()
        val attemptId = currentPlaybackAttemptId
        pausedByUserOrInterruption = false
        startWhenPreparedForAttempt = true
        isCurrentPlayerPrepared = false

        if (!PianobarPlaybackService.isRunning) {
            appContext?.let { PianobarPlaybackService.start(it) }
        }
        _positionMs.value = 0L
        _state.update {
            it.copy(
                currentTrack = track,
                isBuffering = false,
                isPlaying = true,
                durationMs = track.durationMs,
                isExplaining = false,
                explainError = null
            )
        }
        addLog(
            "[c]",
            tr(
                R.string.log_casting,
                track.title,
                track.artist,
                _state.value.castDeviceName ?: tr(R.string.cast_default_device)
            ),
            LogType.PLAYING
        )
        castTransport?.load(track, 0L, true)
        startProgressTracker(attemptId, track)
        _state.update { current ->
            val updatedHistory = listOf(track) + current.history.filter { it.id != track.id }
            current.copy(history = updatedHistory.take(50))
        }
        notifyState()
    }

    fun initialize(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            val prefs = PianobarPreferences(context.applicationContext)
            preferences = prefs

            if (audioFocusCoordinator == null) {
                audioFocusCoordinator = AudioFocusCoordinator(
                    context = context.applicationContext,
                    isPlaybackActiveOrBuffering = {
                        _state.value.isPlaying ||
                            _state.value.isBuffering ||
                            try {
                                playbackEngine?.isPlaying == true
                            } catch (_: Exception) {
                                false
                            }
                    },
                    onPauseRequired = { reason, permanent ->
                        pauseForInterruption(reason = reason, abandonFocus = permanent)
                    },
                    onDuckChanged = { ducked ->
                        setVolumeForDucking(ducked)
                    },
                    onAutoResumeAllowed = {
                        resumeAfterBriefInterruption()
                    }
                ).also { it.registerListeners() }
            }

            val savedUser = prefs.username
            val savedPass = prefs.password
            val credentialError = prefs.credentialError
            val isUserLoggedIn = prefs.isLoggedIn && savedUser.isNotBlank()
            val isHq = prefs.isHighQualityAudio
            val themeId = prefs.themeId

            _state.update {
                it.copy(
                    userEmail = savedUser,
                    isUserLoggedIn = isUserLoggedIn,
                    isHighQualityAudio = isHq,
                    themeId = themeId,
                    error = credentialError ?: it.error
                )
            }

            addLog("[i]", tr(R.string.log_initialized), LogType.INFO)
            if (!credentialError.isNullOrBlank()) {
                addLog("[!]", credentialError, LogType.WARNING)
            }
            registerNetworkMonitor(context.applicationContext)

            if (castTransport == null && castTransportOverride == null) {
                try {
                    val transport = CastSdkTransport(context.applicationContext)
                    castTransport = transport
                    attachCastTransport(transport)
                } catch (e: Exception) {
                    Log.w("PianobarPlayer", "Chromecast unavailable: ${e.message}")
                }
            }

            if (isUserLoggedIn && savedPass.isNotBlank()) {
                addLog("[i]", tr(R.string.log_auth_stored, savedUser), LogType.INFO)
                saveAndLoginAccount(savedUser, savedPass, isHq)
            } else {
                addLog("[?]", tr(R.string.log_no_credentials), LogType.PROMPT)
            }

            restoreSleepTimer(prefs)
        }
    }

    private fun registerNetworkMonitor(context: Context) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.i("PianobarPlayer", "Network interface available / re-established. Invalidating cached playlist & resetting HTTP pool.")
                    networkInvalidatedPlaylist = true
                    pandoraApiClient.resetNetworkConnections()

                    scope.launch {
                        networkRecoveryJob?.cancel()
                        networkRecoveryJob = scope.launch {
                            // Brief delay so Android routing table and DNS settle after VPN/Tailscale toggle
                            delay(600L)
                            if (needsInitialLoginSync && !pendingLoginUser.isNullOrBlank() && !pendingLoginPass.isNullOrBlank()) {
                                addLog("[#]", tr(R.string.log_network_auth_retry), LogType.INFO)
                                saveAndLoginAccount(pendingLoginUser!!, pendingLoginPass!!, pendingLoginHq)
                                return@launch
                            }
                            val shouldAutoRecover = _state.value.isUserLoggedIn &&
                                !_state.value.isPlaying &&
                                !pausedByUserOrInterruption &&
                                (waitingForNetworkRecovery || _state.value.isBuffering) &&
                                (audioFocusCoordinator?.isCallOrCommunicationActive() != true)
                            if (shouldAutoRecover) {
                                recoveryJob?.cancel()
                                recoveryJob = null
                                waitingForNetworkRecovery = false
                                consecutivePlaybackFailures = 0
                                hasTriedFreshPlaylistInFailureStreak = false
                                autoRecoveryRoundsUsed = 0
                                val station = _state.value.currentStation ?: _stations.value.firstOrNull()
                                if (station != null) {
                                    stopPlayback()
                                    stationPlaylistQueues[station.id]?.clear()
                                    networkInvalidatedPlaylist = false
                                    addLog("[#]", tr(R.string.log_network_playlist_retry, station.name), LogType.INFO)
                                    fetchPlaylistAndPlay(station, autoPlay = true)
                                }
                            }
                        }
                    }
                }

                override fun onLost(network: Network) {
                    Log.w("PianobarPlayer", "Network lost. Marking cached playlists for refresh.")
                    networkInvalidatedPlaylist = true
                    pandoraApiClient.resetNetworkConnections()
                }
            })
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "Could not register network callback: ${e.message}")
        }
    }

    private fun tr(id: Int, vararg args: Any): String = AppStrings.get(id, *args)

    fun addLog(prefix: String, message: String, type: LogType) {
        val log = PianobarLog(
            timestampMs = clockMs(),
            prefix = prefix,
            message = message,
            type = type
        )
        _logs.update { (it + log).takeLast(100) }
    }

    private fun notifyState() {
        val currentState = _state.value
        onStateChanged?.invoke(currentState)
        appContext?.let {
            PianobarWidgetProvider.updateIfStateChanged(it, currentState)
        }
    }

    private fun clearExpiredOrInvalidatedQueue(stationId: String): Boolean {
        val queue = stationPlaylistQueues[stationId] ?: return false
        if (queue.isEmpty()) return false

        if (networkInvalidatedPlaylist) {
            queue.clear()
            networkInvalidatedPlaylist = false
            return true
        }

        var removedAny = false
        val nowMs = clockMs()
        while (queue.isNotEmpty() && PlaylistCachePolicy.isTrackExpired(queue.first(), nowMs = nowMs)) {
            queue.removeFirst()
            removedAny = true
        }
        return removedAny && queue.isEmpty()
    }

    fun selectStation(station: Station, autoPlay: Boolean = true) {
        addLog("[s]", tr(R.string.log_selected_station, station.name, station.genre), LogType.COMMAND)
        recoveryJob?.cancel()
        recoveryJob = null
        stopPlayback()
        pausedByUserOrInterruption = !autoPlay
        consecutivePlaybackFailures = 0
        hasTriedFreshPlaylistInFailureStreak = false
        autoRecoveryRoundsUsed = 0
        waitingForNetworkRecovery = false
        preferences?.lastStationId = station.id

        val queue = stationPlaylistQueues.getOrPut(station.id) { ArrayDeque() }
        val clearedExpired = clearExpiredOrInvalidatedQueue(station.id)
        if (clearedExpired) {
            addLog("[i]", tr(R.string.log_cached_playlist_expired_station, station.name), LogType.INFO)
        }

        _state.update {
            it.copy(
                currentStation = station,
                currentTrack = null,
                isBuffering = true,
                isExplaining = false,
                explainError = null
            )
        }
        notifyState()

        if (queue.isNotEmpty()) {
            val firstTrack = queue.removeFirst()
            _positionMs.value = 0L
            _state.update {
                it.copy(
                    currentStation = station,
                    currentTrack = firstTrack,
                    isBuffering = false,
                    durationMs = firstTrack.durationMs,
                    isExplaining = false,
                    explainError = null
                )
            }
            notifyState()
            if (autoPlay) playTrack(firstTrack, reuseExistingFocus = false)
            // Pre-fetch if queue is low
            checkAndReplenishPlaylist(station.id)
            return
        }

        // Queue is empty: fetch initial batch from Pandora
        fetchPlaylistAndPlay(station, autoPlay = autoPlay)
    }

    private fun fetchPlaylistAndPlay(station: Station, autoPlay: Boolean) {
        if (!_state.value.isUserLoggedIn) return
        if (autoPlay) {
            pausedByUserOrInterruption = false
            acquireTransitionWakeLock()
        }
        if (isFetchingPlaylist) {
            if (activeFetchStationId == station.id) {
                if (autoPlay) {
                    pendingAutoPlayForStationId = station.id
                    _state.update { it.copy(isBuffering = true) }
                    notifyState()
                }
                return
            }
            playlistFetchJob?.cancel()
            playlistFetchJob = null
            isFetchingPlaylist = false
        }

        val fetchToken = ++activePlaylistFetchToken
        isFetchingPlaylist = true
        activeFetchStationId = station.id
        pendingAutoPlayForStationId = if (autoPlay) station.id else null
        _state.update { it.copy(isBuffering = true) }
        notifyState()

        addLog("[i]", tr(R.string.log_receiving_playlist, station.name), LogType.INFO)
        playlistFetchJob = scope.launch {
            try {
                var liveTracks: List<Track> = emptyList()
                var lastError: Exception? = null
                val maxAttempts = if (autoPlay) 3 else 1

                for (attempt in 0 until maxAttempts) {
                    if (!isActive) return@launch
                    if (autoPlay && (pausedByUserOrInterruption || audioFocusCoordinator?.isCallOrCommunicationActive() == true)) {
                        break
                    }
                    try {
                        when (
                            val playlistResult = pandoraApiClient.fetchStationPlaylist(
                                station.id,
                                highQuality = _state.value.isSubscriber && _state.value.isHighQualityAudio
                            )
                        ) {
                            is PandoraResult.Success -> {
                                liveTracks = playlistResult.value
                                lastError = null
                            }
                            is PandoraResult.Failure -> {
                                lastError = Exception(playlistResult.detail)
                                if (playlistResult is PandoraResult.Failure.Network) {
                                    pandoraApiClient.resetNetworkConnections()
                                }
                            }
                        }
                        if (liveTracks.isNotEmpty()) break
                    } catch (e: Exception) {
                        lastError = e
                        Log.w("PianobarPlayer", "Playlist fetch attempt ${attempt + 1} failed: ${e.message}")
                        pandoraApiClient.resetNetworkConnections()
                    }
                    if (attempt < maxAttempts - 1 && autoPlay && !pausedByUserOrInterruption) {
                        delay(1_500L)
                    }
                }

                val queue = stationPlaylistQueues.getOrPut(station.id) { ArrayDeque() }
                queue.addAll(liveTracks)

                if (queue.isNotEmpty()) {
                    waitingForNetworkRecovery = false
                    networkInvalidatedPlaylist = false
                    val shouldPlayNow = (autoPlay || pendingAutoPlayForStationId == station.id) && !pausedByUserOrInterruption
                    val nextTrack = queue.removeFirst()
                    _positionMs.value = 0L
                    _state.update {
                        it.copy(
                            currentStation = station,
                            currentTrack = nextTrack,
                            isBuffering = false,
                            durationMs = nextTrack.durationMs
                        )
                    }
                    addLog("[#]", tr(R.string.log_loaded_tracks, liveTracks.size), LogType.INFO)
                    notifyState()
                    if (shouldPlayNow) {
                        playTrack(nextTrack, reuseExistingFocus = true)
                    } else {
                        releaseTransitionWakeLock()
                    }
                } else {
                    val shouldRetryLater = (autoPlay || pendingAutoPlayForStationId == station.id) && !pausedByUserOrInterruption
                    waitingForNetworkRecovery = shouldRetryLater
                    networkInvalidatedPlaylist = true
                    if (lastError != null) {
                        addLog("[!]", tr(R.string.log_network_error_playlist, lastError.message ?: tr(R.string.network_error)), LogType.WARNING)
                    } else {
                        addLog("[!]", tr(R.string.log_could_not_load, station.name), LogType.WARNING)
                    }
                    _state.update { it.copy(isBuffering = false, isPlaying = false) }
                    notifyState()
                    releaseTransitionWakeLock()
                    if (shouldRetryLater) {
                        scheduleAutomaticRecovery(station)
                    }
                }
            } finally {
                if (activePlaylistFetchToken == fetchToken) {
                    isFetchingPlaylist = false
                    if (activeFetchStationId == station.id) {
                        activeFetchStationId = null
                        pendingAutoPlayForStationId = null
                    }
                }
            }
        }
    }

    private fun checkAndReplenishPlaylist(stationId: String) {
        val queue = stationPlaylistQueues[stationId] ?: return
        if (queue.size <= 2 && !isFetchingPlaylist && _state.value.isUserLoggedIn) {
            val fetchToken = ++activePlaylistFetchToken
            isFetchingPlaylist = true
            activeFetchStationId = stationId
            playlistFetchJob = scope.launch {
                try {
                    val moreTracks = when (
                        val replenish = pandoraApiClient.fetchStationPlaylist(
                            stationId,
                            highQuality = _state.value.isSubscriber && _state.value.isHighQualityAudio
                        )
                    ) {
                        is PandoraResult.Success -> replenish.value
                        is PandoraResult.Failure -> {
                            Log.w("PianobarPlayer", "Replenish error: ${replenish.detail}")
                            emptyList()
                        }
                    }
                    if (moreTracks.isNotEmpty()) {
                        queue.addAll(moreTracks)
                        addLog("[i]", tr(R.string.log_replenished, moreTracks.size), LogType.INFO)
                    }
                    if (pendingAutoPlayForStationId == stationId && !pausedByUserOrInterruption) {
                        pendingAutoPlayForStationId = null
                        val station = _state.value.currentStation
                        if (queue.isNotEmpty()) {
                            val nextTrack = queue.removeFirst()
                            _positionMs.value = 0L
                            _state.update {
                                it.copy(
                                    currentTrack = nextTrack,
                                    isBuffering = false,
                                    durationMs = nextTrack.durationMs
                                )
                            }
                            notifyState()
                            playTrack(nextTrack, reuseExistingFocus = true)
                        } else if (station != null && station.id == stationId) {
                            isFetchingPlaylist = false
                            activeFetchStationId = null
                            fetchPlaylistAndPlay(station, autoPlay = true)
                            return@launch
                        }
                    }
                } catch (e: Exception) {
                    Log.w("PianobarPlayer", "Replenish error: ${e.message}")
                    if (pendingAutoPlayForStationId == stationId && !pausedByUserOrInterruption) {
                        pendingAutoPlayForStationId = null
                        val station = _state.value.currentStation
                        if (station != null && station.id == stationId) {
                            isFetchingPlaylist = false
                            activeFetchStationId = null
                            fetchPlaylistAndPlay(station, autoPlay = true)
                            return@launch
                        }
                    }
                } finally {
                    if (activePlaylistFetchToken == fetchToken) {
                        isFetchingPlaylist = false
                        if (activeFetchStationId == stationId) {
                            activeFetchStationId = null
                        }
                    }
                }
            }
        }
    }

    fun playTrack(track: Track, reuseExistingFocus: Boolean = false, startPositionMs: Long = 0L) {
        if (_state.value.isCasting) {
            playTrackOnCast(track)
            return
        }
        recoveryJob?.cancel()
        recoveryJob = null
        stopPlayback()
        val attemptId = currentPlaybackAttemptId
        var isPreparedForAttempt = false

        if (!canAcquirePlaybackFocus(reuseExistingFocus = reuseExistingFocus)) {
            pausedByUserOrInterruption = true
            startWhenPreparedForAttempt = false
            releaseTransitionWakeLock()
            _positionMs.value = startPositionMs
            _state.update {
                it.copy(
                    currentTrack = track,
                    isBuffering = false,
                    isPlaying = false,
                    durationMs = track.durationMs,
                    isExplaining = false,
                    explainError = null
                )
            }
            notifyState()
            return
        }

        acquireTransitionWakeLock()
        pausedByUserOrInterruption = false
        startWhenPreparedForAttempt = true
        isCurrentPlayerPrepared = false

        if (!PianobarPlaybackService.isRunning) {
            appContext?.let { PianobarPlaybackService.start(it) }
        }
        _positionMs.value = startPositionMs
        _state.update {
            it.copy(
                currentTrack = track,
                isBuffering = true,
                isPlaying = false,
                durationMs = track.durationMs,
                isExplaining = false,
                explainError = null
            )
        }
        notifyState()

        val activeStation = _state.value.currentStation
        addLog(
            "[#]",
            if (activeStation != null) {
                tr(R.string.log_station_line, activeStation.name, activeStation.id)
            } else {
                tr(R.string.log_no_station)
            },
            LogType.INFO
        )
        addLog("[#]", tr(R.string.log_now_playing_line, track.title, track.artist, track.album), LogType.PLAYING)
        addLog("[i]", tr(R.string.log_stream_info, track.audioBitrate, track.id), LogType.INFO)

        // Watchdog: if PlaybackEngine stalls while preparing, abort and skip/refresh
        streamWatchdogJob = scope.launch {
            delay(stallTimeoutMs)
            if (isActive && attemptId == currentPlaybackAttemptId && !isPreparedForAttempt) {
                Log.w("PianobarPlayer", "Stream prepare timeout for \"${track.title}\"")
                addLog("[!]", tr(R.string.log_stream_timeout, track.title), LogType.WARNING)
                handleStreamFailure(track, tr(R.string.reason_prepare_timeout), attemptId)
            }
        }

        try {
            val player = engineFactory()
            playbackEngine = player
            player.setDataSourceAndPrepare(
                context = appContext,
                streamUrl = track.streamUrl,
                onPrepared = {
                    if (attemptId != currentPlaybackAttemptId) return@setDataSourceAndPrepare
                    isPreparedForAttempt = true
                    isCurrentPlayerPrepared = true
                    streamWatchdogJob?.cancel()
                    waitingForNetworkRecovery = false

                    if (!startWhenPreparedForAttempt || !isPlaybackPermittedNow()) {
                        releaseTransitionWakeLock()
                        _state.update {
                            it.copy(
                                isBuffering = false,
                                isPlaying = false,
                                durationMs = if (player.durationMs > 0) player.durationMs else track.durationMs
                            )
                        }
                        notifyState()
                        addLog("[!]", tr(R.string.log_prepared_while_paused), LogType.WARNING)
                        return@setDataSourceAndPrepare
                    }

                    _state.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = true,
                            durationMs = if (player.durationMs > 0) player.durationMs else track.durationMs
                        )
                    }
                    player.start()
                    if (startPositionMs > 0L) {
                        try {
                            player.seekTo(startPositionMs)
                        } catch (e: Exception) {
                            Log.w("PianobarPlayer", "Resume seek error: ${e.message}")
                        }
                    }
                    releaseTransitionWakeLock()
                    startProgressTracker(attemptId, track)
                    notifyState()
                    addLog("[#]", tr(R.string.log_started_streaming), LogType.INFO)
                },
                onBufferingChanged = { buffering ->
                    if (attemptId != currentPlaybackAttemptId) return@setDataSourceAndPrepare
                    if (buffering) {
                        _state.update { it.copy(isBuffering = true) }
                        notifyState()
                        bufferingWatchdogJob?.cancel()
                        bufferingWatchdogJob = scope.launch {
                            delay(stallTimeoutMs)
                            if (isActive && attemptId == currentPlaybackAttemptId && _state.value.isBuffering) {
                                Log.w("PianobarPlayer", "Buffering stall timeout for \"${track.title}\"")
                                addLog("[!]", tr(R.string.log_stream_stalled_buffering, track.title), LogType.WARNING)
                                handleStreamFailure(track, tr(R.string.reason_buffering_stall), attemptId)
                            }
                        }
                    } else {
                        bufferingWatchdogJob?.cancel()
                        _state.update { it.copy(isBuffering = false) }
                        notifyState()
                    }
                },
                onCompletion = {
                    if (attemptId != currentPlaybackAttemptId) return@setDataSourceAndPrepare
                    consecutivePlaybackFailures = 0
                    hasTriedFreshPlaylistInFailureStreak = false
                    autoRecoveryRoundsUsed = 0
                    addLog("[i]", tr(R.string.log_track_finished), LogType.INFO)
                    skipNext()
                },
                onError = { what, extra ->
                    if (attemptId != currentPlaybackAttemptId) return@setDataSourceAndPrepare
                    Log.e("PianobarPlayer", "Playback error: what=$what, extra=$extra")
                    addLog("[!]", tr(R.string.log_streaming_error, what, extra, track.title), LogType.WARNING)
                    releaseCurrentEngineOnly()
                    _state.update { it.copy(isBuffering = false, isPlaying = false) }
                    notifyState()
                    if (pausedByUserOrInterruption) {
                        releaseTransitionWakeLock()
                    } else {
                        scope.launch {
                            delay(errorRetryDelayMs)
                            if (isActive && attemptId == currentPlaybackAttemptId && !pausedByUserOrInterruption) {
                                handleStreamFailure(track, tr(R.string.reason_media_player_error, what, extra), attemptId)
                            }
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Log.e("PianobarPlayer", "Failed to start media player", e)
            addLog("[!]", tr(R.string.log_player_init_error, e.message.orEmpty()), LogType.WARNING)
            handleStreamFailure(track, tr(R.string.reason_player_init_error, e.message.orEmpty()), attemptId)
        }

        // Add to history
        _state.update { current ->
            val updatedHistory = listOf(track) + current.history.filter { it.id != track.id }
            current.copy(history = updatedHistory.take(50))
        }
    }

    private fun handleStreamFailure(failedTrack: Track, reason: String, attemptId: Long) {
        if (attemptId != currentPlaybackAttemptId) return
        stopPlayback()
        _state.update { it.copy(isBuffering = false, isPlaying = false) }
        notifyState()
        if (pausedByUserOrInterruption) {
            releaseTransitionWakeLock()
            return
        }

        consecutivePlaybackFailures++
        val station = _state.value.currentStation ?: _stations.value.firstOrNull()
        if (station == null) {
            releaseTransitionWakeLock()
            return
        }
        val queue = stationPlaylistQueues.getOrPut(station.id) { ArrayDeque() }

        // Prune any time-expired tracks from the cached queue
        val nowMs = clockMs()
        while (queue.isNotEmpty() && PlaylistCachePolicy.isTrackExpired(queue.first(), nowMs = nowMs)) {
            queue.removeFirst()
        }

        if (hasTriedFreshPlaylistInFailureStreak && consecutivePlaybackFailures >= 3) {
            waitingForNetworkRecovery = true
            networkInvalidatedPlaylist = true
            releaseTransitionWakeLock()
            addLog("[!]", tr(R.string.log_stream_failed_recovery, reason), LogType.WARNING)
            scheduleAutomaticRecovery(station)
            return
        }

        // Detect when cached playlist is stale/expired:
        // - Network changed/dropped since fetch, OR
        // - Queue was expired/emptied, OR
        // - 2 consecutive tracks failed (proving the cached batch URLs are dead)
        val shouldInvalidateCache = networkInvalidatedPlaylist || queue.isEmpty() || consecutivePlaybackFailures >= 2

        if (shouldInvalidateCache && !hasTriedFreshPlaylistInFailureStreak) {
            if (queue.isNotEmpty()) {
                addLog("[!]", tr(R.string.log_cached_stale_discard, reason, queue.size), LogType.WARNING)
            } else {
                addLog("[!]", tr(R.string.log_request_fresh_after_failure, reason), LogType.WARNING)
            }
            queue.clear()
            networkInvalidatedPlaylist = false
            hasTriedFreshPlaylistInFailureStreak = true
            pandoraApiClient.resetNetworkConnections()
            fetchPlaylistAndPlay(station, autoPlay = true)
        } else if (queue.isNotEmpty()) {
            val nextTrack = queue.removeFirst()
            addLog("[n]", tr(R.string.log_skip_failed_track, nextTrack.title), LogType.COMMAND)
            playTrack(nextTrack, reuseExistingFocus = true)
            checkAndReplenishPlaylist(station.id)
        } else {
            waitingForNetworkRecovery = true
            networkInvalidatedPlaylist = true
            releaseTransitionWakeLock()
            addLog("[!]", tr(R.string.log_no_playable_tracks, reason), LogType.WARNING)
            scheduleAutomaticRecovery(station)
        }
    }

    private fun scheduleAutomaticRecovery(station: Station) {
        if (pausedByUserOrInterruption || autoRecoveryRoundsUsed >= recoveryDelaysMs.size) {
            return
        }
        val delayMs = recoveryDelaysMs[autoRecoveryRoundsUsed]
        autoRecoveryRoundsUsed++
        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            delay(delayMs)
            if (!isActive) return@launch
            val canRecover = _state.value.isUserLoggedIn &&
                !_state.value.isPlaying &&
                !pausedByUserOrInterruption &&
                waitingForNetworkRecovery &&
                audioFocusCoordinator?.isCallOrCommunicationActive() != true
            if (!canRecover) return@launch

            val activeStation = _state.value.currentStation ?: station
            addLog("[#]", tr(R.string.log_auto_recovering, activeStation.name), LogType.INFO)
            consecutivePlaybackFailures = 0
            hasTriedFreshPlaylistInFailureStreak = false
            stationPlaylistQueues[activeStation.id]?.clear()
            networkInvalidatedPlaylist = false
            pandoraApiClient.resetNetworkConnections()
            fetchPlaylistAndPlay(activeStation, autoPlay = true)
        }
    }

    private fun acquireTransitionWakeLock() {
        val context = appContext ?: return
        try {
            val wl = transitionWakeLock ?: (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pianobar:TrackTransition")
                ?.apply { setReferenceCounted(false) }
                ?.also { transitionWakeLock = it }
            if (wl != null && !wl.isHeld) {
                wl.acquire(25_000L)
            }
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "WakeLock acquire skipped: ${e.message}")
        }
    }

    private fun releaseTransitionWakeLock() {
        try {
            transitionWakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "WakeLock release skipped: ${e.message}")
        }
    }

    private fun canAcquirePlaybackFocus(reuseExistingFocus: Boolean = false): Boolean {
        val coordinator = audioFocusCoordinator ?: return true
        if (coordinator.acquireFocusForPlayback(reuseExistingFocus = reuseExistingFocus)) {
            return true
        }
        addLog("[!]", tr(R.string.log_blocked_playback), LogType.WARNING)
        return false
    }

    private fun isPlaybackPermittedNow(): Boolean {
        val coordinator = audioFocusCoordinator ?: return true
        return coordinator.isPlaybackPermittedNow()
    }

    private fun setVolumeForDucking(ducked: Boolean) {
        val volume = if (ducked) 0.25f else 1.0f
        try {
            playbackEngine?.setVolume(volume, volume)
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "Volume ducking error: ${e.message}")
        }
    }

    private fun resumeAfterBriefInterruption() {
        if (!_state.value.isPlaying && pausedByUserOrInterruption) {
            if (_state.value.currentTrack != null || _state.value.currentStation != null) {
                play()
            }
        }
    }

    fun pauseForInterruption(reason: String, abandonFocus: Boolean = false) {
        val wasPlayingOrBuffering = _state.value.isPlaying ||
            _state.value.isBuffering ||
            try {
                playbackEngine?.isPlaying == true
            } catch (_: Exception) {
                false
            }
        pausedByUserOrInterruption = true
        startWhenPreparedForAttempt = false
        waitingForNetworkRecovery = false
        recoveryJob?.cancel()
        recoveryJob = null
        streamWatchdogJob?.cancel()
        streamWatchdogJob = null
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
        releaseTransitionWakeLock()
        if (abandonFocus) {
            audioFocusCoordinator?.abandonFocus()
        }
        try {
            playbackEngine?.let {
                if (it.isPlaying) {
                    it.pause()
                }
            }
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "Pause on interruption error: ${e.message}")
        }
        if (wasPlayingOrBuffering) {
            _state.update { s -> s.copy(isPlaying = false, isBuffering = false) }
            notifyState()
            addLog("[!]", reason, LogType.WARNING)
        }
    }

    fun pauseFromBecomingNoisy() {
        if (_state.value.isCasting) return
        audioFocusCoordinator?.clearPendingAutoResume()
        pauseForInterruption(
            reason = tr(R.string.reason_becoming_noisy),
            abandonFocus = true
        )
    }

    fun onServiceDestroyed() {
        if (!_state.value.isPlaying) {
            audioFocusCoordinator?.abandonFocus()
        }
    }

    fun togglePlayPause() {
        if (needsInitialLoginSync && !pendingLoginUser.isNullOrBlank() && !pendingLoginPass.isNullOrBlank()) {
            saveAndLoginAccount(pendingLoginUser!!, pendingLoginPass!!, pendingLoginHq)
            return
        }
        val player = playbackEngine
        if (player != null) {
            try {
                if (player.isPlaying || _state.value.isPlaying) {
                    pause()
                } else {
                    play()
                }
            } catch (e: Exception) {
                Log.w("PianobarPlayer", "Toggle play error: ${e.message}")
                _state.value.currentTrack?.let { playTrack(it) }
            }
        } else if (_state.value.isPlaying || _state.value.isBuffering) {
            pause()
        } else {
            play()
        }
    }

    fun play() {
        if (needsInitialLoginSync && !pendingLoginUser.isNullOrBlank() && !pendingLoginPass.isNullOrBlank()) {
            saveAndLoginAccount(pendingLoginUser!!, pendingLoginPass!!, pendingLoginHq)
            return
        }
        if (_state.value.isCasting) {
            recoveryJob?.cancel()
            recoveryJob = null
            autoRecoveryRoundsUsed = 0
            pausedByUserOrInterruption = false
            startWhenPreparedForAttempt = true
            val track = _state.value.currentTrack
            if (track != null) {
                castTransport?.play()
                _state.update { it.copy(isPlaying = true, isBuffering = false) }
                startProgressTracker(currentPlaybackAttemptId, track)
                notifyState()
                addLog("[p]", tr(R.string.log_cast_resumed), LogType.COMMAND)
            } else {
                val station = _state.value.currentStation ?: _stations.value.firstOrNull()
                if (station != null) {
                    waitingForNetworkRecovery = false
                    clearExpiredOrInvalidatedQueue(station.id)
                    fetchPlaylistAndPlay(station, autoPlay = true)
                }
            }
            return
        }
        if (!canAcquirePlaybackFocus()) {
            pausedByUserOrInterruption = true
            startWhenPreparedForAttempt = false
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            notifyState()
            return
        }
        recoveryJob?.cancel()
        recoveryJob = null
        autoRecoveryRoundsUsed = 0
        pausedByUserOrInterruption = false
        startWhenPreparedForAttempt = true

        try {
            val player = playbackEngine
            if (player != null && !player.isPlaying) {
                val track = _state.value.currentTrack
                val station = _state.value.currentStation ?: _stations.value.firstOrNull()
                val nowMs = clockMs()
                if (station != null && (networkInvalidatedPlaylist || (track != null && PlaylistCachePolicy.isTrackExpired(track, nowMs = nowMs)))) {
                    stopPlayback()
                    waitingForNetworkRecovery = false
                    clearExpiredOrInvalidatedQueue(station.id)
                    addLog("[i]", tr(R.string.log_cached_stream_expired), LogType.INFO)
                    fetchPlaylistAndPlay(station, autoPlay = true)
                } else if (!isCurrentPlayerPrepared) {
                    if (track != null) {
                        playTrack(track, reuseExistingFocus = true)
                    } else if (station != null) {
                        waitingForNetworkRecovery = false
                        clearExpiredOrInvalidatedQueue(station.id)
                        fetchPlaylistAndPlay(station, autoPlay = true)
                    }
                } else {
                    if (!PianobarPlaybackService.isRunning) {
                        appContext?.let { PianobarPlaybackService.start(it) }
                    }
                    player.start()
                    _state.update { it.copy(isPlaying = true, isBuffering = false) }
                    startProgressTracker(currentPlaybackAttemptId, track)
                    notifyState()
                    addLog("[p]", tr(R.string.log_playback_started), LogType.COMMAND)
                }
            } else if (player == null) {
                val track = _state.value.currentTrack
                val station = _state.value.currentStation ?: _stations.value.firstOrNull()
                val nowMs = clockMs()
                if (track != null && !waitingForNetworkRecovery && !networkInvalidatedPlaylist && !PlaylistCachePolicy.isTrackExpired(track, nowMs = nowMs)) {
                    playTrack(track, reuseExistingFocus = true)
                } else if (station != null) {
                    waitingForNetworkRecovery = false
                    clearExpiredOrInvalidatedQueue(station.id)
                    fetchPlaylistAndPlay(station, autoPlay = true)
                }
            }
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "Play error: ${e.message}. Recovering stream...")
            stopPlayback()
            val track = _state.value.currentTrack
            val station = _state.value.currentStation ?: _stations.value.firstOrNull()
            val nowMs = clockMs()
            if (track != null && !networkInvalidatedPlaylist && !PlaylistCachePolicy.isTrackExpired(track, nowMs = nowMs)) {
                playTrack(track, reuseExistingFocus = true)
            } else if (station != null) {
                waitingForNetworkRecovery = false
                clearExpiredOrInvalidatedQueue(station.id)
                fetchPlaylistAndPlay(station, autoPlay = true)
            } else {
                _state.update { it.copy(isPlaying = false, isBuffering = false) }
                notifyState()
            }
        }
    }

    fun pause() {
        if (_state.value.isCasting) {
            pausedByUserOrInterruption = true
            startWhenPreparedForAttempt = false
            recoveryJob?.cancel()
            recoveryJob = null
            streamWatchdogJob?.cancel()
            streamWatchdogJob = null
            bufferingWatchdogJob?.cancel()
            bufferingWatchdogJob = null
            progressJob?.cancel()
            progressJob = null
            audioFocusCoordinator?.clearPendingAutoResume()
            audioFocusCoordinator?.abandonFocus()
            val wasActive = _state.value.isPlaying || _state.value.isBuffering
            castTransport?.pause()
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            if (wasActive) {
                notifyState()
                addLog("[p]", tr(R.string.log_playback_paused), LogType.COMMAND)
            }
            return
        }
        pausedByUserOrInterruption = true
        startWhenPreparedForAttempt = false
        waitingForNetworkRecovery = false
        recoveryJob?.cancel()
        recoveryJob = null
        streamWatchdogJob?.cancel()
        streamWatchdogJob = null
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
        releaseTransitionWakeLock()
        audioFocusCoordinator?.clearPendingAutoResume()
        audioFocusCoordinator?.abandonFocus()
        var changed = false
        try {
            playbackEngine?.let {
                if (it.isPlaying) {
                    it.pause()
                    changed = true
                }
            }
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "Pause error: ${e.message}")
        }
        if (changed || _state.value.isPlaying || _state.value.isBuffering) {
            _state.update { s -> s.copy(isPlaying = false, isBuffering = false) }
            notifyState()
            addLog("[p]", tr(R.string.log_playback_paused), LogType.COMMAND)
        }
    }

    fun skipNext() {
        if (needsInitialLoginSync && !pendingLoginUser.isNullOrBlank() && !pendingLoginPass.isNullOrBlank()) {
            addLog("[n]", tr(R.string.log_retry_login), LogType.COMMAND)
            saveAndLoginAccount(pendingLoginUser!!, pendingLoginPass!!, pendingLoginHq)
            return
        }
        val station = _state.value.currentStation ?: _stations.value.firstOrNull() ?: return
        recoveryJob?.cancel()
        recoveryJob = null
        acquireTransitionWakeLock()
        // Stop current media player immediately to release any hanging network socket
        stopPlayback()
        waitingForNetworkRecovery = false

        val queue = stationPlaylistQueues.getOrPut(station.id) { ArrayDeque() }

        // If network was invalidated or previous track had just failed, discard stale cached queue immediately
        if (queue.isNotEmpty() && (networkInvalidatedPlaylist || consecutivePlaybackFailures > 0)) {
            addLog("[!]", tr(R.string.log_discard_stale, queue.size), LogType.WARNING)
            queue.clear()
            networkInvalidatedPlaylist = false
        } else {
            val clearedExpired = clearExpiredOrInvalidatedQueue(station.id)
            if (clearedExpired) {
                addLog("[i]", tr(R.string.log_cached_playlist_expired), LogType.INFO)
            }
        }

        consecutivePlaybackFailures = 0
        hasTriedFreshPlaylistInFailureStreak = false
        autoRecoveryRoundsUsed = 0

        if (queue.isNotEmpty()) {
            val nextTrack = queue.removeFirst()
            addLog("[n]", tr(R.string.log_skip_track, nextTrack.title), LogType.COMMAND)
            playTrack(nextTrack, reuseExistingFocus = true)
            checkAndReplenishPlaylist(station.id)
        } else {
            // Queue empty or stale after network outage -> evict dead sockets and re-fetch from scratch
            pandoraApiClient.resetNetworkConnections()
            addLog("[n]", tr(R.string.log_request_fresh_tracks), LogType.COMMAND)
            fetchPlaylistAndPlay(station, autoPlay = true)
        }
    }

    fun loveCurrentTrack() {
        loveTrack(_state.value.currentTrack ?: return)
    }

    /** Pandora feedback is add-only here; the client has no delete-feedback call. */
    fun loveTrack(track: Track) {
        if (_state.value.lovedTrackIds.contains(track.id)) {
            addLog("[i]", tr(R.string.log_already_loved, track.title), LogType.INFO)
            return
        }
        _state.update { current ->
            current.copy(lovedTrackIds = current.lovedTrackIds + track.id)
        }
        addLog("[+]", tr(R.string.log_loved, track.title, track.artist), LogType.LOVE)
        val stId = track.stationId.ifBlank { _state.value.currentStation?.id ?: "" }
        if (stId.isNotBlank()) {
            scope.launch { pandoraApiClient.addFeedback(stId, track.id, true) }
        }
        notifyState()
    }

    fun banCurrentTrack() {
        val track = _state.value.currentTrack ?: return
        _state.update { current ->
            val set = current.bannedTrackIds.toMutableSet()
            set.add(track.id)
            current.copy(bannedTrackIds = set)
        }
        addLog("[-]", tr(R.string.log_banned, track.title, track.artist), LogType.BAN)
        val stId = _state.value.currentStation?.id
        if (stId != null) {
            scope.launch { pandoraApiClient.addFeedback(stId, track.id, false) }
        }
        skipNext()
    }

    fun tiredOfTrack() {
        val track = _state.value.currentTrack ?: return
        addLog("[t]", tr(R.string.log_tired, track.title), LogType.COMMAND)
        scope.launch { pandoraApiClient.sleepSong(track.id) }
        skipNext()
    }

    fun bookmarkTrack() {
        val track = _state.value.currentTrack ?: return
        if (_state.value.bookmarkedTrackIds.contains(track.id)) {
            addLog("[i]", tr(R.string.log_already_bookmarked, track.title), LogType.INFO)
            return
        }
        _state.update { current ->
            current.copy(bookmarkedTrackIds = current.bookmarkedTrackIds + track.id)
        }
        addLog("[b]", tr(R.string.log_bookmarked, track.title, track.artist), LogType.COMMAND)
        scope.launch { pandoraApiClient.addSongBookmark(track.id) }
        notifyState()
    }

    fun requestExplanation(onComplete: ((String) -> Unit)? = null) {
        val track = _state.value.currentTrack
        if (track == null) {
            val noTrackMessage = tr(R.string.error_no_track_playing)
            _state.update { it.copy(isExplaining = false, explainError = noTrackMessage) }
            addLog("[!]", tr(R.string.log_no_track_explain), LogType.WARNING)
            notifyState()
            onComplete?.invoke(noTrackMessage)
            return
        }

        _state.update { it.copy(isExplaining = true, explainError = null) }
        addLog("[i]", tr(R.string.log_receiving_explanation, track.title), LogType.INFO)
        notifyState()

        scope.launch {
            var callbackMessage = ""
            try {
                val explainResult = pandoraApiClient.explainTrack(track.id)
                if (explainResult is PandoraResult.Failure) {
                    Log.w("PianobarPlayer", "Explain failed: ${explainResult.detail}")
                }
                val liveExplanation = (explainResult as? PandoraResult.Success)?.value
                if (!liveExplanation.isNullOrBlank()) {
                    _state.update { current ->
                        val updatedTrack = if (current.currentTrack?.id == track.id) {
                            current.currentTrack.copy(musicGenomeExplanation = liveExplanation)
                        } else {
                            current.currentTrack
                        }
                        val updatedHistory = current.history.map { hist ->
                            if (hist.id == track.id) hist.copy(musicGenomeExplanation = liveExplanation) else hist
                        }
                        current.copy(
                            currentTrack = updatedTrack,
                            history = updatedHistory,
                            isExplaining = false,
                            explainError = null
                        )
                    }
                    addLog("[e]", liveExplanation, LogType.INFO)
                    callbackMessage = liveExplanation
                } else if (track.musicGenomeExplanation.isNotBlank()) {
                    _state.update { it.copy(isExplaining = false, explainError = null) }
                    addLog("[e]", track.musicGenomeExplanation, LogType.INFO)
                    callbackMessage = track.musicGenomeExplanation
                } else {
                    val failureMsg = tr(R.string.error_explain_unavailable)
                    _state.update { it.copy(isExplaining = false, explainError = failureMsg) }
                    addLog("[!]", failureMsg, LogType.WARNING)
                    callbackMessage = failureMsg
                }
            } catch (e: Exception) {
                val failureMsg = tr(R.string.error_explain_failed, e.message ?: tr(R.string.network_error))
                _state.update { it.copy(isExplaining = false, explainError = failureMsg) }
                addLog("[!]", failureMsg, LogType.WARNING)
                callbackMessage = failureMsg
            } finally {
                if (_state.value.isExplaining) {
                    _state.update { it.copy(isExplaining = false) }
                }
                notifyState()
                onComplete?.invoke(callbackMessage)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        if (_state.value.isCasting) {
            castTransport?.seekTo(positionMs)
            _positionMs.value = positionMs
            return
        }
        try {
            playbackEngine?.let {
                it.seekTo(positionMs)
                _positionMs.value = positionMs
            }
        } catch (e: Exception) {
            Log.w("PianobarPlayer", "Seek error: ${e.message}")
        }
    }

    fun toggleCliMode() {
        _state.update { it.copy(isCliMode = !it.isCliMode) }
        val mode = tr(if (_state.value.isCliMode) R.string.mode_cli_name else R.string.mode_material_name)
        addLog("[m]", tr(R.string.log_switched_mode, mode), LogType.INFO)
        notifyState()
    }

    private fun sortStations(stations: List<Station>): List<Station> =
        stations.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    fun createCustomStation(name: String, seed: String) {
        if (!_state.value.isUserLoggedIn) {
            addLog("[!]", tr(R.string.log_sign_in_create), LogType.WARNING)
            return
        }
        scope.launch {
            val musicToken = (pandoraApiClient.searchMusicToken(seed) as? PandoraResult.Success)?.value
            if (musicToken == null) {
                addLog("[!]", tr(R.string.log_no_match, seed), LogType.WARNING)
                return@launch
            }
            val created = (pandoraApiClient.createStation(musicToken) as? PandoraResult.Success)?.value
            if (created == null) {
                addLog("[!]", tr(R.string.log_create_failed, seed), LogType.WARNING)
                return@launch
            }
            val desiredName = name.trim()
            val shouldRename = desiredName.isNotBlank() && desiredName != created.name
            val renamed = shouldRename && pandoraApiClient.renameStation(created.id, desiredName) is PandoraResult.Success
            if (shouldRename && !renamed) {
                addLog("[!]", tr(R.string.log_rename_rejected, desiredName), LogType.WARNING)
            }
            val refreshed = sortStations((pandoraApiClient.fetchUserStations() as? PandoraResult.Success)?.value ?: emptyList())
            val fallbackStation = created.copy(name = if (renamed) desiredName else created.name)
            _stations.value = if (refreshed.isNotEmpty()) {
                refreshed
            } else {
                sortStations(_stations.value.filter { it.id != created.id } + fallbackStation)
            }
            val station = _stations.value.firstOrNull { it.id == created.id } ?: fallbackStation
            addLog("[c]", tr(R.string.log_station_created, station.name, seed), LogType.COMMAND)
            notifyState()
            selectStation(station, autoPlay = true)
        }
    }

    fun deleteStation(stationId: String) {
        val station = _stations.value.find { it.id == stationId } ?: return
        if (station.isQuickMix) {
            addLog("[!]", tr(R.string.log_cannot_delete_quickmix), LogType.WARNING)
            return
        }
        if (!_state.value.isUserLoggedIn) {
            addLog("[!]", tr(R.string.log_sign_in_delete), LogType.WARNING)
            return
        }
        scope.launch {
            if (pandoraApiClient.deleteStation(stationId) !is PandoraResult.Success) {
                addLog("[!]", tr(R.string.log_delete_rejected, station.name), LogType.WARNING)
                return@launch
            }
            stationPlaylistQueues.remove(stationId)
            val refreshed = sortStations((pandoraApiClient.fetchUserStations() as? PandoraResult.Success)?.value ?: emptyList())
            val remaining = if (refreshed.isNotEmpty()) {
                refreshed
            } else {
                sortStations(_stations.value.filter { it.id != stationId })
            }
            _stations.value = remaining
            addLog("[d]", tr(R.string.log_station_deleted, station.name), LogType.COMMAND)
            if (_state.value.currentStation?.id == stationId) {
                val next = remaining.firstOrNull { !it.isQuickMix } ?: remaining.firstOrNull()
                if (next != null) {
                    selectStation(next, autoPlay = true)
                } else {
                    stopPlayback()
                    _state.update {
                        it.copy(
                            currentStation = null,
                            currentTrack = null,
                            isPlaying = false,
                            isBuffering = false
                        )
                    }
                    notifyState()
                }
            } else {
                notifyState()
            }
        }
    }

    fun toggleStationQuickMix(stationId: String) {
        val station = _stations.value.find { it.id == stationId } ?: return
        if (station.isQuickMix) {
            addLog("[!]", tr(R.string.log_quickmix_self), LogType.WARNING)
            return
        }
        if (!_state.value.isUserLoggedIn) {
            addLog("[!]", tr(R.string.log_sign_in_quickmix), LogType.WARNING)
            return
        }
        val currentIncluded = _stations.value
            .filter { !it.isQuickMix && it.isInQuickMix }
            .map { it.id }
        val include = stationId !in currentIncluded
        val updatedIds = if (include) currentIncluded + stationId else currentIncluded - stationId
        scope.launch {
            if (pandoraApiClient.setQuickMix(updatedIds) !is PandoraResult.Success) {
                addLog("[!]", tr(R.string.log_quickmix_update_rejected), LogType.WARNING)
                return@launch
            }
            val refreshed = sortStations((pandoraApiClient.fetchUserStations() as? PandoraResult.Success)?.value ?: emptyList())
            _stations.value = if (refreshed.isNotEmpty()) {
                refreshed
            } else {
                sortStations(_stations.value.map { st ->
                    if (st.id == stationId) st.copy(isInQuickMix = include) else st
                })
            }
            addLog(
                "[q]",
                tr(
                    if (include) R.string.log_quickmix_added else R.string.log_quickmix_removed,
                    station.name
                ),
                LogType.COMMAND
            )
            notifyState()
        }
    }

    fun saveAndLoginAccount(user: String, pass: String, highQuality: Boolean) {
        val savedSecurely = preferences?.saveAccount(user, pass, highQuality) ?: true
        if (!savedSecurely) {
            addLog("[!]", preferences?.credentialError ?: tr(R.string.prefs_error_save_generic), LogType.WARNING)
        }
        val trimmedUser = user.trim()
        val isNowLoggedIn = trimmedUser.isNotBlank()

        if (!isNowLoggedIn) {
            networkRecoveryJob?.cancel()
            networkRecoveryJob = null
            needsInitialLoginSync = false
            pendingLoginUser = null
            pendingLoginPass = null
            waitingForNetworkRecovery = false
            consecutivePlaybackFailures = 0
            hasTriedFreshPlaylistInFailureStreak = false
            networkInvalidatedPlaylist = false
            pandoraApiClient.clearSession()
            _state.update {
                it.copy(
                    userEmail = "",
                    isUserLoggedIn = false,
                    isHighQualityAudio = highQuality
                )
            }
            _stations.value = StationRepository.defaultStations
            addLog("[i]", tr(R.string.log_credentials_cleared), LogType.INFO)
            notifyState()
            return
        }

        pendingLoginUser = trimmedUser
        pendingLoginPass = pass.trim()
        pendingLoginHq = highQuality

        _state.update {
            it.copy(
                userEmail = trimmedUser,
                isUserLoggedIn = true,
                isHighQualityAudio = highQuality,
                isBuffering = true,
                error = null
            )
        }
        addLog("[i]", tr(R.string.log_initiating_handshake), LogType.INFO)
        addLog("[i]", tr(R.string.log_connecting_tuner), LogType.INFO)
        notifyState()

        scope.launch {
            when (val authResult = pandoraApiClient.loginAndFetchStations(trimmedUser, pass.trim())) {
                is PandoraAuthResult.Success -> {
                    needsInitialLoginSync = false
                    waitingForNetworkRecovery = false
                    networkInvalidatedPlaylist = false
                    addLog("[#]", tr(R.string.log_auth_succeeded, authResult.userId), LogType.INFO)
                    addLog("[#]", tr(R.string.log_session_established), LogType.INFO)
                    _state.update {
                        it.copy(
                            isSubscriber = authResult.isSubscriber,
                            isHighQualityAudio = authResult.isSubscriber && pendingLoginHq
                        )
                    }

                    if (authResult.stations.isNotEmpty()) {
                        val sortedStations = sortStations(authResult.stations)
                        _stations.value = sortedStations
                        addLog("[#]", tr(R.string.log_loaded_stations, sortedStations.size), LogType.INFO)

                        val savedStationId = preferences?.lastStationId
                        val initial = (if (!savedStationId.isNullOrBlank()) {
                            sortedStations.firstOrNull { it.id == savedStationId }
                        } else null)
                            ?: sortedStations.firstOrNull { !it.isQuickMix }
                            ?: sortedStations.first()

                        addLog("[i]", tr(R.string.log_resuming_station, initial.name), LogType.INFO)
                        selectStation(initial, autoPlay = true)
                    } else {
                        addLog("[i]", tr(R.string.log_no_stations), LogType.INFO)
                    }
                    _state.update { it.copy(isBuffering = false) }
                }
                is PandoraAuthResult.Error -> {
                    if (authResult.code != null) {
                        // Explicit Pandora API auth rejection (e.g. invalid credentials)
                        needsInitialLoginSync = false
                        addLog("[!]", tr(R.string.log_login_error, authResult.message), LogType.WARNING)
                        _state.update { it.copy(isBuffering = false, isUserLoggedIn = false, error = authResult.message) }
                    } else {
                        // Transient network failure (e.g. Tailscale/VPN blocking connection) - preserve logged-in state & retry automatically
                        needsInitialLoginSync = true
                        waitingForNetworkRecovery = true
                        addLog("[!]", tr(R.string.log_network_login_retry, authResult.message), LogType.WARNING)
                        _state.update { it.copy(isBuffering = false, isUserLoggedIn = true, error = authResult.message) }
                    }
                }
            }
            notifyState()
        }
    }

    fun logoutAccount() {
        recoveryJob?.cancel()
        recoveryJob = null
        stopPlayback()
        castTransport?.stop()
        releaseTransitionWakeLock()
        pausedByUserOrInterruption = true
        audioFocusCoordinator?.clearPendingAutoResume()
        audioFocusCoordinator?.abandonFocus()
        networkRecoveryJob?.cancel()
        networkRecoveryJob = null
        needsInitialLoginSync = false
        pendingLoginUser = null
        pendingLoginPass = null
        waitingForNetworkRecovery = false
        consecutivePlaybackFailures = 0
        hasTriedFreshPlaylistInFailureStreak = false
        autoRecoveryRoundsUsed = 0
        networkInvalidatedPlaylist = false
        activePlaylistFetchToken++
        isFetchingPlaylist = false
        activeFetchStationId = null
        pendingAutoPlayForStationId = null
        pandoraApiClient.clearSession()
        preferences?.clearAccount()
        _stations.value = emptyList()
        stationPlaylistQueues.clear()
        _state.update {
            it.copy(
                userEmail = "",
                isUserLoggedIn = false,
                isSubscriber = false,
                currentStation = null,
                currentTrack = null,
                isPlaying = false,
                isBuffering = false,
                isExplaining = false,
                explainError = null,
                error = null
            )
        }
        addLog("[i]", tr(R.string.log_signed_out), LogType.INFO)
        notifyState()
    }

    fun getPreferences(): PianobarPreferences? = preferences

    /** Applies a palette id immediately and remembers it for the next launch. */
    fun setTheme(themeId: String) {
        preferences?.themeId = themeId
        _state.update { it.copy(themeId = themeId) }
        notifyState()
    }

    fun executeTerminalCommand(cmd: String) {
        val trimmed = cmd.trim().lowercase()
        addLog("[>]", tr(R.string.log_command_echo, trimmed), LogType.COMMAND)
        when (trimmed) {
            "p", "pause", "play" -> togglePlayPause()
            "n", "next", "skip" -> skipNext()
            "+", "love" -> loveCurrentTrack()
            "-", "ban" -> banCurrentTrack()
            "t", "tired" -> tiredOfTrack()
            "b", "bookmark" -> bookmarkTrack()
            "e", "explain" -> {
                requestExplanation()
            }
            "h", "history" -> {
                addLog("[h]", tr(R.string.log_history_header, _state.value.history.size), LogType.INFO)
                _state.value.history.take(5).forEachIndexed { i, t ->
                    addLog("[h]", tr(R.string.log_history_item, i + 1, t.title, t.artist), LogType.INFO)
                }
            }
            "s", "station" -> {
                addLog("[s]", tr(R.string.log_stations_header), LogType.INFO)
                _stations.value.forEachIndexed { idx, st ->
                    val activeMark = if (st.id == _state.value.currentStation?.id) "*" else " "
                    addLog("[s]", tr(R.string.log_station_item, idx, activeMark, st.name, st.genre), LogType.INFO)
                }
                addLog("[?]", tr(R.string.log_station_switch_hint), LogType.PROMPT)
            }
            "q", "quit" -> {
                togglePlayPause()
                addLog("[q]", tr(R.string.log_stopping_session), LogType.INFO)
            }
            "sleep" -> {
                if (_state.value.isSleepTimerActive) {
                    cancelSleepTimer()
                } else {
                    startSleepTimer(30)
                }
            }
            "help", "?" -> {
                addLog("[i]", tr(R.string.log_help_header), LogType.INFO)
                addLog("[i]", tr(R.string.log_help_line_1), LogType.INFO)
                addLog("[i]", tr(R.string.log_help_line_2), LogType.INFO)
                addLog("[i]", tr(R.string.log_help_line_3), LogType.INFO)
            }
            else -> {
                if (trimmed.startsWith("sleep ")) {
                    val mins = trimmed.removePrefix("sleep ").trim().toIntOrNull()
                    if (mins != null && mins > 0) {
                        startSleepTimer(mins)
                    } else {
                        addLog("[!]", tr(R.string.log_sleep_usage), LogType.WARNING)
                    }
                } else {
                    val index = trimmed.toIntOrNull()
                    if (index != null && index in 0 until _stations.value.size) {
                        selectStation(_stations.value[index], autoPlay = true)
                    } else {
                        addLog("[!]", tr(R.string.log_unknown_command, trimmed), LogType.WARNING)
                    }
                }
            }
        }
    }

    fun startSleepTimer(minutes: Int) {
        val totalSeconds = minutes * 60L
        startSleepTimerCountdown(
            totalSeconds = totalSeconds,
            endAtMs = clockMs() + totalSeconds * 1000L,
            message = tr(R.string.log_sleep_activated, minutes)
        )
    }

    private fun restoreSleepTimer(prefs: PianobarPreferences) {
        val endAtMs = prefs.sleepTimerEndAtMs
        if (endAtMs <= 0L) return
        val remainingMs = endAtMs - clockMs()
        if (remainingMs <= 0L) {
            prefs.sleepTimerEndAtMs = 0L
            return
        }
        val remainingSeconds = (remainingMs + 999L) / 1000L
        startSleepTimerCountdown(
            totalSeconds = remainingSeconds,
            endAtMs = endAtMs,
            message = tr(R.string.log_sleep_restored, remainingSeconds)
        )
    }

    private fun startSleepTimerCountdown(totalSeconds: Long, endAtMs: Long, message: String) {
        cancelSleepTimer(notify = false)
        preferences?.sleepTimerEndAtMs = endAtMs
        _state.update {
            it.copy(
                isSleepTimerActive = true,
                sleepTimerRemainingSeconds = totalSeconds
            )
        }
        addLog("[z]", message, LogType.INFO)
        notifyState()

        sleepTimerJob = scope.launch {
            var remaining = totalSeconds
            while (isActive && remaining > 0) {
                delay(1000L)
                remaining--
                _state.update {
                    it.copy(sleepTimerRemainingSeconds = remaining)
                }
                notifyState()
            }
            if (isActive && remaining <= 0L) {
                preferences?.sleepTimerEndAtMs = 0L
                _state.update {
                    it.copy(
                        isSleepTimerActive = false,
                        sleepTimerRemainingSeconds = 0L
                    )
                }
                addLog("[z]", tr(R.string.log_sleep_expired), LogType.INFO)
                pausePlayback()
                notifyState()
            }
        }
    }

    fun cancelSleepTimer(notify: Boolean = true) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        preferences?.sleepTimerEndAtMs = 0L
        val wasActive = _state.value.isSleepTimerActive
        _state.update {
            it.copy(
                isSleepTimerActive = false,
                sleepTimerRemainingSeconds = 0L
            )
        }
        if (notify && wasActive) {
            addLog("[z]", tr(R.string.log_sleep_cancelled), LogType.INFO)
        }
        notifyState()
    }

    fun pausePlayback() {
        if (_state.value.isPlaying || _state.value.isBuffering) {
            pause()
        }
    }

    private fun startProgressTracker(attemptId: Long, track: Track?) {
        progressJob?.cancel()
        progressJob = scope.launch {
            if (_state.value.isCasting) {
                while (isActive && attemptId == currentPlaybackAttemptId && _state.value.isCasting) {
                    castTransport?.let { transport ->
                        _positionMs.value = transport.currentPositionMs.coerceAtLeast(0L)
                    }
                    delay(pollIntervalMs)
                }
                return@launch
            }
            var lastObservedPos = -1L
            var stallElapsedMs = 0L
            var inactivePlayerElapsedMs = 0L
            while (isActive && attemptId == currentPlaybackAttemptId) {
                val player = playbackEngine
                if (player != null) {
                    try {
                        val enginePlaying = player.isPlaying
                        val stateSnapshot = _state.value
                        val duration = stateSnapshot.durationMs

                        if (enginePlaying) {
                            inactivePlayerElapsedMs = 0L
                            val currentPos = player.currentPositionMs
                            _positionMs.value = currentPos

                            if (currentPos > 1500L && (
                                    consecutivePlaybackFailures > 0 ||
                                        hasTriedFreshPlaylistInFailureStreak ||
                                        autoRecoveryRoundsUsed > 0
                                    )
                            ) {
                                consecutivePlaybackFailures = 0
                                hasTriedFreshPlaylistInFailureStreak = false
                                networkInvalidatedPlaylist = false
                                autoRecoveryRoundsUsed = 0
                            }

                            if (track != null && lastObservedPos >= 0L && currentPos == lastObservedPos) {
                                stallElapsedMs += pollIntervalMs
                                val nearEndOfTrack = duration > 0L && currentPos >= (duration - 3_000L).coerceAtLeast(0L)
                                if (nearEndOfTrack && stallElapsedMs >= endOfTrackStallMs) {
                                    Log.w("PianobarPlayer", "Track stalled near end (${currentPos}ms/${duration}ms) for \"${track.title}\". Advancing.")
                                    addLog("[i]", tr(R.string.log_track_end_stream, track.title), LogType.INFO)
                                    consecutivePlaybackFailures = 0
                                    hasTriedFreshPlaylistInFailureStreak = false
                                    skipNext()
                                    return@launch
                                } else if (!nearEndOfTrack && stallElapsedMs >= stallTimeoutMs) {
                                    Log.w("PianobarPlayer", "Playback stall for \"${track.title}\" at ${currentPos}ms")
                                    addLog("[!]", tr(R.string.log_playback_stalled, track.title), LogType.WARNING)
                                    handleStreamFailure(track, tr(R.string.reason_playback_stall), attemptId)
                                    return@launch
                                }
                            } else {
                                stallElapsedMs = 0L
                                lastObservedPos = currentPos
                            }
                        } else {
                            stallElapsedMs = 0L
                            if (stateSnapshot.isPlaying && !pausedByUserOrInterruption && isCurrentPlayerPrepared && track != null) {
                                inactivePlayerElapsedMs += pollIntervalMs
                                val currentPos = try {
                                    player.currentPositionMs
                                } catch (_: Exception) {
                                    lastObservedPos.coerceAtLeast(0L)
                                }
                                val nearEndOfTrack = duration > 0L && currentPos >= (duration - 3_000L).coerceAtLeast(0L) && currentPos > 0L
                                val silentStopTimeout = when {
                                    nearEndOfTrack -> endOfTrackStallMs
                                    stateSnapshot.isBuffering -> (stallTimeoutMs + pollIntervalMs * 2)
                                    else -> stallTimeoutMs
                                }
                                if (inactivePlayerElapsedMs >= silentStopTimeout) {
                                    if (nearEndOfTrack) {
                                        Log.w("PianobarPlayer", "Player stopped near track end (${currentPos}ms/${duration}ms) without completion callback. Advancing.")
                                        addLog("[i]", tr(R.string.log_track_completed, track.title), LogType.INFO)
                                        consecutivePlaybackFailures = 0
                                        hasTriedFreshPlaylistInFailureStreak = false
                                        skipNext()
                                    } else {
                                        Log.w("PianobarPlayer", "Player stopped unexpectedly on \"${track.title}\" at ${currentPos}ms")
                                        addLog("[!]", tr(R.string.log_stream_stopped_unexpectedly, track.title), LogType.WARNING)
                                        handleStreamFailure(track, tr(R.string.reason_player_stopped), attemptId)
                                    }
                                    return@launch
                                }
                            } else {
                                inactivePlayerElapsedMs = 0L
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("PianobarPlayer", "Progress tracker error: ${e.message}")
                    }
                }
                delay(pollIntervalMs)
            }
        }
    }

    private fun releaseCurrentEngineOnly() {
        isCurrentPlayerPrepared = false
        streamWatchdogJob?.cancel()
        streamWatchdogJob = null
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
        progressJob?.cancel()
        progressJob = null
        val player = playbackEngine
        playbackEngine = null
        player?.release()
    }

    fun stopPlayback() {
        currentPlaybackAttemptId++
        releaseCurrentEngineOnly()
    }

    companion object {
        const val STREAM_TIMEOUT_MS = 5_000L
        const val END_OF_TRACK_STALL_MS = 3_000L
        const val PROGRESS_POLL_INTERVAL_MS = 500L
        const val ERROR_RETRY_DELAY_MS = 300L
        val DEFAULT_RECOVERY_DELAYS_MS = longArrayOf(5_000L, 15_000L, 30_000L)

        internal fun createForTesting(
            apiClient: PandoraApiClient,
            engineFactory: () -> PlaybackEngine = { AndroidPlaybackEngine() },
            stallTimeoutMs: Long = STREAM_TIMEOUT_MS,
            endOfTrackStallMs: Long = END_OF_TRACK_STALL_MS,
            pollIntervalMs: Long = PROGRESS_POLL_INTERVAL_MS,
            recoveryDelaysMs: LongArray = DEFAULT_RECOVERY_DELAYS_MS,
            errorRetryDelayMs: Long = ERROR_RETRY_DELAY_MS,
            clockMs: () -> Long = { System.currentTimeMillis() },
            castTransport: CastTransport? = null,
            mainDispatcher: CoroutineDispatcher = Dispatchers.Main
        ): PianobarPlayerManager = PianobarPlayerManager(
            pandoraApiClient = apiClient,
            engineFactory = engineFactory,
            stallTimeoutMs = stallTimeoutMs,
            endOfTrackStallMs = endOfTrackStallMs,
            pollIntervalMs = pollIntervalMs,
            recoveryDelaysMs = recoveryDelaysMs,
            errorRetryDelayMs = errorRetryDelayMs,
            clockMs = clockMs,
            castTransportOverride = castTransport,
            mainDispatcher = mainDispatcher
        )

        @Volatile
        private var instance: PianobarPlayerManager? = null

        fun getInstance(): PianobarPlayerManager {
            return instance ?: synchronized(this) {
                instance ?: PianobarPlayerManager().also { instance = it }
            }
        }
    }

    internal fun setStateForTesting(transform: (PlayerState) -> PlayerState) {
        _state.update(transform)
    }

    internal fun setPositionForTesting(positionMs: Long) {
        _positionMs.value = positionMs
    }

    internal fun setStationsForTesting(stations: List<Station>) {
        _stations.value = stations
    }

    internal fun enqueueTracksForTesting(stationId: String, tracks: List<Track>) {
        stationPlaylistQueues.getOrPut(stationId) { ArrayDeque() }.addAll(tracks)
    }
}
