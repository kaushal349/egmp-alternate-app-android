package com.bluewink.android.api

import com.bluewink.android.BuildConfig
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.BluelinkCar
import com.bluewink.android.model.BluelinkStatus
import com.bluewink.android.model.BluelinkTokens
import com.bluewink.android.model.CachedSession
import com.bluewink.android.model.CarOption
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.CommandResult
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.TempUnit
import com.bluewink.android.model.VehicleLocation
import com.bluewink.android.model.VehicleSnapshot
import com.bluewink.android.security.LogRedactor
import com.bluewink.android.storage.BluewinkStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class BluelinkUsaClient(
    initialConfig: AppConfig,
    private val storage: BluewinkStorage,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val statusCheckIntervalMs: Long = DEFAULT_STATUS_CHECK_INTERVAL_MS,
    private val pollDelayMs: Long = 2_000L,
    private val logger: (String) -> Unit = defaultLogger(),
) : BluelinkClient {

    override val isDemo: Boolean = false
    override var loginFailed: Boolean = false
        private set
    override var carOptions: List<CarOption> = emptyList()
        private set
    override var config: AppConfig = initialConfig
        private set

    private var session: CachedSession? = null
    private var tokens: BluelinkTokens? = null
    private var carVin: String? = null
    private var carId: String? = null
    private var carModelYear: String? = null
    private var carGeneration: String? = null
    private var carOdometer: Int = 0

    private val json = Json { ignoreUnknownKeys = true }
    private val apiDistanceUnit = DistanceUnit.MI

    override fun getCachedSnapshot(): VehicleSnapshot? =
        session?.let { VehicleSnapshot(it.car, it.status) }

    override fun updateConfig(newConfig: AppConfig) {
        val prevUnit = config.distanceUnit
        config = newConfig
        if (prevUnit != newConfig.distanceUnit) {
            session?.let { current ->
                val convertedStatus = current.status.copy(
                    range = if (current.status.range > 0) {
                        ApiUtils.convertDistanceRounded(current.status.range.toDouble(), prevUnit, newConfig.distanceUnit)
                    } else {
                        0
                    },
                    odometer = if (current.status.odometer > 0) {
                        ApiUtils.convertDistanceRounded(current.status.odometer.toDouble(), prevUnit, newConfig.distanceUnit)
                    } else {
                        0
                    },
                )
                val updated = current.copy(status = convertedStatus)
                session = updated
                storage.saveSession(updated)
            }
        }
    }

    override suspend fun init(refreshAuth: Boolean) {
        val existing = storage.loadSession()
        if (existing != null) {
            session = existing
            tokens = existing.tokens
            carVin = existing.car.vin
            carId = existing.car.id
            carModelYear = existing.car.modelYear
            carGeneration = existing.car.generation
            carOdometer = existing.car.odometer
            if (refreshAuth) {
                refreshLogin(force = false)
            }
            return
        }

        val freshTokens = login()
        if (freshTokens == null) {
            loginFailed = true
            return
        }
        tokens = freshTokens

        val car = fetchCar()
        if (car == null) {
            if (carOptions.isEmpty()) loginFailed = true
            return
        }

        val status = fetchCarStatus(car.id, forceUpdate = false, includeLocation = false)
        val newSession = CachedSession(tokens = freshTokens, car = car, status = status)
        session = newSession
        storage.saveSession(newSession)
    }

    override suspend fun getStatus(
        forceUpdate: Boolean,
        noCache: Boolean,
        includeLocation: Boolean,
    ): VehicleSnapshot {
        val current = session ?: throw IllegalStateException("No vehicle selected — please select a vehicle first")
        val now = System.currentTimeMillis()
        if (forceUpdate) {
            val updatedCar = fetchCar() ?: current.car
            val updatedStatus = fetchCarStatus(updatedCar.id, forceUpdate = true, includeLocation = includeLocation)
            val updated = current.copy(
                tokens = tokens ?: current.tokens,
                car = updatedCar,
                status = updatedStatus,
            )
            session = updated
            storage.saveSession(updated)
            return VehicleSnapshot(updated.car, updated.status)
        }
        if (noCache || current.status.lastStatusCheckMs + statusCheckIntervalMs < now) {
            val updatedStatus = fetchCarStatus(current.car.id, forceUpdate = false, includeLocation = includeLocation)
            val updated = mergeStatusSafely(current, updatedStatus, forceUpdate = false, now = now)
            session = updated
            storage.saveSession(updated)
            return VehicleSnapshot(updated.car, updated.status)
        }
        return VehicleSnapshot(current.car, current.status)
    }

    private fun mergeStatusSafely(
        current: CachedSession,
        incoming: BluelinkStatus,
        forceUpdate: Boolean,
        now: Long,
    ): CachedSession {
        val currentRemote = current.status.lastRemoteStatusCheckMs
        val incomingRemote = incoming.lastRemoteStatusCheckMs
        val isStale = !forceUpdate && currentRemote > 0L && (
            incomingRemote <= 0L || currentRemote > incomingRemote + CLOCK_SKEW_TOLERANCE_MS
            )
        val resolvedStatus = if (isStale) {
            // Keep fresher live wake snapshot, but update lastStatusCheckMs so polling cooldown works
            current.status.copy(lastStatusCheckMs = now)
        } else {
            incoming
        }
        return current.copy(
            tokens = tokens ?: current.tokens,
            status = resolvedStatus,
        )
    }

    override suspend fun sendLock(): CommandResult = lockUnlock(shouldLock = true)
    override suspend fun sendUnlock(): CommandResult = lockUnlock(shouldLock = false)
    override suspend fun sendStartCharge(): CommandResult = startStopCharge(shouldCharge = true)
    override suspend fun sendStopCharge(): CommandResult = startStopCharge(shouldCharge = false)
    override suspend fun sendClimateOn(request: ClimateRequest): CommandResult = climateOnInternal(request, retryWithoutSeat = false)
    override suspend fun sendClimateOff(): CommandResult = climateOffInternal()
    override suspend fun sendSetChargeLimit(limit: ChargeLimit): CommandResult = setChargeLimitInternal(limit)
    override suspend fun sendFlashLights(): CommandResult = hazardLightsInternal(withHorn = false)
    override suspend fun sendHornAndLights(): CommandResult = hazardLightsInternal(withHorn = true)

    private fun baseHeaders(): Map<String, String> = mapOf(
        "origin" to "https://api.telematics.hyundaiusa.com",
        "referer" to "https://api.telematics.hyundaiusa.com/login",
        "from" to "SPA",
        "to" to "ISS",
        "language" to "0",
        "offset" to ApiUtils.formatTimeZoneOffset().take(3),
        "refresh" to "false",
        "encryptFlag" to "false",
        "client_id" to "m66129Bb-em93-SPAHYN-bZ91-am4540zp19920",
        "clientSecret" to "v558o935-6nne-423i-baa8",
        "username" to config.auth.username,
        "blueLinkServicePin" to config.auth.pin,
        "brandIndicator" to "H",
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/75.0.3770.142 Safari/537.36",
    )

    private fun resolvedGeneration(): String {
        val currentCar = session?.car
        val year = (currentCar?.modelYear ?: carModelYear)?.toIntOrNull()
        return (currentCar?.generation ?: carGeneration)?.takeIf { it.isNotBlank() }
            ?: if (year != null && year >= 2025) "3" else "2"
    }

    private fun carHeaders(): Map<String, String> {
        val currentCar = session?.car
        val vin = currentCar?.vin ?: carVin.orEmpty()
        val regId = currentCar?.id ?: carId.orEmpty()
        return mapOf(
            "registrationId" to regId,
            "vin" to vin,
            "APPCLOUD-VIN" to vin,
            "gen" to resolvedGeneration(),
        )
    }

    private fun tokenValid(): Boolean {
        val exp = (tokens ?: session?.tokens)?.expiryEpochSec ?: return false
        return exp - 30L > Instant.now().epochSecond
    }

    suspend fun refreshLogin(force: Boolean) {
        val current = session ?: return
        if (!force && tokenValid()) return

        val refreshed = refreshTokens() ?: login()
        if (refreshed == null) {
            loginFailed = true
            return
        }
        tokens = refreshed
        val updated = current.copy(tokens = refreshed)
        session = updated
        storage.saveSession(updated)
    }

    private suspend fun login(): BluelinkTokens? {
        val payload = buildJsonObject {
            put("username", config.auth.username)
            put("password", config.auth.password)
        }.toString()

        val resp = executeRequest(
            path = "v2/ac/oauth/token",
            method = "POST",
            body = payload,
            includeAuth = false,
        )
        if (resp.code == 200) {
            val obj = resp.jsonObject() ?: return null
            val accessToken = obj.str("access_token") ?: return null
            val refreshToken = obj.str("refresh_token").orEmpty()
            val expiresIn = obj.longOrNull("expires_in")?.takeIf { it > 0 } ?: 3600L
            return BluelinkTokens(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiryEpochSec = Instant.now().epochSecond + expiresIn,
            )
        }
        logger("[USA] Login failed (${resp.code}): ${LogRedactor.redactBody(resp.body)}")
        return null
    }

    private suspend fun refreshTokens(): BluelinkTokens? {
        val existingRefresh = (tokens ?: session?.tokens)?.refreshToken.orEmpty()
        if (existingRefresh.isBlank()) return null

        // Hyundai USA requires username + password + grant_type + refresh_token on /v2/ac/oauth/token
        val payload = buildJsonObject {
            put("username", config.auth.username)
            put("password", config.auth.password)
            put("grant_type", "refresh_token")
            put("refresh_token", existingRefresh)
        }.toString()

        val resp = executeRequest(
            path = "v2/ac/oauth/token",
            method = "POST",
            body = payload,
            includeAuth = false,
        )
        if (resp.code == 200) {
            val obj = resp.jsonObject() ?: return null
            val accessToken = obj.str("access_token") ?: return null
            val rotatedRefresh = obj.str("refresh_token")?.takeIf { it.isNotBlank() } ?: existingRefresh
            val expiresIn = obj.longOrNull("expires_in")?.takeIf { it > 0 } ?: 3600L
            return BluelinkTokens(
                accessToken = accessToken,
                refreshToken = rotatedRefresh,
                expiryEpochSec = Instant.now().epochSecond + expiresIn,
            )
        }
        return null
    }

    private suspend fun fetchCar(): BluelinkCar? {
        val desiredVin = config.vin ?: session?.car?.vin
        // Hyundai USA requires literal '@' in the enrollment path segment (not '%40')
        val safeUsername = encodeUsernamePathSegment(config.auth.username)
        val resp = executeRequest(
            path = "ac/v2/enrollment/details/$safeUsername",
            method = "GET",
        )
        if (resp.code != 200) {
            val detail = extractErrorDetail(resp)
            throw IllegalStateException("Failed to retrieve vehicles (HTTP ${resp.code}$detail)")
        }

        val enrolled = resp.jsonObject()?.get("enrolledVehicleDetails") as? JsonArray
            ?: throw IllegalStateException("Failed to retrieve vehicle list (missing enrolledVehicleDetails)")

        if (enrolled.isEmpty()) {
            throw IllegalStateException("No vehicle found on your account.")
        }

        val vehicleObjects = enrolled.mapNotNull { it.asObj()?.get("vehicleDetails")?.asObj() }
        if (vehicleObjects.isEmpty()) {
            throw IllegalStateException("No vehicle found on your account.")
        }

        if (vehicleObjects.size > 1 && desiredVin.isNullOrBlank()) {
            carOptions = vehicleObjects.map { v ->
                CarOption(
                    vin = v.str("vin").orEmpty(),
                    nickName = v.str("nickName").orEmpty(),
                    modelName = v.str("modelCode").orEmpty(),
                    modelYear = v.str("modelYear").orEmpty(),
                )
            }
            return null
        }

        val chosen = if (!desiredVin.isNullOrBlank()) {
            vehicleObjects.firstOrNull { it.str("vin") == desiredVin } ?: vehicleObjects.first()
        } else {
            vehicleObjects.first()
        }

        val vin = chosen.str("vin").orEmpty()
        val regId = chosen.str("regid").orEmpty()
        val modelYear = chosen.str("modelYear").orEmpty()
        val rawGen = chosen.str("vehicleGeneration") ?: chosen.str("generation")
        val normalizedGen = rawGen?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
        val odometer = chosen.doubleOrNull("odometer")?.toInt() ?: 0

        carVin = vin
        carId = regId
        carModelYear = modelYear
        carGeneration = normalizedGen
        carOdometer = odometer

        return BluelinkCar(
            id = regId,
            vin = vin,
            nickName = chosen.str("nickName").orEmpty(),
            modelName = chosen.str("modelCode").orEmpty(),
            modelYear = modelYear,
            odometer = odometer,
            generation = normalizedGen,
        )
    }

    private suspend fun fetchCarStatus(
        vehicleId: String,
        forceUpdate: Boolean,
        includeLocation: Boolean,
    ): BluelinkStatus {
        val resp = executeRequest(
            path = "ac/v2/rcs/rvs/vehicleStatus",
            method = "GET",
            extraHeaders = carHeaders() + ("refresh" to if (forceUpdate) "true" else "false"),
        )
        if (resp.code != 200) {
            val detail = extractErrorDetail(resp)
            throw IllegalStateException("Failed to retrieve vehicle status (HTTP ${resp.code}$detail)")
        }

        val location = if (includeLocation) fetchLocation(vehicleId) else null
        val statusObj = resp.jsonObject()?.get("vehicleStatus")?.asObj() ?: JsonObject(emptyMap())
        return parseCarStatus(statusObj, forceUpdate, location)
    }

    private fun parseCarStatus(
        status: JsonObject,
        forceUpdate: Boolean,
        location: VehicleLocation?,
    ): BluelinkStatus {
        val now = System.currentTimeMillis()
        val parsedRemoteMs = parseHyundaiDateTimeMsOrNull(status["dateTime"])
        val effectiveRemoteMs = parsedRemoteMs ?: if (forceUpdate) now else 0L
        val cachedStatus = session?.status
        val statusOdo = status.doubleOrNull("odometer")?.takeIf { it > 0.0 } ?: 0.0
        val freshCarOdo = carOdometer.toDouble().coerceAtLeast(0.0)
        val cachedCarOdo = (session?.car?.odometer ?: 0).toDouble().coerceAtLeast(0.0)
        val rawOdometer = maxOf(statusOdo, freshCarOdo, cachedCarOdo)
        val convertedOdometer = ApiUtils.convertDistance(rawOdometer, apiDistanceUnit, config.distanceUnit)

        val doorOpenObj = status["doorOpen"]?.asObj()
        val anyDoorOpen = doorOpenObj != null && (
            doorOpenObj.boolOrFalse("frontLeft") ||
                doorOpenObj.boolOrFalse("frontRight") ||
                doorOpenObj.boolOrFalse("backLeft") ||
                doorOpenObj.boolOrFalse("backRight")
            )
        val hoodOpen = status.boolOrFalse("hoodOpen")
        val trunkOpen = status.boolOrFalse("trunkOpen")
        val tireLampObj = status["tirePressureLamp"]?.asObj()
        val tireWarning = tireLampObj != null && (
            tireLampObj.boolOrFalse("tirePressureLampAll") ||
                tireLampObj.boolOrFalse("tirePressureLampFL") ||
                tireLampObj.boolOrFalse("tirePressureLampFR") ||
                tireLampObj.boolOrFalse("tirePressureLampRL") ||
                tireLampObj.boolOrFalse("tirePressureLampRR")
            )
        val washerFluidLow = status.boolOrFalse("washerFluidStatus")
        val engineOn = status.boolOrFalse("engine")

        val evStatus = status["evStatus"]?.asObj()
        if (evStatus == null) {
            return BluelinkStatus(
                lastStatusCheckMs = now,
                lastRemoteStatusCheckMs = effectiveRemoteMs,
                isCharging = cachedStatus?.isCharging ?: false,
                isPluggedIn = cachedStatus?.isPluggedIn ?: false,
                chargingPowerKw = cachedStatus?.chargingPowerKw ?: 0.0,
                remainingChargeTimeMins = cachedStatus?.remainingChargeTimeMins ?: 0,
                range = cachedStatus?.range ?: 0,
                locked = status.boolOrFalse("doorLock"),
                climateOn = status.boolOrFalse("airCtrlOn"),
                soc = cachedStatus?.soc ?: 0.0,
                twelveSoc = status["battery"]?.asObj()?.intOrNull("batSoc") ?: 0,
                odometer = convertedOdometer,
                location = location ?: cachedStatus?.location,
                chargeLimit = cachedStatus?.chargeLimit,
                hoodOpen = hoodOpen,
                trunkOpen = trunkOpen,
                anyDoorOpen = anyDoorOpen,
                tirePressureWarning = tireWarning,
                washerFluidLow = washerFluidLow,
                engineOn = engineOn,
            )
        }

        val isCharging = evStatus.boolOrFalse("batteryCharge")
        val chargingPower = if (isCharging) {
            val fast = evStatus.doubleOrNull("batteryFstChrgPower") ?: 0.0
            val std = evStatus.doubleOrNull("batteryStndChrgPower") ?: 0.0
            when {
                fast > 0.0 -> fast
                std > 0.0 -> std
                else -> 0.0
            }
        } else {
            0.0
        }

        var acLimit = 0
        var dcLimit = 0
        val targetList = evStatus["reservChargeInfos"]?.asObj()?.get("targetSOClist") as? JsonArray
        targetList?.forEach { elem ->
            val item = elem.asObj() ?: return@forEach
            val plugType = item.intOrNull("plugType")
            val socLevel = item.intOrNull("targetSOClevel") ?: 0
            if (plugType == 0) dcLimit = socLevel
            else if (plugType == 1) acLimit = socLevel
        }
        val parsedChargeLimit = if (acLimit > 0 || dcLimit > 0) {
            ChargeLimit(acPercent = acLimit, dcPercent = dcLimit)
        } else {
            cachedStatus?.chargeLimit
        }

        val drvFirst = (evStatus["drvDistance"] as? JsonArray)?.firstOrNull()?.asObj()
        val rangeByFuel = drvFirst?.get("rangeByFuel")?.asObj()
        val rangeObj = rangeByFuel?.get("evModeRange")?.asObj()
            ?: rangeByFuel?.get("totalAvailableRange")?.asObj()
        val rawRange = rangeObj?.doubleOrNull("value") ?: 0.0
        val rangeSourceUnit = when (rangeObj?.intOrNull("unit")) {
            1 -> DistanceUnit.KM
            3 -> DistanceUnit.MI
            else -> apiDistanceUnit
        }
        val convertedRange = if (rawRange > 0.0) {
            ApiUtils.convertDistance(rawRange, rangeSourceUnit, config.distanceUnit)
        } else {
            cachedStatus?.range ?: 0
        }

        val remainMins = evStatus["remainTime2"]?.asObj()?.get("atc")?.asObj()?.intOrNull("value") ?: 0

        return BluelinkStatus(
            lastStatusCheckMs = now,
            lastRemoteStatusCheckMs = effectiveRemoteMs,
            isCharging = isCharging,
            isPluggedIn = (evStatus.intOrNull("batteryPlugin") ?: 0) > 0,
            chargingPowerKw = chargingPower,
            remainingChargeTimeMins = remainMins,
            range = convertedRange,
            locked = status.boolOrFalse("doorLock"),
            climateOn = status.boolOrFalse("airCtrlOn"),
            soc = evStatus.doubleOrNull("batteryStatus") ?: 0.0,
            twelveSoc = status["battery"]?.asObj()?.intOrNull("batSoc") ?: 0,
            odometer = convertedOdometer,
            location = location ?: cachedStatus?.location,
            chargeLimit = parsedChargeLimit,
            hoodOpen = hoodOpen,
            trunkOpen = trunkOpen,
            anyDoorOpen = anyDoorOpen,
            tirePressureWarning = tireWarning,
            washerFluidLow = washerFluidLow,
            engineOn = engineOn,
        )
    }

    private suspend fun pollForCommandCompletion(
        transactionId: String,
        maxPolls: Int = MAX_COMPLETION_POLLS,
        serviceType: String = "REMOTE_POLL",
    ): CommandResult {
        val current = session ?: return CommandResult(isSuccess = false)
        repeat(maxPolls + 1) {
            val resp = executeRequest(
                path = "ac/v2/rmt/getRunningStatus",
                method = "GET",
                extraHeaders = carHeaders() + mapOf(
                    "tid" to transactionId,
                    "login_id" to config.auth.username,
                    "service_type" to serviceType,
                ),
            )
            val statusStr = resp.jsonObject()?.str("status")
            if (resp.code != 200 || statusStr == "ERROR") {
                throw IllegalStateException("Command poll failed (HTTP ${resp.code})")
            }
            if (statusStr == "SUCCESS") {
                val latest = session ?: current
                val updatedStatus = fetchCarStatus(latest.car.id, forceUpdate = false, includeLocation = false)
                val updated = mergeStatusSafely(latest, updatedStatus, forceUpdate = false, now = System.currentTimeMillis())
                session = updated
                storage.saveSession(updated)
                return CommandResult(isSuccess = true, status = updated.status)
            }
            delay(pollDelayMs)
        }
        return CommandResult(isSuccess = false)
    }

    private suspend fun lockUnlock(shouldLock: Boolean): CommandResult {
        val current = session ?: throw IllegalStateException("No vehicle selected")
        val actionLabel = if (shouldLock) "lock" else "unlock"
        val payload = buildJsonObject {
            put("userName", config.auth.username)
            put("vin", current.car.vin)
        }.toString()
        val resp = executeRequest(
            path = if (shouldLock) "ac/v2/rcs/rdo/off" else "ac/v2/rcs/rdo/on",
            method = "POST",
            body = payload,
            extraHeaders = carHeaders(),
        )
        if (resp.code == 200) {
            val tid = extractTransactionId(resp)
            if (!tid.isNullOrBlank()) return pollForCommandCompletion(tid)
            return CommandResult(isSuccess = true, status = current.status)
        }
        val detail = extractErrorDetail(resp)
        throw IllegalStateException("Failed to send $actionLabel command (HTTP ${resp.code}$detail)")
    }

    private suspend fun startStopCharge(shouldCharge: Boolean): CommandResult {
        val current = session ?: throw IllegalStateException("No vehicle selected")
        val actionLabel = if (shouldCharge) "start charge" else "stop charge"
        val resp = executeRequest(
            path = if (shouldCharge) "ac/v2/evc/charge/start" else "ac/v2/evc/charge/stop",
            method = "POST",
            body = "",
            extraHeaders = carHeaders(),
        )
        if (resp.code == 200) {
            val tid = extractTransactionId(resp)
            if (!tid.isNullOrBlank()) return pollForCommandCompletion(tid, CHARGE_COMPLETION_POLLS)
            return CommandResult(isSuccess = true, status = current.status)
        }
        val detail = extractErrorDetail(resp)
        throw IllegalStateException("Failed to send $actionLabel command (HTTP ${resp.code}$detail)")
    }

    private suspend fun climateOnInternal(
        request: ClimateRequest,
        retryWithoutSeat: Boolean,
    ): CommandResult {
        val current = session ?: throw IllegalStateException("No vehicle selected")
        val tempText = if (config.tempUnit == TempUnit.F) {
            request.temp.toInt().toString()
        } else {
            if (request.temp % 1.0 == 0.0) request.temp.toInt().toString() else request.temp.toString()
        }
        val includeGen3Extras = resolvedGeneration() == "3" && !retryWithoutSeat

        val payload = buildJsonObject {
            put("airCtrl", 1)
            put("defrost", request.frontDefrost)
            put(
                "airTemp",
                buildJsonObject {
                    put("value", tempText)
                    put("unit", if (config.tempUnit == TempUnit.F) 1 else 0)
                },
            )
            if (includeGen3Extras) {
                put("igniOnDuration", request.durationMinutes)
            }
            put("heating1", ApiUtils.getHeatingValue(request.rearDefrost, request.steering))
            val seats = request.seatClimateOption
            if (includeGen3Extras && seats != null && seats.isActive) {
                put(
                    "seatHeaterVentInfo",
                    buildJsonObject {
                        put("drvSeatHeatState", seats.driver)
                        put("astSeatHeatState", seats.passenger)
                        put("rlSeatHeatState", seats.rearLeft)
                        put("rrSeatHeatState", seats.rearRight)
                    },
                )
            }
        }.toString()

        val resp = executeRequest(
            path = "ac/v2/evc/fatc/start",
            method = "POST",
            body = payload,
            extraHeaders = carHeaders(),
        )
        if (resp.code == 200) {
            val tid = extractTransactionId(resp)
            if (!tid.isNullOrBlank()) return pollForCommandCompletion(tid)
            return CommandResult(isSuccess = true, status = current.status)
        }
        if (includeGen3Extras) {
            return climateOnInternal(request, retryWithoutSeat = true)
        }
        val detail = extractErrorDetail(resp)
        throw IllegalStateException("Failed to send climate start command (HTTP ${resp.code}$detail)")
    }

    private suspend fun climateOffInternal(): CommandResult {
        val current = session ?: throw IllegalStateException("No vehicle selected")
        val resp = executeRequest(
            path = "ac/v2/evc/fatc/stop",
            method = "POST",
            body = "",
            extraHeaders = carHeaders(),
        )
        if (resp.code == 200) {
            val tid = extractTransactionId(resp)
            if (!tid.isNullOrBlank()) return pollForCommandCompletion(tid)
            return CommandResult(isSuccess = true, status = current.status)
        }
        val detail = extractErrorDetail(resp)
        throw IllegalStateException("Failed to send climate stop command (HTTP ${resp.code}$detail)")
    }

    private suspend fun setChargeLimitInternal(limit: ChargeLimit): CommandResult {
        val current = session ?: throw IllegalStateException("No vehicle selected")
        val payload = buildJsonObject {
            put(
                "targetSOClist",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("plugType", 0)
                            put("targetSOClevel", limit.dcPercent)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("plugType", 1)
                            put("targetSOClevel", limit.acPercent)
                        },
                    )
                },
            )
        }.toString()

        val resp = executeRequest(
            path = "ac/v2/evc/charge/targetsoc/set",
            method = "POST",
            body = payload,
            extraHeaders = carHeaders(),
        )
        if (resp.code == 200) {
            val tid = extractTransactionId(resp)
            if (!tid.isNullOrBlank()) return pollForCommandCompletion(tid)
            return CommandResult(isSuccess = true, status = current.status)
        }
        val detail = extractErrorDetail(resp)
        throw IllegalStateException("Failed to send charge limit command (HTTP ${resp.code}$detail)")
    }

    private suspend fun hazardLightsInternal(withHorn: Boolean): CommandResult {
        val current = session ?: throw IllegalStateException("No vehicle selected")
        val actionLabel = if (withHorn) "horn & lights" else "flash lights"
        val payload = buildJsonObject {
            put("userName", config.auth.username)
            put("vin", current.car.vin)
        }.toString()
        val resp = executeRequest(
            path = if (withHorn) "ac/v2/rcs/rhl/hnl" else "ac/v2/rcs/rhl/light",
            method = "POST",
            body = payload,
            extraHeaders = carHeaders(),
        )
        if (resp.code == 200) {
            val tid = extractTransactionId(resp)
            if (!tid.isNullOrBlank()) {
                return pollForCommandCompletion(
                    transactionId = tid,
                    serviceType = if (withHorn) "HORN_AND_LIGHTS" else "LIGHTS_ONLY",
                )
            }
            return CommandResult(isSuccess = true, status = current.status)
        }
        val detail = extractErrorDetail(resp)
        throw IllegalStateException("Failed to send $actionLabel command (HTTP ${resp.code}$detail)")
    }

    private suspend fun fetchLocation(@Suppress("UNUSED_PARAMETER") vehicleId: String): VehicleLocation? {
        return runCatching {
            val resp = executeRequest(
                path = "ac/v2/rcs/rfc/findMyCar",
                method = "GET",
                extraHeaders = carHeaders(),
            )
            if (resp.code != 200) return null
            val coord = resp.jsonObject()?.get("coord")?.asObj() ?: return null
            val lat = coord.doubleOrNull("lat") ?: return null
            val lon = coord.doubleOrNull("lon") ?: return null
            VehicleLocation(latitude = lat, longitude = lon)
        }.getOrNull()
    }

    private fun extractTransactionId(resp: HttpResp): String? =
        resp.header("tmsTid") ?: resp.header("transactionId") ?: resp.header("Xid")

    private fun extractErrorDetail(resp: HttpResp): String {
        val obj = resp.jsonObject()
        val subCode = obj?.str("errorSubCode")?.takeIf { it.isNotBlank() }
        val apiMsg = obj?.str("errorMessage")
            ?: obj?.str("error_description")
            ?: obj?.str("message")
            ?: obj?.str("error")
        val parts = listOfNotNull(subCode, apiMsg?.take(70)).filter { it.isNotBlank() }
        if (parts.isNotEmpty()) return " — ${parts.joinToString(": ")}"
        val rawSnippet = LogRedactor.redactBody(resp.body).replace("\n", " ").trim().take(70)
        return if (rawSnippet.isNotEmpty() && !rawSnippet.startsWith("<")) " — $rawSnippet" else ""
    }

    private data class HttpResp(
        val code: Int,
        val body: String,
        val headers: Map<String, String>,
    ) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun HttpResp.jsonObject(): JsonObject? =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

    private suspend fun executeRequest(
        path: String,
        method: String,
        body: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        includeAuth: Boolean = true,
        allowRetry: Boolean = true,
    ): HttpResp = withContext(Dispatchers.IO) {
        val url = if (baseUrl.endsWith('/')) "$baseUrl$path" else "$baseUrl/$path"
        val headers = linkedMapOf<String, String>()
        headers["Accept"] = "application/json, text/plain, */*"
        headers["Accept-Language"] = "en-US,en;q=0.9"
        headers.putAll(baseHeaders())

        if (includeAuth) {
            val accessToken = (tokens ?: session?.tokens)?.accessToken
                ?: throw IllegalStateException("No auth tokens available for request")
            headers["accessToken"] = accessToken
        }
        headers.putAll(extraHeaders)

        val requestBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> requestBuilder.header(k, v) }

        if (method.equals("POST", ignoreCase = true)) {
            if (body.isNullOrEmpty()) {
                requestBuilder.post("".toRequestBody(null))
            } else {
                val mediaType = "application/json; charset=utf-8".toMediaType()
                requestBuilder.post(body.toRequestBody(mediaType))
            }
        } else {
            requestBuilder.get()
        }

        logger("[Bluelink] $method ${LogRedactor.redactUrl(url)} headers=${LogRedactor.redactHeaders(headers)} body=${body?.let(LogRedactor::redactBody)}")

        val response = try {
            httpClient.newCall(requestBuilder.build()).execute().use { resp ->
                val respHeaders = linkedMapOf<String, String>()
                for (i in 0 until resp.headers.size) {
                    respHeaders[resp.headers.name(i).lowercase()] = resp.headers.value(i)
                }
                HttpResp(
                    code = resp.code,
                    body = resp.body?.string().orEmpty(),
                    headers = respHeaders,
                )
            }
        } catch (e: Exception) {
            throw IllegalStateException("Request failed: ${LogRedactor.redactUrl(url)} — ${e.message}", e)
        }

        logger("[Bluelink] response ${response.code} ${LogRedactor.redactBody(response.body)}")

        // Only refresh & retry on auth failures (401/403), never on 400/500
        if (allowRetry && includeAuth && (response.code == 401 || response.code == 403)) {
            refreshLogin(force = true)
            return@withContext executeRequest(
                path = path,
                method = method,
                body = body,
                extraHeaders = extraHeaders,
                includeAuth = true,
                allowRetry = false,
            )
        }

        response
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.telematics.hyundaiusa.com/"
        const val DEFAULT_STATUS_CHECK_INTERVAL_MS = 3_600_000L
        const val MAX_COMPLETION_POLLS = 20
        const val CHARGE_COMPLETION_POLLS = 40

        private val hyundaiDateFormatter: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

        /**
         * Encodes only unsafe URL path characters while keeping RFC 3986 path sub-delims
         * like '@' and '+' literal as required by Hyundai USA's enrollment endpoint.
         */
        fun encodeUsernamePathSegment(username: String): String =
            URLEncoder.encode(username, Charsets.UTF_8.name())
                .replace("+", "%20")
                .replace("%40", "@")
                .replace("%2B", "+")
                .replace("%2E", ".")
                .replace("%2D", "-")
                .replace("%5F", "_")

        private const val CLOCK_SKEW_TOLERANCE_MS = 2 * 60_000L

        fun parseHyundaiDateTimeMsOrNull(raw: JsonElement?): Long? {
            val str = (raw as? JsonPrimitive)?.contentOrNull?.trim()
            if (!str.isNullOrEmpty()) {
                if (Regex("^\\d{14}$").matches(str)) {
                    runCatching {
                        val dt = LocalDateTime.parse(str, hyundaiDateFormatter)
                        return dt.toInstant(ZoneOffset.UTC).toEpochMilli()
                    }
                }
                runCatching {
                    return OffsetDateTime.parse(str).toInstant().toEpochMilli()
                }
                runCatching {
                    return Instant.parse(str).toEpochMilli()
                }
                str.toLongOrNull()?.let { return it }
            }
            return null
        }

        fun parseHyundaiDateTimeMs(raw: JsonElement?): Long =
            parseHyundaiDateTimeMsOrNull(raw) ?: 0L

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()

        private fun defaultLogger(): (String) -> Unit = { msg ->
            if (BuildConfig.DEBUG) {
                runCatching { android.util.Log.d("Bluewink", msg) }
            }
        }
    }
}

private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
private fun JsonObject.prim(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull
private fun JsonObject.intOrNull(key: String): Int? =
    prim(key)?.intOrNull ?: prim(key)?.contentOrNull?.toIntOrNull()

private fun JsonObject.longOrNull(key: String): Long? =
    prim(key)?.contentOrNull?.toLongOrNull()

private fun JsonObject.doubleOrNull(key: String): Double? =
    prim(key)?.doubleOrNull ?: prim(key)?.contentOrNull?.toDoubleOrNull()

private fun JsonObject.boolOrFalse(key: String): Boolean {
    val p = prim(key) ?: return false
    p.booleanOrNull?.let { return it }
    return p.contentOrNull.equals("true", ignoreCase = true) || p.intOrNull == 1
}
