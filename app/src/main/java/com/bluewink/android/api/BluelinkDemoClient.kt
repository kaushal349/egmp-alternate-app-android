package com.bluewink.android.api

import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.BluelinkCar
import com.bluewink.android.model.BluelinkStatus
import com.bluewink.android.model.CarOption
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.CommandResult
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.VehicleLocation
import com.bluewink.android.model.VehicleSnapshot
import kotlinx.coroutines.delay

class BluelinkDemoClient(
    initialConfig: AppConfig,
    private val simulatedDelayMs: Long = 400L,
) : BluelinkClient {
    override val isDemo: Boolean = true
    override val loginFailed: Boolean = false
    override val carOptions: List<CarOption> = emptyList()
    override var config: AppConfig = initialConfig
        private set

    private val baseRangeKm = 354.0 // ~220 mi
    private val baseOdometerKm = 14_576.0 // ~9,057 mi

    private var car = BluelinkCar(
        id = "demo-car-1",
        vin = "DEMOVIN0000000001",
        nickName = "Demo IONIQ 5",
        modelName = "IONIQ 5",
        modelYear = "2025",
        odometer = ApiUtils.convertDistance(baseOdometerKm, DistanceUnit.KM, initialConfig.distanceUnit),
    )

    private var status = buildInitialStatus(initialConfig.distanceUnit)

    private fun buildInitialStatus(unit: DistanceUnit): BluelinkStatus {
        val now = System.currentTimeMillis()
        return BluelinkStatus(
            lastStatusCheckMs = now,
            lastRemoteStatusCheckMs = now - 5 * 60_000L,
            isCharging = false,
            isPluggedIn = true,
            chargingPowerKw = 0.0,
            remainingChargeTimeMins = 0,
            range = ApiUtils.convertDistance(baseRangeKm, DistanceUnit.KM, unit),
            locked = true,
            climateOn = false,
            soc = 75.0,
            twelveSoc = 91,
            odometer = ApiUtils.convertDistance(baseOdometerKm, DistanceUnit.KM, unit),
            location = VehicleLocation(latitude = 37.4220, longitude = -122.0841),
            chargeLimit = ChargeLimit(acPercent = 80, dcPercent = 90),
        )
    }

    override fun getCachedSnapshot(): VehicleSnapshot = VehicleSnapshot(car, status)

    override fun updateConfig(newConfig: AppConfig) {
        config = newConfig
        car = car.copy(odometer = ApiUtils.convertDistance(baseOdometerKm, DistanceUnit.KM, newConfig.distanceUnit))
        status = status.copy(
            range = ApiUtils.convertDistance(baseRangeKm, DistanceUnit.KM, newConfig.distanceUnit),
            odometer = ApiUtils.convertDistance(baseOdometerKm, DistanceUnit.KM, newConfig.distanceUnit),
        )
    }

    override suspend fun init(refreshAuth: Boolean) {
        // Offline fixture — no network calls
    }

    override suspend fun getStatus(
        forceUpdate: Boolean,
        noCache: Boolean,
        includeLocation: Boolean,
    ): VehicleSnapshot {
        if (forceUpdate && simulatedDelayMs > 0) delay(simulatedDelayMs)
        val now = System.currentTimeMillis()
        status = status.copy(
            lastStatusCheckMs = now,
            lastRemoteStatusCheckMs = if (forceUpdate) now else status.lastRemoteStatusCheckMs,
            range = ApiUtils.convertDistance(baseRangeKm, DistanceUnit.KM, config.distanceUnit),
            odometer = ApiUtils.convertDistance(baseOdometerKm, DistanceUnit.KM, config.distanceUnit),
        )
        return VehicleSnapshot(car, status)
    }

    override suspend fun sendLock(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(locked = true, lastRemoteStatusCheckMs = System.currentTimeMillis())
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendUnlock(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(locked = false, lastRemoteStatusCheckMs = System.currentTimeMillis())
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendStartCharge(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(
            isCharging = true,
            isPluggedIn = true,
            chargingPowerKw = 10.8,
            remainingChargeTimeMins = 45,
            lastRemoteStatusCheckMs = System.currentTimeMillis(),
        )
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendStopCharge(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(
            isCharging = false,
            chargingPowerKw = 0.0,
            remainingChargeTimeMins = 0,
            lastRemoteStatusCheckMs = System.currentTimeMillis(),
        )
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendClimateOn(request: ClimateRequest): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(climateOn = true, lastRemoteStatusCheckMs = System.currentTimeMillis())
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendClimateOff(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(climateOn = false, lastRemoteStatusCheckMs = System.currentTimeMillis())
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendSetChargeLimit(limit: ChargeLimit): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        status = status.copy(chargeLimit = limit, lastRemoteStatusCheckMs = System.currentTimeMillis())
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendFlashLights(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        return CommandResult(isSuccess = true, status = status)
    }

    override suspend fun sendHornAndLights(): CommandResult {
        if (simulatedDelayMs > 0) delay(simulatedDelayMs)
        return CommandResult(isSuccess = true, status = status)
    }
}
