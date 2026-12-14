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
import com.bluewink.android.parking.ParkingEventBus
import com.bluewink.android.storage.AndroidEncryptedStore
import com.bluewink.android.storage.BluewinkStorage
import java.util.concurrent.TimeUnit

object WatchdogScheduler {
    private const val WORK_POST_PARK = "bluewink_post_park_watchdog"
    private const val WORK_CHARGE_MONITOR = "bluewink_charge_monitor"

    fun schedulePostParkCheck(context: Context, delaySeconds: Long = 150L) {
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

    fun scheduleChargingMonitor(context: Context, delayMinutes: Long = 10L) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<ChargingMonitorWorker>()
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_CHARGE_MONITOR,
                ExistingWorkPolicy.REPLACE,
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

class PostParkWatchdogWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val storage = BluewinkStorage(AndroidEncryptedStore(applicationContext))
        val config = storage.loadConfig() ?: return Result.success()
        if (config.isDemo || config.auth.username.isBlank()) return Result.success()

        val watchdogSettings = storage.loadWatchdogSettings()
        val snapshot = runCatching {
            val client = BluelinkFactory.createAndInit(config, storage, refreshAuth = false)
            if (client.loginFailed) return@runCatching null
            client.getStatus(forceUpdate = false, noCache = true, includeLocation = false)
        }.getOrNull() ?: return Result.success()

        val status = snapshot.status
        val carName = snapshot.car.nickName.ifBlank { snapshot.car.modelName }.ifBlank { "Your EV" }

        // 1. Record 12V battery sample & check ICCU/12V health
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
            )
            if (analysis.shouldAlert) {
                WatchdogNotificationHelper.showTwelveVoltAlert(applicationContext, carName, analysis.summary)
            }
        }

        // 2. Forgot-to-Lock / Open-Door Watchdog
        val lockIssues = EvInsightsCalculator.evaluatePostParkAlerts(status, watchdogSettings)
        if (lockIssues.isNotEmpty()) {
            WatchdogNotificationHelper.showLockWatchdogAlert(applicationContext, carName, lockIssues)
        }

        // 3. Refine the most recent pending auto-logged trip using exact Bluelink odometer & SoC
        refinePendingTrip(storage, status.odometer, status.soc, config.distanceUnit, watchdogSettings)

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
            WatchdogScheduler.scheduleChargingMonitor(applicationContext, delayMinutes = 10L)
        } else {
            WatchdogScheduler.cancelChargingMonitor(applicationContext)
        }

        ParkingEventBus.notifyUpdated()
        return Result.success()
    }

    private fun refinePendingTrip(
        storage: BluewinkStorage,
        endOdometer: Int,
        endSoc: Double,
        unit: DistanceUnit,
        settings: com.bluewink.android.model.WatchdogSettings,
    ) {
        val trips = storage.loadTripHistory()
        val pending = trips.firstOrNull { it.pendingBluelinkSync } ?: return
        val activeSession = storage.loadActiveDriveSession()

        val odoDeltaMiles = if (activeSession != null && activeSession.startOdometer > 0 && endOdometer > activeSession.startOdometer) {
            val rawDelta = (endOdometer - activeSession.startOdometer).toDouble()
            if (unit == DistanceUnit.KM) rawDelta * 0.621371 else rawDelta
        } else {
            pending.distanceMiles
        }

        val finalDistance = if (odoDeltaMiles >= 0.3) odoDeltaMiles else pending.distanceMiles
        val refined = EvInsightsCalculator.buildTripRecord(
            id = pending.id,
            startedAtMs = pending.startedAtMs,
            endedAtMs = pending.endedAtMs,
            distanceMiles = finalDistance,
            startSoc = pending.startSoc ?: activeSession?.startSoc,
            endSoc = endSoc,
            settings = settings,
            deviceName = pending.deviceName,
            pendingBluelinkSync = false,
        )
        storage.upsertTripRecord(refined)
        storage.clearActiveDriveSession()
    }
}

class ChargingMonitorWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val storage = BluewinkStorage(AndroidEncryptedStore(applicationContext))
        val config = storage.loadConfig() ?: return Result.success()
        if (config.isDemo || config.auth.username.isBlank()) return Result.success()

        val watchdogSettings = storage.loadWatchdogSettings()
        if (!watchdogSettings.chargeTargetAlertEnabled && !watchdogSettings.chargeFaultAlertEnabled) {
            return Result.success()
        }

        val snapshot = runCatching {
            val client = BluelinkFactory.createAndInit(config, storage, refreshAuth = false)
            if (client.loginFailed) return@runCatching null
            client.getStatus(forceUpdate = false, noCache = true, includeLocation = false)
        }.getOrNull() ?: return Result.success()

        val status = snapshot.status
        val carName = snapshot.car.nickName.ifBlank { snapshot.car.modelName }.ifBlank { "Your EV" }

        storage.appendTwelveVoltSample(
            TwelveVoltSample(
                timestampMs = System.currentTimeMillis(),
                percent = status.twelveSoc,
                isParked = !status.engineOn,
            ),
        )

        val prev = storage.loadChargeAlertState()
        val eval = EvInsightsCalculator.evaluateChargeMonitor(status, prev, watchdogSettings)
        storage.saveChargeAlertState(eval.nextState)

        eval.targetReachedAlert?.let {
            WatchdogNotificationHelper.showChargeAlert(applicationContext, carName, "Charging Target Reached", it)
        }
        eval.chargeFaultAlert?.let {
            WatchdogNotificationHelper.showChargeAlert(applicationContext, carName, "Charging Stopped Early", it)
        }

        if (eval.shouldKeepMonitoring) {
            WatchdogScheduler.scheduleChargingMonitor(applicationContext, delayMinutes = 10L)
        } else {
            WatchdogScheduler.cancelChargingMonitor(applicationContext)
        }

        ParkingEventBus.notifyUpdated()
        return Result.success()
    }
}
