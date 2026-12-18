package com.bluewink.android.insights

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bluewink.android.api.BluelinkFactory
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import com.bluewink.android.parking.ParkingEventBus
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.CloudDriveSyncManager
import java.util.concurrent.TimeUnit

object WatchdogScheduler {
    private const val WORK_DRIVE_START = "bluewink_drive_start_sync"
    private const val WORK_POST_PARK = "bluewink_post_park_watchdog"
    private const val WORK_CHARGE_MONITOR = "bluewink_charge_monitor"

    fun scheduleDriveStartSync(context: Context, delaySeconds: Long = 20L) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<DriveStartSyncWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setConstraints(constraints)
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_DRIVE_START,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    fun cancelDriveStartSync(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_DRIVE_START)
        }
    }

    fun schedulePostParkCheck(context: Context, delaySeconds: Long = 45L) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<PostParkWatchdogWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setConstraints(constraints)
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_POST_PARK,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    fun cancelPostParkCheck(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_POST_PARK)
        }
    }

    fun scheduleChargingMonitor(
        context: Context,
        delayMinutes: Long = 10L,
        fromSelf: Boolean = false,
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<ChargingMonitorWorker>()
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        val policy = if (fromSelf) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_CHARGE_MONITOR,
                policy,
                request,
            )
        }
    }

    fun cancelChargingMonitor(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_CHARGE_MONITOR)
        }
    }
}

/**
 * Runs shortly after the car turns ON (Bluetooth connects) so the HV battery is powering 12V
 * (zero 12V drain) and captures live starting SoC % and starting odometer automatically.
 */
class DriveStartSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val storage = runCatching { BluewinkStorage.getInstance(applicationContext) }.getOrNull()
            ?: return Result.success()
        val config = storage.loadConfig() ?: return Result.success()
        if (config.isDemo || (config.auth.username.isBlank() && config.auth.refreshToken.isBlank())) {
            return Result.success()
        }
        val activeSession = storage.loadActiveDriveSession() ?: return Result.success()

        // Use cached server status (forceUpdate=false) so background workers NEVER consume Hyundai's daily remote wake quota
        val snapshot = runCatching {
            val client = BluelinkFactory.createAndInit(config, storage, refreshAuth = false)
            if (client.loginFailed) return@runCatching null
            client.getStatus(forceUpdate = false, noCache = true, includeLocation = false)
        }.getOrNull() ?: return Result.success()

        val status = snapshot.status
        val liveSoc = status.soc.takeIf { it > 0.0 }
        val liveOdo = status.odometer.takeIf { it > 0 } ?: 0

        // Update active drive session if still driving
        val latestActive = storage.loadActiveDriveSession()
        if (latestActive != null && latestActive.id == activeSession.id) {
            storage.saveActiveDriveSession(
                latestActive.copy(
                    startSoc = liveSoc ?: latestActive.startSoc,
                    startOdometer = if (liveOdo > 0) liveOdo else latestActive.startOdometer,
                    distanceUnit = config.distanceUnit,
                    climateOnAtStart = status.climateOn,
                ),
            )
            return Result.success()
        }

        // If a very short drive already finished before this worker returned, backfill its start metrics
        val pendingTrip = storage.loadTripHistory().firstOrNull { it.id == activeSession.id && it.pendingBluelinkSync }
        if (pendingTrip != null && (pendingTrip.startSoc == null || pendingTrip.startOdometer == 0)) {
            storage.upsertTripRecord(
                pendingTrip.copy(
                    startSoc = pendingTrip.startSoc ?: liveSoc,
                    startOdometer = if (pendingTrip.startOdometer > 0) pendingTrip.startOdometer else liveOdo,
                    startOdometerUnit = config.distanceUnit,
                    climateOnAtStart = pendingTrip.climateOnAtStart ?: status.climateOn,
                ),
            )
        }
        return Result.success()
    }
}

class PostParkWatchdogWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val storage = runCatching { BluewinkStorage.getInstance(applicationContext) }.getOrNull()
            ?: return Result.success()
        val config = storage.loadConfig() ?: return Result.success()
        if (config.isDemo || (config.auth.username.isBlank() && config.auth.refreshToken.isBlank())) {
            return Result.success()
        }

        val watchdogSettings = storage.loadWatchdogSettings()
        // Use cached server status (forceUpdate=false) so background workers NEVER burn Hyundai's daily remote wake limit;
        // trip distance & mi/kWh come from our local 1.5s GNSS + IONIQ 5 physics model + Open-Meteo weather + OSRM fallback!
        val snapshotResult = runCatching {
            val client = BluelinkFactory.createAndInit(config, storage, refreshAuth = false)
            if (client.loginFailed) return@runCatching null
            client.getStatus(forceUpdate = false, noCache = true, includeLocation = false)
        }
        if (snapshotResult.isFailure) {
            // Still try OSRM road-distance refinement even if Bluelink is unreachable
            refinePendingTrip(
                storage = storage,
                endOdometer = 0,
                endSoc = null,
                statusTimestampMs = 0L,
                endUnit = config.distanceUnit,
                settings = watchdogSettings,
            )
            return if (runAttemptCount < 1) Result.retry() else Result.success()
        }
        val snapshot = snapshotResult.getOrNull()
        if (snapshot == null) {
            refinePendingTrip(
                storage = storage,
                endOdometer = 0,
                endSoc = null,
                statusTimestampMs = 0L,
                endUnit = config.distanceUnit,
                settings = watchdogSettings,
            )
            return Result.success()
        }

        val status = snapshot.status
        val carName = snapshot.car.nickName.ifBlank { snapshot.car.modelName }.ifBlank { "Your EV" }

        // 1. Record 12V battery sample (only when valid 1..100%) & check ICCU/12V health
        if (status.twelveSoc in 1..100) {
            val updated12vHistory = storage.appendTwelveVoltSample(
                TwelveVoltSample(
                    timestampMs = System.currentTimeMillis(),
                    percent = status.twelveSoc,
                    isParked = !status.engineOn,
                ),
            )
            if (watchdogSettings.twelveVoltAlertEnabled) {
                val analysis = EvInsightsCalculator.analyzeTwelveVoltHealth(
                    samples = updated12vHistory,
                    currentPercent = status.twelveSoc,
                    lowThreshold = watchdogSettings.twelveVoltLowThreshold,
                    currentlyParked = !status.engineOn,
                )
                if (analysis.shouldAlert) {
                    WatchdogNotificationHelper.showTwelveVoltAlert(applicationContext, carName, analysis.summary)
                }
            }
        }

        // 2. Forgot-to-Lock / Open-Door Watchdog (skip if server telemetry predates parking, e.g. underground garage)
        val activeSpot = storage.loadActiveParkedSpot()
        val telemetryIsPostPark = activeSpot == null ||
            status.lastRemoteStatusCheckMs <= 0L ||
            status.lastRemoteStatusCheckMs >= (activeSpot.parkedAtMs - 60_000L)
        if (telemetryIsPostPark) {
            val lockIssues = EvInsightsCalculator.evaluatePostParkAlerts(status, watchdogSettings)
            if (lockIssues.isNotEmpty()) {
                WatchdogNotificationHelper.showLockWatchdogAlert(applicationContext, carName, lockIssues)
            }
        }

        // 3. Refine the most recent pending auto-logged trip (only if ended within last 2 hours)
        refinePendingTrip(
            storage = storage,
            endOdometer = status.odometer,
            endSoc = status.soc.takeIf { it > 0.0 },
            statusTimestampMs = status.lastRemoteStatusCheckMs,
            endUnit = config.distanceUnit,
            settings = watchdogSettings,
        )

        // 4. If plugged in or charging, evaluate & start Charge Target / Idle-Fee Monitor
        val prevChargeState = storage.loadChargeAlertState()
        val chargeEval = EvInsightsCalculator.evaluateChargeMonitor(status, prevChargeState, watchdogSettings)
        storage.saveChargeAlertState(chargeEval.nextState)
        chargeEval.targetReachedAlert?.let {
            WatchdogNotificationHelper.showChargeAlert(applicationContext, carName, "Charging Target Reached", it)
        }
        chargeEval.chargeFaultAlert?.let {
            WatchdogNotificationHelper.showChargeAlert(applicationContext, carName, "Charging Stopped Early", it)
        }
        if (chargeEval.shouldKeepMonitoring && (watchdogSettings.chargeTargetAlertEnabled || watchdogSettings.chargeFaultAlertEnabled)) {
            WatchdogScheduler.scheduleChargingMonitor(applicationContext, delayMinutes = 10L, fromSelf = false)
        } else {
            WatchdogScheduler.cancelChargingMonitor(applicationContext)
        }

        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(applicationContext, delaySeconds = 6L)
        ParkingEventBus.notifyUpdated()
        return Result.success()
    }

    private suspend fun refinePendingTrip(
        storage: BluewinkStorage,
        endOdometer: Int,
        endSoc: Double?,
        statusTimestampMs: Long,
        endUnit: DistanceUnit,
        settings: WatchdogSettings,
    ) {
        val trips = storage.loadTripHistory()
        val pending = trips.firstOrNull { it.pendingBluelinkSync } ?: return
        val now = System.currentTimeMillis()
        // Never overwrite an old multi-day pending trip with today's odometer/SoC
        if ((now - pending.endedAtMs) > 2 * 60 * 60_000L) {
            storage.upsertTripRecord(pending.copy(pendingBluelinkSync = false))
            return
        }

        val telemetryIsFresh = endSoc != null && (statusTimestampMs <= 0L || statusTimestampMs >= (pending.startedAtMs - 120_000L))

        val startMiles = if (pending.startOdometer > 0) {
            if (pending.startOdometerUnit == DistanceUnit.KM) {
                pending.startOdometer * 0.621371
            } else {
                pending.startOdometer.toDouble()
            }
        } else {
            0.0
        }
        val endMiles = if (telemetryIsFresh && endOdometer > 0) {
            if (endUnit == DistanceUnit.KM) endOdometer * 0.621371 else endOdometer.toDouble()
        } else {
            0.0
        }
        val odoDeltaMiles = if (startMiles > 0.0 && endMiles > startMiles) {
            endMiles - startMiles
        } else {
            null
        }

        // Tier 3 fallback: if live GPS path wasn't recorded (< 3 breadcrumb points), ask free OSRM
        // for the real road distance between start & end GPS instead of straight-line Haversine.
        val osrmRoadMiles = if (
            pending.gpsPointsCount < 3 &&
            pending.startLatitude != null && pending.startLongitude != null &&
            pending.endLatitude != null && pending.endLongitude != null
        ) {
            val straight = com.bluewink.android.parking.ParkingNavigationMath.distanceMeters(
                pending.startLatitude,
                pending.startLongitude,
                pending.endLatitude,
                pending.endLongitude,
            ) / 1609.344
            if (straight >= 0.15) {
                AbrpRouteEngine.fetchDrivingDistanceMiles(
                    pending.startLatitude,
                    pending.startLongitude,
                    pending.endLatitude,
                    pending.endLongitude,
                )
            } else {
                null
            }
        } else {
            null
        }

        val (bestDistance, distanceSource) = EvInsightsCalculator.resolveBestTripDistanceMiles(
            gpsPathMiles = if (pending.gpsPointsCount >= 3) pending.distanceMiles else 0.0,
            gpsPointsCount = pending.gpsPointsCount,
            straightLineMiles = pending.distanceMiles,
            odoDeltaMiles = odoDeltaMiles,
            osrmRoadMiles = osrmRoadMiles,
        )

        // Apply time-integrated AC/Heat + fan speed energy + ambient weather adjustment
        val adjustedPhysicsKwh = pending.physicsEnergyKwh?.let { basePhysics ->
            val lat = pending.endLatitude ?: pending.startLatitude
            val lon = pending.endLongitude ?: pending.startLongitude
            val ambientTempC = if (lat != null && lon != null) {
                AbrpRouteEngine.fetchAmbientTempCelsius(lat, lon)
            } else {
                null
            }
            val scaledBase = if (pending.distanceMiles > 0.25 && bestDistance > pending.distanceMiles * 1.15) {
                basePhysics * (bestDistance / pending.distanceMiles)
            } else {
                basePhysics
            }
            EvPhysicsEnergyModel.applyHvacAndWeatherEnergy(
                baseDrivePhysicsKwh = scaledBase,
                durationMs = (pending.endedAtMs - pending.startedAtMs).coerceAtLeast(0L),
                mode = settings.hvacMode,
                fanSpeed = settings.hvacFanSpeed,
                ambientTempCelsius = ambientTempC,
                bluelinkClimateOn = pending.climateOnAtStart,
            )
        }

        val refined = EvInsightsCalculator.buildTripRecord(
            id = pending.id,
            startedAtMs = pending.startedAtMs,
            endedAtMs = pending.endedAtMs,
            distanceMiles = bestDistance,
            startSoc = pending.startSoc,
            endSoc = if (telemetryIsFresh) endSoc else pending.endSoc,
            settings = settings,
            deviceName = pending.deviceName,
            pendingBluelinkSync = false,
            startOdometer = pending.startOdometer,
            startOdometerUnit = pending.startOdometerUnit,
            startLatitude = pending.startLatitude,
            startLongitude = pending.startLongitude,
            endLatitude = pending.endLatitude,
            endLongitude = pending.endLongitude,
            distanceSource = distanceSource,
            gpsPointsCount = pending.gpsPointsCount,
            physicsEnergyKwh = adjustedPhysicsKwh,
            climateOnAtStart = pending.climateOnAtStart,
        )
        storage.upsertTripRecord(refined)
    }
}

class ChargingMonitorWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val storage = runCatching { BluewinkStorage.getInstance(applicationContext) }.getOrNull()
            ?: return Result.success()
        val config = storage.loadConfig() ?: return Result.success()
        if (config.isDemo || (config.auth.username.isBlank() && config.auth.refreshToken.isBlank())) {
            return Result.success()
        }

        val watchdogSettings = storage.loadWatchdogSettings()
        if (!watchdogSettings.chargeTargetAlertEnabled && !watchdogSettings.chargeFaultAlertEnabled) {
            return Result.success()
        }

        val snapshotResult = runCatching {
            val client = BluelinkFactory.createAndInit(config, storage, refreshAuth = false)
            if (client.loginFailed) return@runCatching null
            client.getStatus(forceUpdate = false, noCache = true, includeLocation = false)
        }
        if (snapshotResult.isFailure) {
            return if (runAttemptCount < 3) Result.retry() else Result.success()
        }
        val snapshot = snapshotResult.getOrNull() ?: return Result.success()

        val status = snapshot.status
        val carName = snapshot.car.nickName.ifBlank { snapshot.car.modelName }.ifBlank { "Your EV" }

        if (status.twelveSoc in 1..100) {
            storage.appendTwelveVoltSample(
                TwelveVoltSample(
                    timestampMs = System.currentTimeMillis(),
                    percent = status.twelveSoc,
                    isParked = !status.engineOn,
                ),
            )
        }

        val prev = storage.loadChargeAlertState()
        val eval = EvInsightsCalculator.evaluateChargeMonitor(status, prev, watchdogSettings)
        storage.saveChargeAlertState(eval.nextState)

        eval.targetReachedAlert?.let {
            WatchdogNotificationHelper.showChargeAlert(applicationContext, carName, "Charging Target Reached", it)
        }
        eval.chargeFaultAlert?.let {
            WatchdogNotificationHelper.showChargeAlert(applicationContext, carName, "Charging Stopped Early", it)
        }

        ParkingEventBus.notifyUpdated()

        // Use APPEND_OR_REPLACE so we never cancel our own running worker instance
        if (eval.shouldKeepMonitoring) {
            WatchdogScheduler.scheduleChargingMonitor(applicationContext, delayMinutes = 10L, fromSelf = true)
        }

        return Result.success()
    }
}
