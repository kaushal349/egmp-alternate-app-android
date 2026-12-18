package com.bluewink.android.insights

import com.bluewink.android.model.BluelinkStatus
import com.bluewink.android.model.ChargeAlertState
import com.bluewink.android.model.MaintenanceItem
import com.bluewink.android.model.TripRecord
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import kotlin.math.max
import kotlin.math.roundToInt

enum class TwelveVoltHealthStatus(val label: String) {
    HEALTHY("Healthy"),
    WATCH("Keep an Eye"),
    ALERT("Attention Needed"),
}

data class TwelveVoltAnalysis(
    val latestPercent: Int?,
    val minRecentPercent: Int?,
    val parkedDropDelta: Int,
    val status: TwelveVoltHealthStatus,
    val summary: String,
    val shouldAlert: Boolean,
)

data class ChargeMonitorEvaluation(
    val nextState: ChargeAlertState,
    val targetReachedAlert: String? = null,
    val chargeFaultAlert: String? = null,
    val shouldKeepMonitoring: Boolean,
)

data class TripSummary(
    val tripCount: Int,
    val totalMiles: Double,
    val averageMiPerKwh: Double?,
    val totalElectricityCostUsd: Double,
    val totalGasSavingsUsd: Double,
)

enum class MaintenanceUrgency(val label: String) {
    OK("On Track"),
    DUE_SOON("Due Soon"),
    OVERDUE("Overdue"),
}

data class MaintenanceEvaluation(
    val item: MaintenanceItem,
    val nextDueOdometer: Int,
    val milesRemaining: Int,
    val progress: Float,
    val urgency: MaintenanceUrgency,
)

object EvInsightsCalculator {
    private const val COMPARABLE_GAS_SUV_MPG = 28.0
    private const val SHARP_PARKED_DROP_THRESHOLD = 10
    private const val MAINTENANCE_DUE_SOON_MILES = 750

    fun evaluatePostParkAlerts(status: BluelinkStatus, settings: WatchdogSettings): List<String> {
        if (!settings.lockWatchdogEnabled) return emptyList()
        // Never fire "unlocked" alerts if the vehicle is ON (driving or Utility Mode)
        if (status.engineOn) return emptyList()
        return buildList {
            if (!status.locked) add("Doors are still unlocked")
            if (status.anyDoorOpen) add("A door was left open")
            if (status.trunkOpen) add("Trunk was left open")
            if (status.hoodOpen) add("Frunk was left open")
        }
    }

    fun analyzeTwelveVoltHealth(
        samples: List<TwelveVoltSample>,
        currentPercent: Int?,
        lowThreshold: Int = 70,
        currentlyParked: Boolean = true,
    ): TwelveVoltAnalysis {
        val validCurrent = currentPercent?.takeIf { it in 1..100 }
        val validSamples = samples.filter { it.percent in 1..100 }
        val latest = validCurrent ?: validSamples.lastOrNull()?.percent
        if (latest == null) {
            return TwelveVoltAnalysis(
                latestPercent = null,
                minRecentPercent = null,
                parkedDropDelta = 0,
                status = TwelveVoltHealthStatus.HEALTHY,
                summary = "Connect to your vehicle to start tracking 12V battery & ICCU health.",
                shouldAlert = false,
            )
        }

        val recent = validSamples.takeLast(14)
        val minRecent = (recent.map { it.percent } + latest).minOrNull() ?: latest

        // Only detect a parked drop between two ADJACENT parked readings within 48 hours
        val dropDelta = if (currentlyParked && recent.size >= 2) {
            val prev = recent[recent.size - 2]
            val last = recent.last()
            val windowMs = (last.timestampMs - prev.timestampMs).coerceAtLeast(0L)
            if (prev.isParked && last.isParked && windowMs <= 48 * 60 * 60_000L) {
                (prev.percent - latest).coerceAtLeast(0)
            } else {
                0
            }
        } else {
            0
        }

        return when {
            latest <= lowThreshold -> TwelveVoltAnalysis(
                latestPercent = latest,
                minRecentPercent = minRecent,
                parkedDropDelta = dropDelta,
                status = TwelveVoltHealthStatus.ALERT,
                summary = "12V battery is low ($latest%). Check for accessories or ICCU drain.",
                shouldAlert = true,
            )
            dropDelta >= SHARP_PARKED_DROP_THRESHOLD -> TwelveVoltAnalysis(
                latestPercent = latest,
                minRecentPercent = minRecent,
                parkedDropDelta = dropDelta,
                status = TwelveVoltHealthStatus.ALERT,
                summary = "12V dropped $dropDelta% while parked (now $latest%). Keep an eye on ICCU/parasitic draw.",
                shouldAlert = true,
            )
            latest < 80 -> TwelveVoltAnalysis(
                latestPercent = latest,
                minRecentPercent = minRecent,
                parkedDropDelta = dropDelta,
                status = TwelveVoltHealthStatus.WATCH,
                summary = "12V is at $latest%. Slightly below ideal (80%+); monitor over the next few drives.",
                shouldAlert = false,
            )
            else -> TwelveVoltAnalysis(
                latestPercent = latest,
                minRecentPercent = minRecent,
                parkedDropDelta = dropDelta,
                status = TwelveVoltHealthStatus.HEALTHY,
                summary = "12V battery looks strong at $latest% (low of $minRecent% recently).",
                shouldAlert = false,
            )
        }
    }

    fun evaluateChargeMonitor(
        status: BluelinkStatus,
        prev: ChargeAlertState,
        settings: WatchdogSettings,
    ): ChargeMonitorEvaluation {
        // Unplugged -> reset session flags and stop background polling
        if (!status.isPluggedIn && !status.isCharging) {
            return ChargeMonitorEvaluation(
                nextState = ChargeAlertState(
                    lastWasCharging = false,
                    lastSoc = status.soc,
                    targetAlertSentForSession = false,
                    faultAlertSentForSession = false,
                ),
                shouldKeepMonitoring = false,
            )
        }

        val currentSocInt = status.soc.roundToInt()
        val target = settings.chargeTargetPercent.coerceIn(50, 100)
        var targetAlert: String? = null
        var faultAlert: String? = null

        // Detect a brand-new charging session if battery dropped meaningfully below previous reading or below target
        val isNewChargeSession = status.isCharging && (
            status.soc < (prev.lastSoc - 3.0) ||
                (prev.targetAlertSentForSession && status.soc < (target - 5).toDouble())
            )
        var targetSent = if (isNewChargeSession) false else prev.targetAlertSentForSession
        var faultSent = if (isNewChargeSession) false else prev.faultAlertSentForSession

        if (settings.chargeTargetAlertEnabled && !targetSent && status.soc >= target.toDouble()) {
            targetAlert = "Battery reached $currentSocInt% (target $target%). Unplug to avoid idle fees."
            targetSent = true
        }

        val stoppedEarly = prev.lastWasCharging &&
            !status.isCharging &&
            status.isPluggedIn &&
            status.soc < (target - 2).toDouble()

        if (settings.chargeFaultAlertEnabled && !faultSent && stoppedEarly) {
            faultAlert = "Charging stopped early at $currentSocInt% before your $target% target. Check the charger."
            faultSent = true
        }

        val keepMonitoring = status.isCharging && !targetSent
        return ChargeMonitorEvaluation(
            nextState = ChargeAlertState(
                lastWasCharging = status.isCharging,
                lastSoc = status.soc,
                targetAlertSentForSession = targetSent,
                faultAlertSentForSession = faultSent,
            ),
            targetReachedAlert = targetAlert,
            chargeFaultAlert = faultAlert,
            shouldKeepMonitoring = keepMonitoring,
        )
    }

    fun resolveBestTripDistanceMiles(
        gpsPathMiles: Double,
        gpsPointsCount: Int,
        straightLineMiles: Double,
        odoDeltaMiles: Double?,
        osrmRoadMiles: Double?,
    ): Pair<Double, String> {
        val validOdo = odoDeltaMiles?.takeIf { it >= 1.0 && it < 1_000.0 }
        val validOsrm = osrmRoadMiles?.takeIf { it >= 0.25 && it < 1_000.0 }

        // Tier 1: Live GPS road path (0.1 mi accuracy, handles curves & round trips)
        if (gpsPointsCount >= 3 && gpsPathMiles >= 0.25) {
            // If car odometer shows dramatically more distance (e.g. long tunnel / GPS drop), trust odometer
            if (validOdo != null && validOdo > (gpsPathMiles * 1.35 + 1.0)) {
                return validOdo to "Car Odometer"
            }
            return gpsPathMiles to "GPS Path"
        }
        // Tier 2: Live Bluelink car odometer delta
        if (validOdo != null) {
            return validOdo to "Car Odometer"
        }
        // Tier 3: Free OSRM real road distance between start & end GPS
        if (validOsrm != null) {
            return validOsrm to "Road Route"
        }
        return maxOf(gpsPathMiles, straightLineMiles).coerceAtLeast(0.0) to "GPS"
    }

    fun buildTripRecord(
        id: String,
        startedAtMs: Long,
        endedAtMs: Long,
        distanceMiles: Double,
        startSoc: Double?,
        endSoc: Double?,
        settings: WatchdogSettings,
        deviceName: String?,
        pendingBluelinkSync: Boolean,
        startOdometer: Int = 0,
        startOdometerUnit: com.bluewink.android.model.DistanceUnit = com.bluewink.android.model.DistanceUnit.MI,
        startLatitude: Double? = null,
        startLongitude: Double? = null,
        endLatitude: Double? = null,
        endLongitude: Double? = null,
        distanceSource: String = "GPS",
        gpsPointsCount: Int = 0,
        physicsEnergyKwh: Double? = null,
        climateOnAtStart: Boolean? = null,
    ): TripRecord {
        val safeMiles = distanceMiles.coerceAtLeast(0.0)
        // Usable pack capacity (~95.5% of gross 77.4 kWh = 73.9 kWh usable on 2024 IONIQ 5)
        val usableBatteryKwh = settings.batteryCapacityKwh * 0.955
        val socUsed = if (startSoc != null && endSoc != null && startSoc > endSoc) {
            startSoc - endSoc
        } else {
            null
        }
        val socEnergyKwh = socUsed?.let { (it / 100.0) * usableBatteryKwh }
        val validPhysicsKwh = physicsEnergyKwh?.takeIf { it > 0.08 && safeMiles >= 0.4 }

        // Fuse physics energy (immune to Bluelink +/-1% integer SoC rounding on short/medium trips)
        // with real Bluelink SoC energy (which dominates on longer trips where >= 5% SoC is used).
        val (resolvedEnergyKwh, efficiencySource) = when {
            validPhysicsKwh != null && socEnergyKwh != null && socUsed >= 5.0 -> {
                val socWeight = ((socUsed - 5.0) / 15.0).coerceIn(0.0, 0.70)
                // Guard against stale pre-drive SoC skewing the blend by >45%
                val ratio = socEnergyKwh / validPhysicsKwh
                if (ratio in 0.55..1.45) {
                    val blended = (socEnergyKwh * socWeight) + (validPhysicsKwh * (1.0 - socWeight))
                    blended to "Bluelink + Physics"
                } else {
                    validPhysicsKwh to "Drive Physics"
                }
            }
            validPhysicsKwh != null -> validPhysicsKwh to "Drive Physics"
            socEnergyKwh != null && socUsed >= 2.0 -> socEnergyKwh to "Car SoC"
            else -> null to null
        }

        val efficiency = if (resolvedEnergyKwh != null && resolvedEnergyKwh > 0.12 && safeMiles >= 0.5) {
            (safeMiles / resolvedEnergyKwh).coerceIn(1.2, 7.2)
        } else {
            null
        }
        val estimatedKwhForCost = resolvedEnergyKwh ?: (safeMiles / 3.6)
        val evCost = if (safeMiles >= 0.3) estimatedKwhForCost * settings.electricityRatePerKwh else null
        val equivalentGasCost = if (safeMiles >= 0.3) (safeMiles / COMPARABLE_GAS_SUV_MPG) * settings.gasPricePerGallon else null
        val savings = if (evCost != null && equivalentGasCost != null) {
            (equivalentGasCost - evCost).coerceAtLeast(0.0)
        } else {
            null
        }

        return TripRecord(
            id = id,
            startedAtMs = startedAtMs,
            endedAtMs = endedAtMs,
            distanceMiles = safeMiles,
            startSoc = startSoc,
            endSoc = endSoc,
            startOdometer = startOdometer,
            startOdometerUnit = startOdometerUnit,
            energyUsedKwh = resolvedEnergyKwh,
            efficiencyMiPerKwh = efficiency,
            estimatedCostUsd = evCost,
            gasSavingsUsd = savings,
            deviceName = deviceName,
            pendingBluelinkSync = pendingBluelinkSync,
            startLatitude = startLatitude,
            startLongitude = startLongitude,
            endLatitude = endLatitude,
            endLongitude = endLongitude,
            distanceSource = distanceSource,
            gpsPointsCount = gpsPointsCount,
            physicsEnergyKwh = validPhysicsKwh,
            efficiencySource = efficiencySource,
            climateOnAtStart = climateOnAtStart,
        )
    }

    fun summarizeTrips(trips: List<TripRecord>): TripSummary {
        if (trips.isEmpty()) {
            return TripSummary(
                tripCount = 0,
                totalMiles = 0.0,
                averageMiPerKwh = null,
                totalElectricityCostUsd = 0.0,
                totalGasSavingsUsd = 0.0,
            )
        }
        val totalMiles = trips.sumOf { it.distanceMiles }
        val tripsWithEnergy = trips.filter { it.energyUsedKwh != null && it.energyUsedKwh > 0.2 && it.distanceMiles >= 0.5 }
        val avgEff = if (tripsWithEnergy.isNotEmpty()) {
            val milesSum = tripsWithEnergy.sumOf { it.distanceMiles }
            val kwhSum = tripsWithEnergy.sumOf { it.energyUsedKwh ?: 0.0 }
            if (kwhSum > 0.0) milesSum / kwhSum else null
        } else {
            null
        }
        return TripSummary(
            tripCount = trips.size,
            totalMiles = totalMiles,
            averageMiPerKwh = avgEff,
            totalElectricityCostUsd = trips.sumOf { it.estimatedCostUsd ?: 0.0 },
            totalGasSavingsUsd = trips.sumOf { it.gasSavingsUsd ?: 0.0 },
        )
    }

    fun evaluateMaintenanceItem(item: MaintenanceItem, currentOdometerMiles: Int): MaintenanceEvaluation {
        val interval = max(item.intervalMiles, 500)
        val baseOdo = item.lastCompletedOdometer.coerceAtLeast(0)
        val nextDue = baseOdo + interval
        val remaining = nextDue - currentOdometerMiles
        val drivenSince = (currentOdometerMiles - baseOdo).coerceAtLeast(0)
        val progress = (drivenSince.toFloat() / interval.toFloat()).coerceIn(0f, 1f)
        val urgency = when {
            remaining <= 0 -> MaintenanceUrgency.OVERDUE
            remaining <= MAINTENANCE_DUE_SOON_MILES -> MaintenanceUrgency.DUE_SOON
            else -> MaintenanceUrgency.OK
        }
        return MaintenanceEvaluation(
            item = item,
            nextDueOdometer = nextDue,
            milesRemaining = remaining,
            progress = progress,
            urgency = urgency,
        )
    }
}
