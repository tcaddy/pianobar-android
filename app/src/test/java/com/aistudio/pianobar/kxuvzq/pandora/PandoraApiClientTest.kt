package com.aistudio.pianobar.kxuvzq.pandora

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig
import com.github.tomakehurst.wiremock.http.Fault
import com.github.tomakehurst.wiremock.stubbing.Scenario
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import okhttp3.OkHttpClient

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PandoraApiClientTest {

    private lateinit var wireMock: WireMockServer
    private lateinit var endpoint: String

    @Before
    fun setUp() {
        wireMock = WireMockServer(wireMockConfig().dynamicPort())
        wireMock.start()
        endpoint = "http://127.0.0.1:${wireMock.port()}/services/json/"
    }

    @After
    fun tearDown() {
        wireMock.stop()
    }

    private fun encryptSyncTime(unixSec: Long): String {
        val plain = "abcd$unixSec".toByteArray(Charsets.UTF_8)
        val paddedLen = if (plain.size % 8 == 0) plain.size else plain.size + (8 - plain.size % 8)
        val padded = ByteArray(paddedLen)
        System.arraycopy(plain, 0, padded, 0, plain.size)
        val cipher = Cipher.getInstance("Blowfish/ECB/NoPadding")
        val key = SecretKeySpec("R=U!LH\$O2B#".toByteArray(Charsets.UTF_8), "Blowfish")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.doFinal(padded).joinToString("") { "%02x".format(it) }
    }

    private fun decryptClientPayload(cipherHex: String): JSONObject {
        val len = cipherHex.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(cipherHex[i], 16) shl 4) +
                Character.digit(cipherHex[i + 1], 16)).toByte()
            i += 2
        }
        val cipher = Cipher.getInstance("Blowfish/ECB/NoPadding")
        val key = SecretKeySpec("6#26FRL\$ZWD".toByteArray(Charsets.UTF_8), "Blowfish")
        cipher.init(Cipher.DECRYPT_MODE, key)
        val raw = String(cipher.doFinal(data), Charsets.UTF_8).trimEnd('\u0000')
        return JSONObject(raw)
    }

    private fun partnerOkJson(): String = JSONObject().apply {
        put("stat", "ok")
        put("result", JSONObject().apply {
            put("partnerId", "p1")
            put("partnerAuthToken", "ptok")
            put("syncTime", encryptSyncTime(System.currentTimeMillis() / 1000L))
        })
    }.toString()

    private fun userOkJson(token: String = "utok"): String = JSONObject().apply {
        put("stat", "ok")
        put("result", JSONObject().apply {
            put("userAuthToken", token)
            put("userId", "u1")
        })
    }.toString()

    private fun stubHandshake(
        userToken: String = "utok",
        stationsBody: String = """{"stat":"ok","result":{"stations":[]}}"""
    ) {
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.partnerLogin"))
                .willReturn(aResponse().withStatus(200).withBody(partnerOkJson()))
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.userLogin"))
                .willReturn(aResponse().withStatus(200).withBody(userOkJson(userToken)))
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("user.getStationList"))
                .willReturn(aResponse().withStatus(200).withBody(stationsBody))
        )
    }

    @Test
    fun loginAndFetchStations_distinguishesCode1002FromHttpErrorsAndNetworkFaults() = runBlocking {
        stubHandshake()
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.userLogin"))
                .willReturn(
                    aResponse().withStatus(200)
                        .withBody("""{"stat":"fail","code":1002,"message":"AUTH_INVALID_USERNAME_PASSWORD"}""")
                )
        )

        val api = PandoraApiClient(baseEndpoint = endpoint)

        val invalidCreds = api.loginAndFetchStations("user@example.com", "bad")
        assertTrue(invalidCreds is PandoraAuthResult.Error)
        val err1002 = invalidCreds as PandoraAuthResult.Error
        assertEquals(1002, err1002.code)
        assertTrue(err1002.message.contains("Invalid username and/or password"))

        // Verify HTTP 503 on partner handshake yields transient error (code == null)
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.partnerLogin"))
                .willReturn(aResponse().withStatus(503).withBody("Service Unavailable"))
        )
        val httpErr = api.loginAndFetchStations("user@example.com", "secret")
        assertTrue(httpErr is PandoraAuthResult.Error)
        assertNull((httpErr as PandoraAuthResult.Error).code)
        assertTrue(httpErr.message.contains("HTTP 503"))

        // Verify WireMock TCP reset fault yields transient network error (code == null)
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.partnerLogin"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
        )
        val faultErr = api.loginAndFetchStations("user@example.com", "secret")
        assertTrue(faultErr is PandoraAuthResult.Error)
        assertNull((faultErr as PandoraAuthResult.Error).code)
    }

    @Test
    fun fetchStationPlaylist_autoReauthenticatesAcross1001_1003_andFaultTimeoutScenarios() = runBlocking {
        stubHandshake("utok-initial")

        val playlistBody1 = JSONObject().apply {
            put("stat", "ok")
            put("result", JSONObject().apply {
                put("items", JSONArray().apply {
                    put(JSONObject().apply {
                        put("songName", "River Flows")
                        put("artistName", "Yiruma")
                        put("albumName", "First Love")
                        put("trackToken", "tok-a")
                        put("songDuration", 190L)
                        put("albumArtUrl", "http://img.example.com/cover1.jpg")
                        put("audioUrlMap", JSONObject().apply {
                            put("highQuality", JSONObject().apply {
                                put("audioUrl", "http://audio.example.com/stream1.mp4")
                                put("encoding", "aacplus")
                                put("bitrate", "64")
                            })
                        })
                    })
                })
            })
        }.toString()

        val playlistBody2 = JSONObject().apply {
            put("stat", "ok")
            put("result", JSONObject().apply {
                put("items", JSONArray().apply {
                    put(JSONObject().apply {
                        put("songName", "Moonlight")
                        put("artistName", "Beethoven")
                        put("albumName", "Sonatas")
                        put("trackToken", "tok-b")
                        put("songDuration", 240L)
                        put("audioUrl", "http://audio.example.com/stream2.mp3")
                    })
                })
            })
        }.toString()

        val playlistBody3 = JSONObject().apply {
            put("stat", "ok")
            put("result", JSONObject().apply {
                put("items", JSONArray().apply {
                    put(JSONObject().apply {
                        put("songName", "Gymnopedie")
                        put("artistName", "Satie")
                        put("albumName", "Works")
                        put("trackToken", "tok-c")
                        put("songDuration", 200L)
                        put("audioUrl", "https://audio.example.com/stream3.aac")
                    })
                })
            })
        }.toString()

        // Stateful WireMock Scenario: 1001 -> ok -> 1003 -> ok -> slow timeout fault -> ok
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SessionAndNetworkRecovery")
                .whenScenarioStateIs(Scenario.STARTED)
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"fail","code":1001,"message":"Invalid auth"}"""))
                .willSetStateTo("REAUTH_1001_OK")
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SessionAndNetworkRecovery")
                .whenScenarioStateIs("REAUTH_1001_OK")
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withStatus(200).withBody(playlistBody1))
                .willSetStateTo("EXPIRE_1003")
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SessionAndNetworkRecovery")
                .whenScenarioStateIs("EXPIRE_1003")
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"fail","code":1003,"message":"Partner unauth"}"""))
                .willSetStateTo("REAUTH_1003_OK")
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SessionAndNetworkRecovery")
                .whenScenarioStateIs("REAUTH_1003_OK")
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withStatus(200).withBody(playlistBody2))
                .willSetStateTo("DELAYED_SOCKET")
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SessionAndNetworkRecovery")
                .whenScenarioStateIs("DELAYED_SOCKET")
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withFixedDelay(500).withStatus(200).withBody(playlistBody3))
                .willSetStateTo("AFTER_TIMEOUT_OK")
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SessionAndNetworkRecovery")
                .whenScenarioStateIs("AFTER_TIMEOUT_OK")
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withStatus(200).withBody(playlistBody3))
        )

        val shortTimeoutClient = OkHttpClient.Builder()
            .connectTimeout(200, TimeUnit.MILLISECONDS)
            .readTimeout(200, TimeUnit.MILLISECONDS)
            .callTimeout(200, TimeUnit.MILLISECONDS)
            .build()
        val api = PandoraApiClient(baseEndpoint = endpoint, httpClient = shortTimeoutClient)
        assertTrue(api.loginAndFetchStations("user@example.com", "secret") is PandoraAuthResult.Success)

        val batch1 = api.fetchStationPlaylist("st-1").valueOrNull!!
        assertEquals(1, batch1.size)
        assertEquals("https://audio.example.com/stream1.mp4", batch1[0].streamUrl)
        assertEquals("https://img.example.com/cover1.jpg", batch1[0].artworkUrl)

        val batch2 = api.fetchStationPlaylist("st-1").valueOrNull!!
        assertEquals(1, batch2.size)
        assertEquals("https://audio.example.com/stream2.mp3", batch2[0].streamUrl)

        val batch3 = api.fetchStationPlaylist("st-1").valueOrNull!!
        assertEquals(1, batch3.size)
        assertEquals("Gymnopedie", batch3[0].title)

        // Initial login (1) + 1001 reauth (1) + 1003 reauth (1) + timeout recovery reauth (1) = 4 userLogins
        wireMock.verify(
            4,
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.userLogin"))
                .withHeader("User-Agent", equalTo("pianobar-2024.12.21"))
        )
    }

    @Test
    fun feedbackBookmarkAndSleepSong_encryptPayloadsAndParseResponseStatus() = runBlocking {
        stubHandshake()
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.addFeedback"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"ok","result":{}}"""))
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("bookmark.addSongBookmark"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"ok","result":{}}"""))
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SleepSong")
                .whenScenarioStateIs(Scenario.STARTED)
                .withQueryParam("method", equalTo("user.sleepSong"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"ok","result":{}}"""))
                .willSetStateTo("SLEEP_FAIL")
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .inScenario("SleepSong")
                .whenScenarioStateIs("SLEEP_FAIL")
                .withQueryParam("method", equalTo("user.sleepSong"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"fail","code":1000,"message":"Rejected"}"""))
        )

        val api = PandoraApiClient(baseEndpoint = endpoint)
        api.loginAndFetchStations("user@example.com", "secret")

        assertTrue(api.addFeedback(stationToken = "st-9", trackToken = "tr-1", isPositive = true).isSuccess)
        assertTrue(api.addFeedback(stationToken = "st-9", trackToken = "tr-2", isPositive = false).isSuccess)
        assertTrue(api.addSongBookmark(trackToken = "tr-3").isSuccess)
        assertTrue(api.sleepSong(trackToken = "tr-4").isSuccess)
        assertFalse(api.sleepSong(trackToken = "tr-4").isSuccess)

        val feedbackRequests = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.addFeedback"))
                .withQueryParam("auth_token", equalTo("utok"))
                .withQueryParam("partner_id", equalTo("p1"))
                .withQueryParam("user_id", equalTo("u1"))
        )
        assertEquals(2, feedbackRequests.size)
        val lovePayload = decryptClientPayload(feedbackRequests[0].bodyAsString)
        assertEquals("st-9", lovePayload.getString("stationToken"))
        assertEquals("tr-1", lovePayload.getString("trackToken"))
        assertTrue(lovePayload.getBoolean("isPositive"))
        val banPayload = decryptClientPayload(feedbackRequests[1].bodyAsString)
        assertFalse(banPayload.getBoolean("isPositive"))

        val bookmarkRequests = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("bookmark.addSongBookmark"))
        )
        assertEquals(1, bookmarkRequests.size)
        assertEquals("tr-3", decryptClientPayload(bookmarkRequests[0].bodyAsString).getString("trackToken"))

        val sleepRequests = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("user.sleepSong"))
        )
        assertEquals(2, sleepRequests.size)
        assertEquals("tr-4", decryptClientPayload(sleepRequests[0].bodyAsString).getString("trackToken"))
    }

    @Test
    fun failureResponses_logOnlyCodeAndMessage_notBody() = runBlocking {
        stubHandshake()
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(
                    aResponse().withStatus(200)
                        .withBody("""{"stat":"fail","code":1003,"message":"Token expired","debug":"BODY_SECRET_MARKER"}""")
                )
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("track.explainTrack"))
                .willReturn(
                    aResponse().withStatus(200)
                        .withBody("""{"stat":"fail","code":1000,"message":"Explain failed","debug":"BODY_SECRET_MARKER"}""")
                )
        )
        val api = PandoraApiClient(baseEndpoint = endpoint)
        assertTrue(api.loginAndFetchStations("user@example.com", "secret") is PandoraAuthResult.Success)

        ShadowLog.clear()
        api.fetchStationPlaylist("st-1")
        assertNull(api.explainTrack("tr-1").valueOrNull)

        val logs = ShadowLog.getLogs().map { it.msg }
        assertTrue(logs.any { it.contains("Failed to retrieve playlist: code=1003") })
        assertTrue(logs.any { it.contains("track.explainTrack failed: code=1000") })
        assertFalse(logs.any { it.contains("BODY_SECRET_MARKER") })
    }

    @Test
    fun login_requestsAndParsesSubscriberStatus_andPlaylistQualityFollowsPreference() = runBlocking {
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.partnerLogin"))
                .willReturn(aResponse().withStatus(200).withBody(partnerOkJson()))
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.userLogin"))
                .willReturn(
                    aResponse().withStatus(200).withBody(
                        JSONObject().apply {
                            put("stat", "ok")
                            put("result", JSONObject().apply {
                                put("userAuthToken", "utok")
                                put("userId", "u1")
                                put("isSubscriber", true)
                            })
                        }.toString()
                    )
                )
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("user.getStationList"))
                .willReturn(aResponse().withStatus(200).withBody("""{"stat":"ok","result":{"stations":[]}}"""))
        )
        val playlistBody = JSONObject().apply {
            put("stat", "ok")
            put("result", JSONObject().apply {
                put("items", JSONArray().apply {
                    put(JSONObject().apply {
                        put("songName", "Quality Test")
                        put("artistName", "Artist")
                        put("albumName", "Album")
                        put("trackToken", "tok-q")
                        put("songDuration", 180L)
                        put("audioUrlMap", JSONObject().apply {
                            put("highQuality", JSONObject().apply {
                                put("audioUrl", "http://audio.example.com/hq.mp3")
                                put("encoding", "mp3")
                                put("bitrate", "192")
                            })
                            put("mediumQuality", JSONObject().apply {
                                put("audioUrl", "http://audio.example.com/std.aac")
                                put("encoding", "aacplus")
                                put("bitrate", "64")
                            })
                        })
                    })
                })
            })
        }.toString()
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.getPlaylist"))
                .willReturn(aResponse().withStatus(200).withBody(playlistBody))
        )

        val api = PandoraApiClient(baseEndpoint = endpoint)
        val login = api.loginAndFetchStations("user@example.com", "secret")
        assertTrue(login is PandoraAuthResult.Success)
        assertTrue((login as PandoraAuthResult.Success).isSubscriber)

        val loginRequest = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("auth.userLogin"))
        ).single()
        assertTrue(decryptClientPayload(loginRequest.bodyAsString).getBoolean("returnIsSubscriber"))

        val highQuality = api.fetchStationPlaylist("st-1", highQuality = true).valueOrNull!!
        assertEquals("https://audio.example.com/hq.mp3", highQuality.single().streamUrl)
        val standard = api.fetchStationPlaylist("st-1", highQuality = false).valueOrNull!!
        assertEquals("https://audio.example.com/std.aac", standard.single().streamUrl)
    }

    @Test
    fun stationCrudAndQuickMix_sendEncryptedPayloadsAndParseStations() = runBlocking {
        val stationsBody = JSONObject().apply {
            put("stat", "ok")
            put("result", JSONObject().apply {
                put("stations", JSONArray().apply {
                    put(JSONObject().apply {
                        put("stationToken", "qm-tok")
                        put("stationId", "qm-tok")
                        put("stationName", "QuickMix")
                        put("isQuickMix", true)
                        put("quickMixStationIds", JSONArray().put("st-2"))
                    })
                    put(JSONObject().apply {
                        put("stationToken", "st-2")
                        put("stationId", "st-2")
                        put("stationName", "Two Radio")
                    })
                    put(JSONObject().apply {
                        put("stationToken", "st-3")
                        put("stationId", "st-3")
                        put("stationName", "Three Radio")
                    })
                })
            })
        }.toString()
        stubHandshake(stationsBody = stationsBody)
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("music.search"))
                .willReturn(
                    aResponse().withStatus(200).withBody(
                        JSONObject().apply {
                            put("stat", "ok")
                            put("result", JSONObject().apply {
                                put("artists", JSONArray().put(JSONObject().apply {
                                    put("artistName", "Miles Davis")
                                    put("musicToken", "R123")
                                }))
                                put("songs", JSONArray())
                                put("genreStations", JSONArray())
                            })
                        }.toString()
                    )
                )
        )
        wireMock.stubFor(
            post(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.createStation"))
                .willReturn(
                    aResponse().withStatus(200).withBody(
                        JSONObject().apply {
                            put("stat", "ok")
                            put("result", JSONObject().apply {
                                put("stationId", "st-new")
                                put("stationToken", "st-new")
                                put("stationName", "Miles Davis Radio")
                                put("isQuickMix", false)
                            })
                        }.toString()
                    )
                )
        )
        listOf("station.renameStation", "station.deleteStation", "user.setQuickMix").forEach { method ->
            wireMock.stubFor(
                post(urlPathEqualTo("/services/json/"))
                    .withQueryParam("method", equalTo(method))
                    .willReturn(aResponse().withStatus(200).withBody("""{"stat":"ok","result":{}}"""))
            )
        }

        val api = PandoraApiClient(baseEndpoint = endpoint)
        assertTrue(api.loginAndFetchStations("user@example.com", "secret") is PandoraAuthResult.Success)

        assertEquals("R123", api.searchMusicToken("Miles Davis").valueOrNull)
        val created = api.createStation("R123").valueOrNull!!
        assertEquals("st-new", created.id)
        assertEquals("Miles Davis Radio", created.name)
        assertTrue(api.renameStation("st-new", "Road Trip").isSuccess)
        assertTrue(api.setQuickMix(listOf("st-new", "st-2")).isSuccess)
        assertTrue(api.deleteStation("st-new").isSuccess)

        val stations = api.fetchUserStations().valueOrNull!!
        assertEquals(3, stations.size)
        assertTrue(stations.first { it.id == "qm-tok" }.isQuickMix)
        assertTrue(stations.first { it.id == "st-2" }.isInQuickMix)
        assertFalse(stations.first { it.id == "st-3" }.isInQuickMix)

        val searchRequest = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("music.search"))
        ).single()
        val searchPayload = decryptClientPayload(searchRequest.bodyAsString)
        assertEquals("Miles Davis", searchPayload.getString("searchText"))
        assertTrue(searchPayload.getBoolean("includeNearMatches"))
        assertTrue(searchPayload.getBoolean("includeGenreStations"))
        assertEquals("utok", searchPayload.getString("userAuthToken"))

        val createRequest = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.createStation"))
        ).single()
        assertEquals("R123", decryptClientPayload(createRequest.bodyAsString).getString("musicToken"))

        val renameRequest = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.renameStation"))
        ).single()
        val renamePayload = decryptClientPayload(renameRequest.bodyAsString)
        assertEquals("st-new", renamePayload.getString("stationToken"))
        assertEquals("Road Trip", renamePayload.getString("stationName"))

        val quickMixRequest = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("user.setQuickMix"))
        ).single()
        val quickMixIds = decryptClientPayload(quickMixRequest.bodyAsString).getJSONArray("quickMixStationIds")
        assertEquals(2, quickMixIds.length())
        assertEquals("st-new", quickMixIds.getString(0))
        assertEquals("st-2", quickMixIds.getString(1))

        val deleteRequest = wireMock.findAll(
            postRequestedFor(urlPathEqualTo("/services/json/"))
                .withQueryParam("method", equalTo("station.deleteStation"))
                .withQueryParam("auth_token", equalTo("utok"))
                .withQueryParam("partner_id", equalTo("p1"))
                .withQueryParam("user_id", equalTo("u1"))
        ).single()
        assertEquals("st-new", decryptClientPayload(deleteRequest.bodyAsString).getString("stationToken"))
    }

    @Test
    fun nonLoginMethods_mapHttpApiAndNetworkErrorsToDistinctResults() = runBlocking {
        stubHandshake()
        val api = PandoraApiClient(baseEndpoint = endpoint)
        assertTrue(api.loginAndFetchStations("user@example.com", "secret") is PandoraAuthResult.Success)

        val calls: List<Pair<String, suspend () -> PandoraApiResult<*>>> = listOf(
            "user.getStationList" to { api.fetchUserStations() },
            "station.getPlaylist" to { api.fetchStationPlaylist("st-1") },
            "track.explainTrack" to { api.explainTrack("tr-1") },
            "music.search" to { api.searchMusicToken("Miles Davis") },
            "station.createStation" to { api.createStation("R123") },
            "station.renameStation" to { api.renameStation("st-1", "New") },
            "station.deleteStation" to { api.deleteStation("st-1") },
            "user.setQuickMix" to { api.setQuickMix(listOf("st-1")) },
            "station.addFeedback" to { api.addFeedback("st-1", "tr-1", true) },
            "bookmark.addSongBookmark" to { api.addSongBookmark("tr-1") },
            "user.sleepSong" to { api.sleepSong("tr-1") }
        )

        for ((method, call) in calls) {
            wireMock.resetAll()
            wireMock.stubFor(
                post(urlPathEqualTo("/services/json/"))
                    .withQueryParam("method", equalTo(method))
                    .willReturn(
                        aResponse().withStatus(200)
                            .withBody("""{"stat":"fail","code":1002,"message":"AUTH_INVALID_USERNAME_PASSWORD"}""")
                    )
            )
            val apiErr = call()
            assertTrue("$method: expected ApiError, got $apiErr", apiErr is PandoraApiResult.ApiError)
            assertEquals(1002, (apiErr as PandoraApiResult.ApiError).code)
            assertEquals("AUTH_INVALID_USERNAME_PASSWORD", apiErr.message)

            wireMock.resetAll()
            wireMock.stubFor(
                post(urlPathEqualTo("/services/json/"))
                    .withQueryParam("method", equalTo(method))
                    .willReturn(aResponse().withStatus(500).withBody("Server Error"))
            )
            val httpErr = call()
            assertTrue("$method: expected HttpError, got $httpErr", httpErr is PandoraApiResult.HttpError)
            assertEquals(500, (httpErr as PandoraApiResult.HttpError).httpCode)

            wireMock.resetAll()
            wireMock.stubFor(
                post(urlPathEqualTo("/services/json/"))
                    .withQueryParam("method", equalTo(method))
                    .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
            )
            val netErr = call()
            assertTrue("$method: expected NetworkError, got $netErr", netErr is PandoraApiResult.NetworkError)
        }
    }

    @Test
    fun nonLoginMethods_returnNotAuthenticatedWithoutSession() = runBlocking {
        val api = PandoraApiClient(baseEndpoint = endpoint + "missing/")
        assertTrue(api.fetchUserStations() is PandoraApiResult.NotAuthenticated)
        assertTrue(api.fetchStationPlaylist("st-1") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.explainTrack("tr-1") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.searchMusicToken("Miles Davis") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.createStation("R123") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.renameStation("st-1", "New") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.deleteStation("st-1") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.setQuickMix(listOf("st-1")) is PandoraApiResult.NotAuthenticated)
        assertTrue(api.addFeedback("st-1", "tr-1", true) is PandoraApiResult.NotAuthenticated)
        assertTrue(api.addSongBookmark("tr-1") is PandoraApiResult.NotAuthenticated)
        assertTrue(api.sleepSong("tr-1") is PandoraApiResult.NotAuthenticated)
    }
}
