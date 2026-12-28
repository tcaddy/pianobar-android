package com.aistudio.pianobar.kxuvzq.pandora

import android.util.Log
import com.aistudio.pianobar.kxuvzq.model.DEFAULT_AUDIO_BITRATE
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.model.Track
import com.aistudio.pianobar.kxuvzq.model.formatAudioBitrate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed class PandoraAuthResult {
    data class Success(
        val userAuthToken: String,
        val userId: String,
        val stations: List<Station>,
        val isSubscriber: Boolean = false
    ) : PandoraAuthResult()

    data class Error(val message: String, val code: Int? = null) : PandoraAuthResult()
}

sealed class PandoraApiResult<out T> {
    data class Success<T>(val value: T) : PandoraApiResult<T>()
    data class HttpError(val httpCode: Int) : PandoraApiResult<Nothing>()
    data class ApiError(val code: Int, val message: String) : PandoraApiResult<Nothing>()
    data class NetworkError(val message: String) : PandoraApiResult<Nothing>()
    data object NotAuthenticated : PandoraApiResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val valueOrNull: T? get() = (this as? Success)?.value
}

/**
 * 1:1 port of Pianobar (2024.12.21) libpiano request engine:
 * - auth.partnerLogin (step 0): unencrypted, returns partnerAuthToken, partnerId, syncTime
 * - timeOffset calculation: localRealTimestamp - serverTimestamp
 * - auth.userLogin (step 1): encrypted with partnerAuthToken inside body, auth_token and partner_id in query string
 * - user.getStationList: encrypted with userAuthToken and syncTime, method=user.getStationList&auth_token=...&partner_id=...&user_id=...
 * - station.getPlaylist: encrypted with userAuthToken, stationToken, syncTime, method=station.getPlaylist&auth_token=...&partner_id=...&user_id=...
 */
class PandoraApiClient(
    private val baseEndpoint: String = "https://tuner.pandora.com/services/json/",
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {

    private val textPlainMedia = "text/plain; charset=utf-8".toMediaType()

    private data class RpcResponse(
        val httpCode: Int,
        val stat: String,
        val code: Int,
        val message: String,
        val result: JSONObject?
    ) {
        val isOk: Boolean get() = httpCode in 200..299 && stat == "ok"
    }

    private companion object {
        const val USER_AGENT = "pianobar-2024.12.21"
    }

    private fun httpsUrl(raw: String): String =
        if (raw.startsWith("http://")) raw.replaceFirst("http://", "https://") else raw

    private fun rpcFailure(rpc: RpcResponse): PandoraApiResult<Nothing> =
        if (rpc.httpCode !in 200..299) {
            PandoraApiResult.HttpError(rpc.httpCode)
        } else {
            PandoraApiResult.ApiError(rpc.code, rpc.message)
        }

    private inline fun <T> PandoraApiResult<JSONObject>.map(transform: (JSONObject) -> T): PandoraApiResult<T> =
        when (this) {
            is PandoraApiResult.Success -> PandoraApiResult.Success(transform(value))
            is PandoraApiResult.HttpError -> PandoraApiResult.HttpError(httpCode)
            is PandoraApiResult.ApiError -> PandoraApiResult.ApiError(code, message)
            is PandoraApiResult.NetworkError -> PandoraApiResult.NetworkError(message)
            PandoraApiResult.NotAuthenticated -> PandoraApiResult.NotAuthenticated
        }

    private var partnerId: String? = null
    private var partnerAuthToken: String? = null
    private var userAuthToken: String? = null
    private var userId: String? = null
    private var timeOffsetSec: Long = 0L // ph->timeOffset = realTimestamp - serverTimestamp

    // Stored credentials for automatic session re-establishment after network reconnects (e.g. VPN/Tailscale)
    private var lastUsername: String? = null
    private var lastPassword: CharArray? = null

    fun resetNetworkConnections(cancelInFlight: Boolean = false) {
        try {
            httpClient.connectionPool.evictAll()
            if (cancelInFlight) {
                httpClient.dispatcher.cancelAll()
            }
            Log.i(
                "PandoraApiClient",
                if (cancelInFlight) "Evicted pooled HTTP connections and canceled in-flight calls."
                else "Evicted idle pooled HTTP connections."
            )
        } catch (e: Exception) {
            Log.w("PandoraApiClient", "Error evicting connections: ${e.message}")
        }
    }

    fun clearSession() {
        partnerId = null
        partnerAuthToken = null
        userAuthToken = null
        userId = null
        timeOffsetSec = 0L
        lastUsername = null
        lastPassword?.fill('\u0000')
        lastPassword = null
        resetNetworkConnections(cancelInFlight = true)
    }

    suspend fun reauthenticateIfNeeded(): Boolean = withContext(Dispatchers.IO) {
        val user = lastUsername
        val passChars = lastPassword
        if (!user.isNullOrBlank() && passChars != null && passChars.isNotEmpty()) {
            resetNetworkConnections()
            val result = loginAndFetchStations(user, String(passChars))
            result is PandoraAuthResult.Success
        } else {
            false
        }
    }

    /**
     * Calculates time_t timestamp = time(NULL) - ph->timeOffset as in request.c
     */
    private fun getCurrentSyncTime(): Long {
        val nowSec = System.currentTimeMillis() / 1000L
        return nowSec - timeOffsetSec
    }

    private fun postText(method: String, urlParams: String, body: String): Pair<Int, String> {
        val req = Request.Builder()
            .url("$baseEndpoint?method=$method$urlParams")
            .post(body.toRequestBody(textPlainMedia))
            .header("User-Agent", USER_AGENT)
            .build()
        return httpClient.newCall(req).execute().use { response ->
            response.code to (response.body?.string() ?: "")
        }
    }

    private fun postEncrypted(
        method: String,
        payload: JSONObject,
        uToken: String,
        pId: String,
        uId: String
    ): RpcResponse {
        val body = JSONObject().apply {
            put("userAuthToken", uToken)
            payload.keys().forEach { key -> put(key, payload.get(key)) }
            put("syncTime", getCurrentSyncTime())
        }.toString()
        val encrypted = PandoraBlowfishCrypto.encrypt(body)
        val params = "&auth_token=${URLEncoder.encode(uToken, "UTF-8")}&partner_id=$pId&user_id=${URLEncoder.encode(uId, "UTF-8")}"
        val (httpCode, respBody) = postText(method, params, encrypted)
        if (httpCode !in 200..299 || respBody.isBlank()) {
            return RpcResponse(httpCode, "fail", 0, "", null)
        }
        val json = JSONObject(respBody)
        return RpcResponse(
            httpCode = httpCode,
            stat = json.optString("stat", "fail"),
            code = json.optInt("code", 0),
            message = json.optString("message", ""),
            result = json.optJSONObject("result")
        )
    }

    suspend fun loginAndFetchStations(user: String, pass: String): PandoraAuthResult = withContext(Dispatchers.IO) {
        val trimmedPass = pass.trim()
        lastUsername = user.trim()
        lastPassword?.fill('\u0000')
        lastPassword = trimmedPass.toCharArray()
        try {
            // Step 0: auth.partnerLogin
            val partnerError = executePartnerLogin()
            if (partnerError != null) {
                return@withContext PandoraAuthResult.Error(partnerError)
            }

            val pToken = partnerAuthToken ?: return@withContext PandoraAuthResult.Error("Missing partner token")
            val pId = partnerId ?: return@withContext PandoraAuthResult.Error("Missing partner ID")

            // Step 1: auth.userLogin (libpiano request.c: case PIANO_REQUEST_LOGIN, step 1)
            val userPayload = JSONObject().apply {
                put("loginType", "user")
                put("username", user.trim())
                put("password", trimmedPass)
                put("partnerAuthToken", pToken)
                put("returnIsSubscriber", true)
                put("syncTime", getCurrentSyncTime())
            }.toString()

            val encryptedUserPayload = PandoraBlowfishCrypto.encrypt(userPayload)
            val (code, respBody) = postText(
                "auth.userLogin",
                "&auth_token=${URLEncoder.encode(pToken, "UTF-8")}&partner_id=$pId",
                encryptedUserPayload
            )

            if (code !in 200..299) {
                return@withContext PandoraAuthResult.Error("Pandora server HTTP $code")
            }

            val json = JSONObject(respBody)
            val stat = json.optString("stat", "fail")
            if (stat != "ok") {
                val errorCode = json.optInt("code", -1)
                val serverMsg = json.optString("message", "Authentication rejected")
                // libpiano response.c: step 1 error 1002 is remapped to PIANO_RET_INVALID_LOGIN ("Invalid username and/or password.")
                val message = if (errorCode == 1002) {
                    "Invalid username and/or password (Code 1002)"
                } else {
                    "$serverMsg (Code $errorCode)"
                }
                return@withContext PandoraAuthResult.Error(message, errorCode)
            }

            val resultObj = json.getJSONObject("result")
            val uAuthToken = resultObj.getString("userAuthToken")
            val uId = resultObj.getString("userId")
            val isSubscriber = resultObj.optBoolean("isSubscriber", false)

            this@PandoraApiClient.userAuthToken = uAuthToken
            this@PandoraApiClient.userId = uId
            Log.i("PandoraApiClient", "User login succeeded. userId=$uId")

            // Step 2: user.getStationList
            val stations = fetchUserStations(uAuthToken, pId, uId).valueOrNull ?: emptyList()
            PandoraAuthResult.Success(
                userAuthToken = uAuthToken,
                userId = uId,
                stations = stations,
                isSubscriber = isSubscriber
            )
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "Error in login flow", e)
            PandoraAuthResult.Error(e.message ?: "Network error connecting to Pandora tuner")
        }
    }

    private fun executePartnerLogin(): String? {
        val partnerJson = JSONObject().apply {
            put("username", PandoraBlowfishCrypto.PARTNER_USERNAME)
            put("password", PandoraBlowfishCrypto.PARTNER_PASSWORD)
            put("deviceModel", PandoraBlowfishCrypto.DEVICE_MODEL)
            put("version", PandoraBlowfishCrypto.PROTOCOL_VERSION)
            put("includeUrls", true)
        }.toString()

        val localRealTimestamp = System.currentTimeMillis() / 1000L
        val (code, respBody) = postText("auth.partnerLogin", "", partnerJson)
        if (code !in 200..299) {
            return "Partner handshake rejected with HTTP $code"
        }

        val json = JSONObject(respBody)
        if (json.optString("stat") != "ok") {
            return json.optString("message", "Partner handshake failed")
        }

        val resultObj = json.getJSONObject("result")
        partnerId = resultObj.getString("partnerId")
        partnerAuthToken = resultObj.getString("partnerAuthToken")
        val syncTimeHex = resultObj.getString("syncTime")

        // In libpiano response.c: ph->timeOffset = realTimestamp - serverTimestamp
        val serverTimestamp = PandoraBlowfishCrypto.decryptSyncTime(syncTimeHex)
        timeOffsetSec = localRealTimestamp - serverTimestamp
        Log.i("PandoraApiClient", "Partner login ok. partnerId=$partnerId, serverTimestamp=$serverTimestamp, timeOffset=$timeOffsetSec")
        return null
    }

    suspend fun fetchUserStations(
        uAuthToken: String = userAuthToken ?: "",
        pId: String = partnerId ?: "",
        uId: String = userId ?: ""
    ): PandoraApiResult<List<Station>> = withContext(Dispatchers.IO) {
        if (uAuthToken.isEmpty() || pId.isEmpty()) return@withContext PandoraApiResult.NotAuthenticated

        try {
            // libpiano request.c: case PIANO_REQUEST_GET_STATIONS
            val rpc = postEncrypted(
                "user.getStationList",
                JSONObject().apply { put("returnAllStations", true) },
                uAuthToken, pId, uId
            )
            if (!rpc.isOk) {
                Log.w(
                    "PandoraApiClient",
                    "Failed to retrieve stations: code=${rpc.code} message=${rpc.message}"
                )
                return@withContext rpcFailure(rpc)
            }

            val resultObj = rpc.result ?: return@withContext PandoraApiResult.Success(emptyList())
            val stationsArray = resultObj.optJSONArray("stations") ?: return@withContext PandoraApiResult.Success(emptyList())
            val list = mutableListOf<Station>()
            val quickMixIds = mutableSetOf<String>()

            for (i in 0 until stationsArray.length()) {
                val stObj = stationsArray.getJSONObject(i)
                val parsed = parseStation(stObj, fallbackIndex = i)
                if (parsed.isQuickMix) {
                    val ids = stObj.optJSONArray("quickMixStationIds")
                    if (ids != null) {
                        for (j in 0 until ids.length()) {
                            val id = ids.optString(j, "")
                            if (id.isNotBlank()) quickMixIds.add(id)
                        }
                    }
                }
                list.add(parsed)
            }
            PandoraApiResult.Success(
                list.map { station ->
                    if (!station.isQuickMix && station.id in quickMixIds) {
                        station.copy(isInQuickMix = true)
                    } else {
                        station
                    }
                }
            )
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "Error fetching station list", e)
            PandoraApiResult.NetworkError(e.message ?: "Network error")
        }
    }

    suspend fun searchMusicToken(query: String): PandoraApiResult<String?> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext PandoraApiResult.Success(null)
        executeAuthenticatedRpc("music.search") {
            put("searchText", trimmed)
            put("includeNearMatches", true)
            put("includeGenreStations", true)
        }.map { result ->
            fun firstToken(listName: String): String? {
                val array = result.optJSONArray(listName) ?: return null
                for (i in 0 until array.length()) {
                    val token = array.optJSONObject(i)?.optString("musicToken", "").orEmpty()
                    if (token.isNotBlank()) return token
                }
                return null
            }

            firstToken("artists") ?: firstToken("genreStations") ?: firstToken("songs")
        }
    }

    suspend fun createStation(musicToken: String): PandoraApiResult<Station> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("station.createStation") {
            put("musicToken", musicToken)
        }.map { result -> parseStation(result) }
    }

    suspend fun renameStation(stationToken: String, newName: String): PandoraApiResult<Unit> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("station.renameStation") {
            put("stationToken", stationToken)
            put("stationName", newName)
        }.map { }
    }

    suspend fun deleteStation(stationToken: String): PandoraApiResult<Unit> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("station.deleteStation") {
            put("stationToken", stationToken)
        }.map { }
    }

    suspend fun setQuickMix(stationIds: List<String>): PandoraApiResult<Unit> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("user.setQuickMix") {
            put("quickMixStationIds", JSONArray(stationIds))
        }.map { }
    }

    private fun executeAuthenticatedRpc(method: String, payload: JSONObject.() -> Unit): PandoraApiResult<JSONObject> {
        val uToken = userAuthToken ?: return PandoraApiResult.NotAuthenticated
        val pId = partnerId ?: return PandoraApiResult.NotAuthenticated
        val uId = userId ?: ""
        return try {
            val rpc = postEncrypted(method, JSONObject().apply(payload), uToken, pId, uId)
            if (!rpc.isOk) {
                if (rpc.httpCode !in 200..299) {
                    Log.w("PandoraApiClient", "$method failed: HTTP ${rpc.httpCode}")
                } else {
                    Log.w("PandoraApiClient", "$method failed: code=${rpc.code} message=${rpc.message}")
                }
                return rpcFailure(rpc)
            }
            PandoraApiResult.Success(rpc.result ?: JSONObject())
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "$method error", e)
            PandoraApiResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun parseStation(stObj: JSONObject, fallbackIndex: Int = 0): Station {
        val stId = stObj.optString("stationId", "station_$fallbackIndex")
        val stToken = stObj.optString("stationToken", stId)
        val stName = stObj.optString("stationName", "Station $fallbackIndex")
        val isQuickMix = stObj.optBoolean("isQuickMix", false)
        return Station(
            id = stToken,
            name = stName,
            description = "Pandora Station: $stName",
            genre = if (isQuickMix) "QuickMix" else "Pandora Radio",
            isQuickMix = isQuickMix,
            isCustom = !isQuickMix,
            defaultTracks = emptyList()
        )
    }

    suspend fun fetchStationPlaylist(stationTokenOrId: String, highQuality: Boolean = false): PandoraApiResult<List<Track>> = withContext(Dispatchers.IO) {
        if (userAuthToken == null || partnerId == null) {
            if (!reauthenticateIfNeeded()) {
                return@withContext PandoraApiResult.NotAuthenticated
            }
        }
        val uToken = userAuthToken ?: return@withContext PandoraApiResult.NotAuthenticated
        val pId = partnerId ?: return@withContext PandoraApiResult.NotAuthenticated
        val uId = userId ?: ""

        try {
            // libpiano request.c: case PIANO_REQUEST_GET_PLAYLIST
            val playlistPayload = JSONObject().apply {
                put("stationToken", stationTokenOrId)
                put("includeTrackLength", true)
                put("additionalAudioUrl", "HTTP_128_MP3,HTTP_64_AACPLUS_ADTS,HTTP_32_AACPLUS_ADTS")
            }

            val rpc = postEncrypted("station.getPlaylist", playlistPayload, uToken, pId, uId)

            if (!rpc.isOk) {
                Log.w(
                    "PandoraApiClient",
                    "Failed to retrieve playlist: code=${rpc.code} message=${rpc.message}"
                )
                // Session expired / auth invalid -> re-authenticate and retry once
                if (rpc.httpCode in 200..299 && (rpc.code == 1003 || rpc.code == 1001 || rpc.code == 1000)) {
                    Log.i("PandoraApiClient", "Session token expired (code ${rpc.code}). Re-authenticating...")
                    if (reauthenticateIfNeeded()) {
                        return@withContext fetchStationPlaylistInternal(stationTokenOrId, highQuality)
                    }
                }
                return@withContext rpcFailure(rpc)
            }

            PandoraApiResult.Success(parsePlaylistTracks(rpc.result, stationTokenOrId, highQuality))
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "Error fetching playlist: ${e.message}. Attempting network reset and re-auth...", e)
            resetNetworkConnections()
            // If network route changed (e.g. Tailscale or VPN toggled), re-authenticate and retry once
            try {
                if (reauthenticateIfNeeded()) {
                    Log.i("PandoraApiClient", "Re-authenticated after network error. Retrying playlist fetch...")
                    return@withContext fetchStationPlaylistInternal(stationTokenOrId, highQuality)
                }
            } catch (retryEx: Exception) {
                Log.e("PandoraApiClient", "Retry failed: ${retryEx.message}")
            }
            PandoraApiResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun fetchStationPlaylistInternal(stationTokenOrId: String, highQuality: Boolean): PandoraApiResult<List<Track>> {
        val uToken = userAuthToken ?: return PandoraApiResult.NotAuthenticated
        val pId = partnerId ?: return PandoraApiResult.NotAuthenticated
        val uId = userId ?: ""

        val playlistPayload = JSONObject().apply {
            put("stationToken", stationTokenOrId)
            put("includeTrackLength", true)
            put("additionalAudioUrl", "HTTP_128_MP3,HTTP_64_AACPLUS_ADTS,HTTP_32_AACPLUS_ADTS")
        }
        val rpc = postEncrypted("station.getPlaylist", playlistPayload, uToken, pId, uId)
        if (!rpc.isOk) return rpcFailure(rpc)
        return PandoraApiResult.Success(parsePlaylistTracks(rpc.result, stationTokenOrId, highQuality))
    }

    private fun parsePlaylistTracks(resultObj: JSONObject?, stationTokenOrId: String, highQuality: Boolean): List<Track> {
        if (resultObj == null) return emptyList()
        val itemsArray = resultObj.optJSONArray("items") ?: return emptyList()
        val tracks = mutableListOf<Track>()
        val batchFetchedAtMs = System.currentTimeMillis()

        for (i in 0 until itemsArray.length()) {
            val item = itemsArray.getJSONObject(i)
            val songTitle = item.optString("songName", "")
            if (songTitle.isBlank()) continue

            val artistName = item.optString("artistName", "Unknown Artist")
            val albumName = item.optString("albumName", "Pandora Radio")
            val artUrl = item.optString("albumArtUrl", "")
            val trackToken = item.optString("trackToken", "track_$i")
            val songDuration = item.optLong("songDuration", 180L) * 1000L

            var streamUrl = ""
            var audioBitrate = DEFAULT_AUDIO_BITRATE
            if (item.has("audioUrlMap")) {
                val urlMap = item.getJSONObject("audioUrlMap")
                val qualityKey = (if (highQuality) {
                    listOf("highQuality", "mediumQuality", "lowQuality")
                } else {
                    listOf("mediumQuality", "lowQuality", "highQuality")
                }).firstOrNull { urlMap.has(it) }
                if (qualityKey != null) {
                    val qObj = urlMap.getJSONObject(qualityKey)
                    streamUrl = httpsUrl(qObj.optString("audioUrl", ""))
                    val encoding = qObj.optString("encoding", "aacplus")
                    val bitrate = qObj.optString("bitrate", if (qualityKey == "highQuality") "128" else "64")
                    audioBitrate = formatAudioBitrate(encoding, bitrate)
                }
            }
            if (streamUrl.isBlank()) {
                streamUrl = httpsUrl(item.optString("audioUrl", ""))
            }

            if (streamUrl.isNotBlank()) {
                tracks.add(
                    Track(
                        id = trackToken,
                        title = songTitle,
                        artist = artistName,
                        album = albumName,
                        artworkUrl = httpsUrl(artUrl).ifBlank { "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=600&auto=format&fit=crop&q=80" },
                        durationMs = songDuration,
                        streamUrl = streamUrl,
                        stationId = stationTokenOrId,
                        musicGenomeExplanation = "",
                        audioBitrate = audioBitrate,
                        year = item.optString("year", ""),
                        fetchedAtMs = batchFetchedAtMs
                    )
                )
            }
        }
        return tracks
    }

    /**
     * Mirrors libpiano PIANO_REQUEST_EXPLAIN (request.c line 315 & response.c line 516):
     * method = "track.explainTrack"
     * Payload: { "trackToken": trackToken, "userAuthToken": uToken, "syncTime": syncTime }
     * Returns: "We're playing this track because it features trait1, trait2 and trait3."
     */
    suspend fun explainTrack(trackToken: String): PandoraApiResult<String?> = withContext(Dispatchers.IO) {
        if (trackToken.isBlank()) return@withContext PandoraApiResult.Success(null)
        if (userAuthToken == null || partnerId == null) {
            if (!reauthenticateIfNeeded()) {
                return@withContext PandoraApiResult.NotAuthenticated
            }
        }

        try {
            val initial = explainTrackInternal(trackToken)
            if (initial is PandoraApiResult.Success) return@withContext initial

            val errCode = (initial as? PandoraApiResult.ApiError)?.code
            if (errCode == 1003 || errCode == 1001 || errCode == 1000) {
                Log.i("PandoraApiClient", "Session expired during explainTrack (code $errCode). Re-authenticating...")
                if (reauthenticateIfNeeded()) {
                    return@withContext explainTrackInternal(trackToken)
                }
            }
            initial
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "Error explaining track: ${e.message}. Resetting connections...", e)
            resetNetworkConnections()
            try {
                if (reauthenticateIfNeeded()) {
                    return@withContext explainTrackInternal(trackToken)
                }
            } catch (retryEx: Exception) {
                Log.e("PandoraApiClient", "Retry explainTrack failed: ${retryEx.message}")
            }
            PandoraApiResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun explainTrackInternal(trackToken: String): PandoraApiResult<String?> {
        val uToken = userAuthToken ?: return PandoraApiResult.NotAuthenticated
        val pId = partnerId ?: return PandoraApiResult.NotAuthenticated
        val uId = userId ?: ""

        val payload = JSONObject().apply {
            put("trackToken", trackToken)
        }

        val rpc = postEncrypted("track.explainTrack", payload, uToken, pId, uId)
        if (rpc.httpCode !in 200..299) {
            Log.w("PandoraApiClient", "track.explainTrack HTTP ${rpc.httpCode} failed")
            return rpcFailure(rpc)
        }
        if (rpc.stat != "ok") {
            Log.w(
                "PandoraApiClient",
                "track.explainTrack failed: code=${rpc.code} message=${rpc.message}"
            )
            return rpcFailure(rpc)
        }

        val resultObj = rpc.result ?: return PandoraApiResult.Success(null)
        val explanationsArray = resultObj.optJSONArray("explanations") ?: return PandoraApiResult.Success(null)
        if (explanationsArray.length() == 0) return PandoraApiResult.Success(null)

        val traits = mutableListOf<String>()
        for (i in 0 until explanationsArray.length()) {
            val expItem = explanationsArray.optJSONObject(i) ?: continue
            val trait = expItem.optString("focusTraitName", "").trim()
            if (trait.isNotBlank()) {
                traits.add(trait)
            }
        }

        if (traits.isEmpty()) return PandoraApiResult.Success(null)

        // Format identically to libpiano response.c:
        // "We're playing this track because it features trait1, trait2 and trait3."
        val sb = StringBuilder("We're playing this track because it features ")
        for (i in traits.indices) {
            sb.append(traits[i])
            when {
                i < traits.size - 2 -> sb.append(", ")
                i == traits.size - 2 -> sb.append(" and ")
                else -> sb.append(".")
            }
        }
        return PandoraApiResult.Success(sb.toString())
    }

    suspend fun addFeedback(stationToken: String, trackToken: String, isPositive: Boolean): PandoraApiResult<Unit> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("station.addFeedback") {
            put("stationToken", stationToken)
            put("trackToken", trackToken)
            put("isPositive", isPositive)
        }.map { }
    }

    suspend fun addSongBookmark(trackToken: String): PandoraApiResult<Unit> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("bookmark.addSongBookmark") {
            put("trackToken", trackToken)
        }.map { }
    }

    suspend fun sleepSong(trackToken: String): PandoraApiResult<Unit> = withContext(Dispatchers.IO) {
        executeAuthenticatedRpc("user.sleepSong") {
            put("trackToken", trackToken)
        }.map { }
    }
}
