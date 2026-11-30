package com.bluewink.android

import com.bluewink.android.api.BluelinkUsaClient
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AuthConfig
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.Manufacturer
import com.bluewink.android.model.Region
import com.bluewink.android.model.TempUnit
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.InMemoryKeyValueStore
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BluelinkUsaClientTest {
    private lateinit var server: MockWebServer

    private val usaConfig = AppConfig(
        manufacturer = Manufacturer.HYUNDAI,
        auth = AuthConfig(
            username = "driver+ev@example.com",
            password = "super-secret-password-999",
            pin = "7890",
            region = Region.USA,
        ),
        tempUnit = TempUnit.F,
        distanceUnit = DistanceUnit.MI,
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun loginAndStatus_sendsGen3_encodesEmail_parsesTimestamp_andRedactsLogs() = runTest {
        val logs = mutableListOf<String>()
        var capturedGenHeader: String? = null
        var capturedEnrollmentPath: String? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("v2/ac/oauth/token") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"access_token":"live-access-token-abc","refresh_token":"live-refresh-token-xyz","expires_in":"3600"}""")
                    path.contains("ac/v2/enrollment/details/") -> {
                        capturedEnrollmentPath = path
                        MockResponse()
                            .setResponseCode(200)
                            .setBody(
                                """{
                                  "enrolledVehicleDetails": [{
                                    "vehicleDetails": {
                                      "regid": "reg-2025",
                                      "vin": "KM8KR4AEXSU000001",
                                      "nickName": "My IONIQ 5",
                                      "modelCode": "IONIQ 5",
                                      "modelYear": "2025",
                                      "odometer": 12345
                                    }
                                  }]
                                }""",
                            )
                    }
                    path.contains("ac/v2/rcs/rvs/vehicleStatus") -> {
                        capturedGenHeader = request.getHeader("gen")
                        MockResponse()
                            .setResponseCode(200)
                            .setBody(
                                """{
                                  "vehicleStatus": {
                                    "dateTime": "20261130025500",
                                    "doorLock": true,
                                    "airCtrlOn": false,
                                    "battery": {"batSoc": 92},
                                    "evStatus": {
                                      "batteryCharge": false,
                                      "batteryPlugin": 0,
                                      "batteryStatus": 78,
                                      "drvDistance": [{"rangeByFuel": {"evModeRange": {"value": 235}}}]
                                    }
                                  }
                                }""",
                            )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val storage = BluewinkStorage(InMemoryKeyValueStore())
        val client = BluelinkUsaClient(
            initialConfig = usaConfig,
            storage = storage,
            baseUrl = server.url("/").toString(),
            pollDelayMs = 0L,
            logger = { logs += it },
        )

        client.init(refreshAuth = true)

        assertFalse(client.loginFailed)
        assertEquals("3", capturedGenHeader)
        assertTrue(capturedEnrollmentPath.orEmpty().contains("driver%2Bev%40example.com"))

        val snapshot = client.getCachedSnapshot()
        assertNotNull(snapshot)
        assertEquals("2025", snapshot!!.car.modelYear)
        assertEquals(78.0, snapshot.status.soc, 0.01)
        assertEquals(235, snapshot.status.range)
        assertEquals(12345, snapshot.status.odometer)
        assertEquals(92, snapshot.status.twelveSoc)

        val allLogs = logs.joinToString("\n")
        assertFalse(allLogs.contains("super-secret-password-999"))
        assertFalse(allLogs.contains("7890"))
        assertFalse(allLogs.contains("live-access-token-abc"))
        assertFalse(allLogs.contains("live-refresh-token-xyz"))
        assertFalse(allLogs.contains("driver+ev@example.com"))
        assertFalse(allLogs.contains("driver%2Bev%40example.com"))
        assertTrue(allLogs.contains("[REDACTED]"))
    }

    @Test
    fun refreshLogin_preservesExistingRefreshTokenWhenNotRotated() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("v2/ac/oauth/token/refresh") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"access_token":"rotated-access-tok","expires_in":"3600"}""")
                    path.contains("v2/ac/oauth/token") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"access_token":"initial-tok","refresh_token":"keep-this-refresh","expires_in":"3600"}""")
                    path.contains("ac/v2/enrollment/details/") -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"enrolledVehicleDetails":[{"vehicleDetails":{"regid":"r1","vin":"VIN1","nickName":"Car","modelCode":"IONIQ 5","modelYear":"2024"}}]}""",
                        )
                    path.contains("ac/v2/rcs/rvs/vehicleStatus") -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"vehicleStatus":{"dateTime":"2026-11-30T02:55:00Z","doorLock":true,"airCtrlOn":false,"evStatus":{"batteryStatus":80,"batteryCharge":false,"batteryPlugin":0}}}""",
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val storage = BluewinkStorage(InMemoryKeyValueStore())
        val client = BluelinkUsaClient(
            initialConfig = usaConfig,
            storage = storage,
            baseUrl = server.url("/").toString(),
            pollDelayMs = 0L,
            logger = {},
        )

        client.init(refreshAuth = true)
        client.refreshLogin(force = true)

        val savedSession = storage.loadSession()
        assertNotNull(savedSession)
        assertEquals("rotated-access-tok", savedSession!!.tokens.accessToken)
        assertEquals("keep-this-refresh", savedSession.tokens.refreshToken)
    }

    @Test
    fun doesNotRetryOnHttp400() = runTest {
        var refreshAttempts = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("v2/ac/oauth/token/refresh") -> {
                        refreshAttempts++
                        MockResponse().setResponseCode(200).setBody("""{"access_token":"t2","expires_in":"3600"}""")
                    }
                    path.contains("v2/ac/oauth/token") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"access_token":"t1","refresh_token":"r1","expires_in":"3600"}""")
                    path.contains("ac/v2/enrollment/details/") -> MockResponse()
                        .setResponseCode(400)
                        .setBody("""{"error":"bad request"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val storage = BluewinkStorage(InMemoryKeyValueStore())
        val client = BluelinkUsaClient(
            initialConfig = usaConfig,
            storage = storage,
            baseUrl = server.url("/").toString(),
            logger = {},
        )

        val thrown = runCatching { client.init(refreshAuth = true) }.exceptionOrNull()
        assertNotNull(thrown)
        assertEquals(0, refreshAttempts)
    }
}
