package com.aistudio.pianobar.kxuvzq.pandora

import android.util.Log
import com.aistudio.pianobar.kxuvzq.AppStrings
import com.aistudio.pianobar.kxuvzq.R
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

sealed class PandoraResult<out T> {
    data class Success<out T>(val value: T) : PandoraResult<T>()

    sealed class Failure(val detail: String) : PandoraResult<Nothing>() {
        data class Http(val httpCode: Int) : Failure("HTTP $httpCode")
        data class Api(val code: Int, val message: String) : Failure(message.ifBlank { "code $code" })
        data class Network(val message: String) : Failure(message.ifBlank { "network error" })
        data object NotAuthenticated : Failure("not authenticated")
    }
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

    private fun rpc(
        method: String,
        payload: JSONObject,
        uToken: String,
        pId: String,
        uId: String,
        failLabel: String = method
    ): PandoraResult<RpcResponse> {
        return try {
            val rpc = postEncrypted(method, payload, uToken, pId, uId)
            when {
                rpc.httpCode !in 200..299 -> {
                    Log.w("PandoraApiClient", "$failLabel: HTTP ${rpc.httpCode}")
                    PandoraResult.Failure.Http(rpc.httpCode)
                }
                !rpc.isOk -> {
                    Log.w("PandoraApiClient", "$failLabel: code=${rpc.code} message=${rpc.message}")
                    PandoraResult.Failure.Api(rpc.code, rpc.message)
                }
                else -> PandoraResult.Success(rpc)
            }
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "$failLabel error: ${e.message}")
            PandoraResult.Failure.Network(e.message ?: "")
        }
    }

    private fun authenticatedRpc(
        method: String,
        payload: JSONObject,
        failLabel: String = method
    ): PandoraResult<JSONObject> {
        val uToken = userAuthToken ?: return PandoraResult.Failure.NotAuthenticated
        val pId = partnerId ?: return PandoraResult.Failure.NotAuthenticated
        val uId = userId ?: ""
        return when (val result = rpc(method, payload, uToken, pId, uId, failLabel)) {
            is PandoraResult.Success -> PandoraResult.Success(result.value.result ?: JSONObject())
            is PandoraResult.Failure -> result
        }
    }

    private fun authenticatedCommand(method: String, payload: JSONObject): PandoraResult<Unit> =
        when (val result = authenticatedRpc(method, payload)) {
            is PandoraResult.Success -> PandoraResult.Success(Unit)
            is PandoraResult.Failure -> result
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

            val pToken = partnerAuthToken ?: return@withContext PandoraAuthResult.Error(
                AppStrings.get(R.string.auth_error_missing_partner_token)
            )
            val pId = partnerId ?: return@withContext PandoraAuthResult.Error(
                AppStrings.get(R.string.auth_error_missing_partner_id)
            )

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
                return@withContext PandoraAuthResult.Error(AppStrings.get(R.string.auth_error_http, code))
            }

            val json = JSONObject(respBody)
            val stat = json.optString("stat", "fail")
            if (stat != "ok") {
                val errorCode = json.optInt("code", -1)
                val serverMsg = json.optString("message", AppStrings.get(R.string.auth_error_rejected))
                // libpiano response.c: step 1 error 1002 is remapped to PIANO_RET_INVALID_LOGIN ("Invalid username and/or password.")
                val message = if (errorCode == 1002) {
                    AppStrings.get(R.string.auth_error_code, AppStrings.get(R.string.auth_error_invalid_login), 1002)
                } else {
                    AppStrings.get(R.string.auth_error_code, serverMsg, errorCode)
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
            val stations = when (val stationsResult = fetchUserStations(uAuthToken, pId, uId)) {
                is PandoraResult.Success -> stationsResult.value
                is PandoraResult.Failure -> emptyList()
            }
            PandoraAuthResult.Success(
                userAuthToken = uAuthToken,
                userId = uId,
                stations = stations,
                isSubscriber = isSubscriber
            )
        } catch (e: Exception) {
            Log.e("PandoraApiClient", "Error in login flow", e)
            PandoraAuthResult.Error(e.message ?: AppStrings.get(R.string.auth_error_network))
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
            return AppStrings.get(R.string.auth_error_partner_http, code)
        }

        val json = JSONObject(respBody)
        if (json.optString("stat") != "ok") {
            return json.optString("message", AppStrings.get(R.string.auth_error_partner_failed))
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
    ): PandoraResult<List<Station>> = withContext(Dispatchers.IO) {
        if (uAuthToken.isEmpty() || pId.isEmpty()) return@withContext PandoraResult.Failure.NotAuthenticated

        // libpiano request.c: case PIANO_REQUEST_GET_STATIONS
        val payload = JSONObject().apply { put("returnAllStations", true) }
        when (val result = rpc("user.getStationList", payload, uAuthToken, pId, uId, "Failed to retrieve stations")) {
            is PandoraResult.Success -> {
                val stationsArray = result.value.result?.optJSONArray("stations")
                    ?: return@withContext PandoraResult.Success(emptyList())
                try {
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
                    PandoraResult.Success(list.map { station ->
                        if (!station.isQuickMix && station.id in quickMixIds) {
                            station.copy(isInQuickMix = true)
                        } else {
                            station
                        }
                    })
                } catch (e: Exception) {
                    Log.e("PandoraApiClient", "Error parsing station list", e)
                    PandoraResult.Failure.Network(e.message ?: "")
                }
            }
            is PandoraResult.Failure -> result
        }
    }

    private fun firstMusicToken(result: JSONObject, listName: String): String? {
        val array = result.optJSONArray(listName) ?: return null
        for (i in 0 until array.length()) {
            val token = array.optJSONObject(i)?.optString("musicToken", "").orEmpty()
            if (token.isNotBlank()) return token
        }
        return null
    }

    suspend fun searchMusicToken(query: String): PandoraResult<String?> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext PandoraResult.Success(null)
        val payload = JSONObject().apply {
            put("searchText", trimmed)
            put("includeNearMatches", true)
            put("includeGenreStations", true)
        }
        when (val result = authenticatedRpc("music.search", payload)) {
            is PandoraResult.Success -> {
                val obj = result.value
                PandoraResult.Success(
                    firstMusicToken(obj, "artists")
                        ?: firstMusicToken(obj, "genreStations")
                        ?: firstMusicToken(obj, "songs")
                )
            }
            is PandoraResult.Failure -> result
        }
    }

    suspend fun createStation(musicToken: String): PandoraResult<Station> = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply { put("musicToken", musicToken) }
        when (val result = authenticatedRpc("station.createStation", payload)) {
            is PandoraResult.Success -> PandoraResult.Success(parseStation(result.value))
            is PandoraResult.Failure -> result
        }
    }

    suspend fun renameStation(stationToken: String, newName: String): PandoraResult<Unit> = withContext(Dispatchers.IO) {
        authenticatedCommand(
            "station.renameStation",
            JSONObject().apply {
                put("stationToken", stationToken)
                put("stationName", newName)
            }
        )
    }

    suspend fun deleteStation(stationToken: String): PandoraResult<Unit> = withContext(Dispatchers.IO) {
        authenticatedCommand("station.deleteStation", JSONObject().apply { put("stationToken", stationToken) })
    }

    suspend fun setQuickMix(stationIds: List<String>): PandoraResult<Unit> = withContext(Dispatchers.IO) {
        authenticatedCommand("user.setQuickMix", JSONObject().apply { put("quickMixStationIds", JSONArray(stationIds)) })
    }

    private fun parseStation(stObj: JSONObject, fallbackIndex: Int = 0): Station {
        val stId = stObj.optString("stationId", "station_$fallbackIndex")
        val stToken = stObj.optString("stationToken", stId)
        val stName = stObj.optString("stationName", AppStrings.get(R.string.station_name_fallback, fallbackIndex))
        val isQuickMix = stObj.optBoolean("isQuickMix", false)
        return Station(
            id = stToken,
            name = stName,
            description = AppStrings.get(R.string.station_description_fallback, stName),
            genre = if (isQuickMix) {
                AppStrings.get(R.string.station_quickmix_name)
            } else {
                AppStrings.get(R.string.pandora_radio_default)
            },
            isQuickMix = isQuickMix,
            isCustom = !isQuickMix,
            defaultTracks = emptyList()
        )
    }

    suspend fun fetchStationPlaylist(stationTokenOrId: String, highQuality: Boolean = false): PandoraResult<List<Track>> = withContext(Dispatchers.IO) {
        if (userAuthToken == null || partnerId == null) {
            if (!reauthenticateIfNeeded()) {
                return@withContext PandoraResult.Failure.NotAuthenticated
            }
        }
        val uToken = userAuthToken ?: return@withContext PandoraResult.Failure.NotAuthenticated
        val pId = partnerId ?: return@withContext PandoraResult.Failure.NotAuthenticated
        val uId = userId ?: ""

        // libpiano request.c: case PIANO_REQUEST_GET_PLAYLIST
        val playlistPayload = JSONObject().apply {
            put("stationToken", stationTokenOrId)
            put("includeTrackLength", true)
            put("additionalAudioUrl", "HTTP_128_MP3,HTTP_64_AACPLUS_ADTS,HTTP_32_AACPLUS_ADTS")
        }

        when (
            val result = rpc(
                "station.getPlaylist",
                playlistPayload,
                uToken, pId, uId,
                failLabel = "Failed to retrieve playlist"
            )
        ) {
            is PandoraResult.Success ->
                PandoraResult.Success(parsePlaylistTracks(result.value.result, stationTokenOrId, highQuality))
            is PandoraResult.Failure.Api -> {
                // Session expired / auth invalid -> re-authenticate and retry once
                if (result.code == 1003 || result.code == 1001 || result.code == 1000) {
                    Log.i("PandoraApiClient", "Session token expired (code ${result.code}). Re-authenticating...")
                    if (reauthenticateIfNeeded()) {
                        fetchStationPlaylistInternal(stationTokenOrId, highQuality)
                    } else {
                        result
                    }
                } else {
                    result
                }
            }
            is PandoraResult.Failure.Network -> {
                Log.e("PandoraApiClient", "Error fetching playlist: ${result.message}. Attempting network reset and re-auth...")
                resetNetworkConnections()
                // If network route changed (e.g. Tailscale or VPN toggled), re-authenticate and retry once
                val retried = try {
                    if (reauthenticateIfNeeded()) {
                        Log.i("PandoraApiClient", "Re-authenticated after network error. Retrying playlist fetch...")
                        fetchStationPlaylistInternal(stationTokenOrId, highQuality)
                    } else {
                        null
                    }
                } catch (retryEx: Exception) {
                    Log.e("PandoraApiClient", "Retry failed: ${retryEx.message}")
                    null
                }
                retried ?: result
            }
            is PandoraResult.Failure.Http, is PandoraResult.Failure.NotAuthenticated -> result
        }
    }

    private fun fetchStationPlaylistInternal(stationTokenOrId: String, highQuality: Boolean): PandoraResult<List<Track>> {
        val uToken = userAuthToken ?: return PandoraResult.Failure.NotAuthenticated
        val pId = partnerId ?: return PandoraResult.Failure.NotAuthenticated
        val uId = userId ?: ""

        val playlistPayload = JSONObject().apply {
            put("stationToken", stationTokenOrId)
            put("includeTrackLength", true)
            put("additionalAudioUrl", "HTTP_128_MP3,HTTP_64_AACPLUS_ADTS,HTTP_32_AACPLUS_ADTS")
        }
        return when (
            val result = rpc(
                "station.getPlaylist",
                playlistPayload,
                uToken, pId, uId,
                failLabel = "Failed to retrieve playlist"
            )
        ) {
            is PandoraResult.Success -> PandoraResult.Success(parsePlaylistTracks(result.value.result, stationTokenOrId, highQuality))
            is PandoraResult.Failure -> result
        }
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

            val artistName = item.optString("artistName", AppStrings.get(R.string.artist_name_fallback))
            val albumName = item.optString("albumName", AppStrings.get(R.string.pandora_radio_default))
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
    suspend fun explainTrack(trackToken: String): PandoraResult<String> = withContext(Dispatchers.IO) {
        if (trackToken.isBlank()) return@withContext PandoraResult.Success("")
        if (userAuthToken == null || partnerId == null) {
            if (!reauthenticateIfNeeded()) {
                return@withContext PandoraResult.Failure.NotAuthenticated
            }
        }

        when (val result = explainTrackInternal(trackToken)) {
            is PandoraResult.Success -> result
            is PandoraResult.Failure.Api -> {
                if (result.code == 1003 || result.code == 1001 || result.code == 1000) {
                    Log.i("PandoraApiClient", "Session expired during explainTrack (code ${result.code}). Re-authenticating...")
                    if (reauthenticateIfNeeded()) explainTrackInternal(trackToken) else result
                } else {
                    result
                }
            }
            is PandoraResult.Failure.Network -> {
                Log.e("PandoraApiClient", "Error explaining track: ${result.message}. Resetting connections...")
                resetNetworkConnections()
                val retried = try {
                    if (reauthenticateIfNeeded()) explainTrackInternal(trackToken) else null
                } catch (retryEx: Exception) {
                    Log.e("PandoraApiClient", "Retry explainTrack failed: ${retryEx.message}")
                    null
                }
                retried ?: result
            }
            is PandoraResult.Failure.Http, is PandoraResult.Failure.NotAuthenticated -> result
        }
    }

    private fun explainTrackInternal(trackToken: String): PandoraResult<String> {
        val uToken = userAuthToken ?: return PandoraResult.Failure.NotAuthenticated
        val pId = partnerId ?: return PandoraResult.Failure.NotAuthenticated
        val uId = userId ?: ""

        val payload = JSONObject().apply { put("trackToken", trackToken) }

        return when (
            val result = rpc(
                "track.explainTrack",
                payload,
                uToken, pId, uId,
                failLabel = "track.explainTrack failed"
            )
        ) {
            is PandoraResult.Success -> {
                val explanationsArray = result.value.result?.optJSONArray("explanations")
                if (explanationsArray == null || explanationsArray.length() == 0) {
                    return PandoraResult.Success("")
                }

                val traits = mutableListOf<String>()
                for (i in 0 until explanationsArray.length()) {
                    val expItem = explanationsArray.optJSONObject(i) ?: continue
                    val trait = expItem.optString("focusTraitName", "").trim()
                    if (trait.isNotBlank()) {
                        traits.add(trait)
                    }
                }
                if (traits.isEmpty()) return PandoraResult.Success("")

                // Format identically to libpiano response.c:
                // "We're playing this track because it features trait1, trait2 and trait3."
                val sb = StringBuilder(AppStrings.get(R.string.explain_prefix))
                for (i in traits.indices) {
                    sb.append(traits[i])
                    when {
                        i < traits.size - 2 -> sb.append(AppStrings.get(R.string.explain_separator))
                        i == traits.size - 2 -> sb.append(AppStrings.get(R.string.explain_last_separator))
                        else -> sb.append(".")
                    }
                }
                PandoraResult.Success(sb.toString())
            }
            is PandoraResult.Failure -> result
        }
    }

    suspend fun addFeedback(stationToken: String, trackToken: String, isPositive: Boolean): PandoraResult<Unit> = withContext(Dispatchers.IO) {
        authenticatedCommand(
            "station.addFeedback",
            JSONObject().apply {
                put("stationToken", stationToken)
                put("trackToken", trackToken)
                put("isPositive", isPositive)
            }
        )
    }

    suspend fun addSongBookmark(trackToken: String): PandoraResult<Unit> = withContext(Dispatchers.IO) {
        authenticatedCommand(
            "bookmark.addSongBookmark",
            JSONObject().apply { put("trackToken", trackToken) }
        )
    }

    suspend fun sleepSong(trackToken: String): PandoraResult<Unit> = withContext(Dispatchers.IO) {
        authenticatedCommand(
            "user.sleepSong",
            JSONObject().apply { put("trackToken", trackToken) }
        )
    }
}
