package com.bluewink.android

import com.bluewink.android.api.BluelinkUsaClient
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AuthConfig
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.Manufacturer
import com.bluewink.android.model.Region
import com.bluewink.android.model.SeatClimateOption
import com.bluewink.android.model.TempUnit
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.InMemoryKeyValueStore
import com.bluewink.android.utils.ErrorMessages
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
        assertTrue(capturedEnrollmentPath.orEmpty().contains("ac/v2/enrollment/details/driver+ev@example.com"))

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
                val reqBody = request.body.readUtf8()
                return when {
                    path.contains("v2/ac/oauth/token") && reqBody.contains("refresh_token") -> MockResponse()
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
                val reqBody = request.body.readUtf8()
                return when {
                    path.contains("v2/ac/oauth/token") && reqBody.contains("refresh_token") -> {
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
        assertTrue(ErrorMessages.friendly(thrown!!).contains("HTTP 400"))
    }

    @Test
    fun remoteCommands_lockUnlockChargeClimateLimitAndLocation_workEndToEnd() = runTest {
        var climateAttempts = 0
        var climateOffContentType: String? = "unset"
        var lastCommandPath = ""
        var lastPollServiceType: String? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("v2/ac/oauth/token") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"access_token":"tok","refresh_token":"ref","expires_in":"3600"}""")
                    path.contains("ac/v2/enrollment/details/") -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"enrolledVehicleDetails":[{"vehicleDetails":{"regid":"r1","vin":"VIN1","nickName":"I5","modelCode":"IONIQ 5","modelYear":"2024","vehicleGeneration":"GEN2","odometer":12345.6}}]}""",
                        )
                    path.contains("ac/v2/rcs/rvs/vehicleStatus") -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"vehicleStatus":{"dateTime":"2026-11-30T02:55:00-08:00","doorLock":true,"airCtrlOn":false,"engine":false,"hoodOpen":true,"trunkOpen":false,"washerFluidStatus":true,"doorOpen":{"frontLeft":1,"frontRight":0,"backLeft":0,"backRight":0},"tirePressureLamp":{"tirePressureLampAll":1,"tirePressureLampFL":0,"tirePressureLampFR":0,"tirePressureLampRL":0,"tirePressureLampRR":0},"battery":{"batSoc":90},"evStatus":{"batteryStatus":75,"batteryCharge":false,"batteryPlugin":1,"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":210,"unit":3}}}]}}}""",
                        )
                    path.contains("ac/v2/rcs/rfc/findMyCar") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"coord":{"lat":37.422,"lon":-122.084}}""")
                    path.contains("ac/v2/rcs/rdo/off") || path.contains("ac/v2/rcs/rdo/on") ||
                        path.contains("ac/v2/evc/charge/start") || path.contains("ac/v2/evc/charge/stop") ||
                        path.contains("ac/v2/evc/charge/targetsoc/set") ||
                        path.contains("ac/v2/rcs/rhl/light") || path.contains("ac/v2/rcs/rhl/hnl") -> {
                        lastCommandPath = path
                        MockResponse().setResponseCode(200).addHeader("tmsTid", "tid-123")
                    }
                    path.contains("ac/v2/evc/fatc/start") -> {
                        climateAttempts++
                        MockResponse().setResponseCode(200).addHeader("tmsTid", "tid-climate")
                    }
                    path.contains("ac/v2/evc/fatc/stop") -> {
                        climateOffContentType = request.getHeader("Content-Type")
                        MockResponse().setResponseCode(200).addHeader("tmsTid", "tid-stop")
                    }
                    path.contains("ac/v2/rmt/getRunningStatus") -> {
                        lastPollServiceType = request.getHeader("service_type")
                        MockResponse()
                            .setResponseCode(200)
                            .setBody("""{"status":"SUCCESS"}""")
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
            logger = {},
        )

        client.init(refreshAuth = true)
        assertEquals(12345, client.getCachedSnapshot()!!.car.odometer)

        // Wake vehicle + location + health status fields
        val wakeSnapshot = client.getStatus(forceUpdate = true, noCache = true, includeLocation = true)
        assertNotNull(wakeSnapshot.status.location)
        assertEquals(37.422, wakeSnapshot.status.location!!.latitude, 0.001)
        assertTrue(wakeSnapshot.status.hoodOpen)
        assertFalse(wakeSnapshot.status.trunkOpen)
        assertTrue(wakeSnapshot.status.anyDoorOpen)
        assertTrue(wakeSnapshot.status.tirePressureWarning)
        assertTrue(wakeSnapshot.status.washerFluidLow)
        assertFalse(wakeSnapshot.status.engineOn)

        // Lock & Unlock
        assertTrue(client.sendLock().isSuccess)
        assertTrue(lastCommandPath.contains("rdo/off"))
        assertTrue(client.sendUnlock().isSuccess)
        assertTrue(lastCommandPath.contains("rdo/on"))

        // Flash Lights & Horn + Lights
        assertTrue(client.sendFlashLights().isSuccess)
        assertTrue(lastCommandPath.contains("rhl/light"))
        assertEquals("LIGHTS_ONLY", lastPollServiceType)
        assertTrue(client.sendHornAndLights().isSuccess)
        assertTrue(lastCommandPath.contains("rhl/hnl"))
        assertEquals("HORN_AND_LIGHTS", lastPollServiceType)

        // Start & Stop Charge
        assertTrue(client.sendStartCharge().isSuccess)
        assertTrue(lastCommandPath.contains("charge/start"))
        assertTrue(client.sendStopCharge().isSuccess)
        assertTrue(lastCommandPath.contains("charge/stop"))

        // Climate On (Gen 2 omits Gen 3 extras on first call) & Climate Off
        assertTrue(
            client.sendClimateOn(
                ClimateRequest(temp = 70.0, frontDefrost = true, rearDefrost = true, steering = true, seatClimateOption = SeatClimateOption(driver = 8)),
            ).isSuccess,
        )
        assertEquals(1, climateAttempts)
        assertTrue(client.sendClimateOff().isSuccess)
        assertEquals(null, climateOffContentType)

        // Charge Limit
        assertTrue(client.sendSetChargeLimit(ChargeLimit(acPercent = 80, dcPercent = 90)).isSuccess)
        assertTrue(lastCommandPath.contains("targetsoc/set"))
    }

    @Test
    fun multiVehicleSelection_populatesCarOptionsWhenNoVinConfigured() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("v2/ac/oauth/token") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"access_token":"tok","refresh_token":"ref","expires_in":"3600"}""")
                    path.contains("ac/v2/enrollment/details/") -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"enrolledVehicleDetails":[
                                {"vehicleDetails":{"regid":"r1","vin":"VIN1","nickName":"Car 1","modelCode":"IONIQ 5","modelYear":"2024"}},
                                {"vehicleDetails":{"regid":"r2","vin":"VIN2","nickName":"Car 2","modelCode":"IONIQ 6","modelYear":"2025"}}
                            ]}""",
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val storage = BluewinkStorage(InMemoryKeyValueStore())
        val client = BluelinkUsaClient(
            initialConfig = usaConfig.copy(vin = null),
            storage = storage,
            baseUrl = server.url("/").toString(),
            logger = {},
        )
        client.init(refreshAuth = true)

        assertFalse(client.loginFailed)
        assertEquals(2, client.carOptions.size)
        assertEquals("VIN1", client.carOptions[0].vin)
        assertEquals("VIN2", client.carOptions[1].vin)
    }
}
