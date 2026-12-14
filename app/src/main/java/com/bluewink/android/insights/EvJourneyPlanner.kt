package com.bluewink.android.insights

import com.bluewink.android.model.TempUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class WeatherCondition(
    val label: String,
    val detailFahrenheit: String,
    val detailCelsius: String,
    val multiplier: Double,
) {
    MILD("Mild", "60–75°F", "15–24°C", 1.00),
    HOT("Hot", "90°F+ AC", "32°C+ AC", 0.93),
    COLD("Cold", "35–50°F", "2–10°C", 0.85),
    FREEZING("Freezing", "< 32°F", "< 0°C", 0.72),
    ;

    val detail: String get() = detailFahrenheit

    fun detailFor(tempUnit: TempUnit): String =
        if (tempUnit == TempUnit.C) detailCelsius else detailFahrenheit
}

enum class CruisingSpeed(val label: String, val mph: Int, val baseMiPerKwh: Double) {
    MIXED("55 mph", 55, 3.85),
    HIGHWAY_65("65 mph", 65, 3.40),
    HIGHWAY_70("70 mph", 70, 3.10),
    HIGHWAY_75("75 mph", 75, 2.80),
    HIGHWAY_80("80 mph", 80, 2.50),
}

enum class ChargerSpeedTier(
    val label: String,
    val shortLabel: String,
    val avgKwUpTo80: Double,
    val avgKwAbove80: Double,
) {
    FAST_800V("800V Fast (250–350 kW)", "350 kW", 185.0, 55.0),
    DC_150KW("150 kW DC Fast", "150 kW", 120.0, 50.0),
    TESLA_400V("Tesla V3 (400V ~97 kW)", "97 kW", 95.0, 48.0),
}

data class RangeEstimate(
    val effectiveMiPerKwh: Double,
    val fullRangeMiles: Int,
    val currentRangeToZeroMiles: Int,
    val safeRangeToBufferMiles: Int,
)

data class PlannedChargeStop(
    val stopNumber: Int,
    val atMile: Int,
    val legDistanceBeforeMiles: Int,
    val arriveSocPercent: Int,
    val departSocPercent: Int,
    val energyAddedKwh: Double,
    val chargeMinutes: Int,
)

data class JourneyPlanResult(
    val tripDistanceMiles: Double,
    val effectiveMiPerKwh: Double,
    val estimatedDriveMinutes: Int,
    val estimatedChargeMinutes: Int,
    val totalMinutes: Int,
    val arrivalSocPercent: Int,
    val stops: List<PlannedChargeStop>,
    val isFeasible: Boolean,
    val warningMessage: String? = null,
)

object EvJourneyPlanner {
    private const val PLUG_IN_OVERHEAD_MINUTES = 2

    fun estimateRealWorldRange(
        currentSocPercent: Double,
        batteryCapacityKwh: Double = 77.4,
        speed: CruisingSpeed = CruisingSpeed.HIGHWAY_70,
        weather: WeatherCondition = WeatherCondition.MILD,
        arrivalBufferPercent: Int = 15,
    ): RangeEstimate {
        val soc = currentSocPercent.coerceIn(0.0, 100.0)
        val buffer = arrivalBufferPercent.coerceIn(5, 40)
        val effectiveMiPerKwh = speed.baseMiPerKwh * weather.multiplier
        val fullRange = batteryCapacityKwh * effectiveMiPerKwh
        val currentRange = fullRange * (soc / 100.0)
        val usableSoc = (soc - buffer).coerceAtLeast(0.0)
        val safeRange = fullRange * (usableSoc / 100.0)

        return RangeEstimate(
            effectiveMiPerKwh = effectiveMiPerKwh,
            fullRangeMiles = fullRange.roundToInt(),
            currentRangeToZeroMiles = currentRange.roundToInt(),
            safeRangeToBufferMiles = safeRange.roundToInt(),
        )
    }

    fun planJourney(
        tripDistanceMiles: Double,
        currentSocPercent: Double,
        arrivalBufferPercent: Int = 15,
        chargeToPercent: Int = 80,
        batteryCapacityKwh: Double = 77.4,
        speed: CruisingSpeed = CruisingSpeed.HIGHWAY_70,
        weather: WeatherCondition = WeatherCondition.MILD,
        chargerTier: ChargerSpeedTier = ChargerSpeedTier.FAST_800V,
    ): JourneyPlanResult {
        val distance = tripDistanceMiles.coerceAtLeast(1.0)
        val buffer = arrivalBufferPercent.coerceIn(5, 35).toDouble()
        val maxChargeTarget = chargeToPercent.coerceIn((buffer + 15.0).toInt(), 95).toDouble()
        val effectiveMiPerKwh = speed.baseMiPerKwh * weather.multiplier
        val milesPerSocPercent = (batteryCapacityKwh * effectiveMiPerKwh) / 100.0
        val driveMinutes = ceil((distance / speed.mph.toDouble()) * 60.0).toInt().coerceAtLeast(1)

        if (milesPerSocPercent <= 0.05) {
            return JourneyPlanResult(
                tripDistanceMiles = distance,
                effectiveMiPerKwh = effectiveMiPerKwh,
                estimatedDriveMinutes = driveMinutes,
                estimatedChargeMinutes = 0,
                totalMinutes = driveMinutes,
                arrivalSocPercent = 0,
                stops = emptyList(),
                isFeasible = false,
                warningMessage = "Battery capacity or efficiency is too low to plan this trip.",
            )
        }

        val maxLegMiles = (maxChargeTarget - buffer) * milesPerSocPercent
        if (maxLegMiles < 15.0) {
            return JourneyPlanResult(
                tripDistanceMiles = distance,
                effectiveMiPerKwh = effectiveMiPerKwh,
                estimatedDriveMinutes = driveMinutes,
                estimatedChargeMinutes = 0,
                totalMinutes = driveMinutes,
                arrivalSocPercent = 0,
                stops = emptyList(),
                isFeasible = false,
                warningMessage = "Lower your arrival buffer or raise target charge % to allow driving legs.",
            )
        }

        var soc = currentSocPercent.coerceIn(0.0, 100.0)
        var milesCovered = 0.0
        val stops = mutableListOf<PlannedChargeStop>()
        var warning: String? = null

        if (soc <= buffer) {
            // Need an immediate charge stop near start before hitting the highway
            val neededForEntireTrip = buffer + (distance / milesPerSocPercent)
            val targetSoc = min(maxChargeTarget, max(soc + 15.0, neededForEntireTrip)).coerceAtMost(95.0)
            val energyAdded = ((targetSoc - soc) / 100.0) * batteryCapacityKwh
            val chargeMins = estimateChargeMinutes(soc, targetSoc, batteryCapacityKwh, chargerTier)
            stops.add(
                PlannedChargeStop(
                    stopNumber = 1,
                    atMile = 0,
                    legDistanceBeforeMiles = 0,
                    arriveSocPercent = soc.roundToInt(),
                    departSocPercent = targetSoc.roundToInt(),
                    energyAddedKwh = energyAdded,
                    chargeMinutes = chargeMins,
                ),
            )
            soc = targetSoc
            warning = "Starting at or below your ${buffer.toInt()}% buffer — charge before departing."
        }

        val maxStopsGuard = 20
        while (milesCovered < distance - 0.5 && stops.size < maxStopsGuard) {
            val remainingMiles = distance - milesCovered
            val safeRangeMiles = (soc - buffer).coerceAtLeast(0.0) * milesPerSocPercent

            if (safeRangeMiles >= remainingMiles) {
                soc -= (remainingMiles / milesPerSocPercent)
                milesCovered = distance
                break
            }

            // Drive until hitting the arrival buffer, then stop to charge
            val legMiles = min(safeRangeMiles.coerceAtLeast(1.0), remainingMiles)
            milesCovered += legMiles
            val remainingAfterStop = (distance - milesCovered).coerceAtLeast(0.0)
            if (remainingAfterStop <= 0.5) {
                soc = (soc - (legMiles / milesPerSocPercent)).coerceAtLeast(0.0)
                milesCovered = distance
                break
            }
            val arriveSoc = buffer

            // On the final stop, only charge as much as needed (+3% headroom) so you get back on the road faster
            val socNeededForRest = buffer + (remainingAfterStop / milesPerSocPercent) + 3.0
            val departSoc = if (socNeededForRest <= maxChargeTarget) {
                socNeededForRest.coerceIn(arriveSoc + 10.0, maxChargeTarget)
            } else {
                maxChargeTarget
            }

            val energyAdded = ((departSoc - arriveSoc) / 100.0) * batteryCapacityKwh
            val chargeMins = estimateChargeMinutes(arriveSoc, departSoc, batteryCapacityKwh, chargerTier)

            stops.add(
                PlannedChargeStop(
                    stopNumber = stops.size + 1,
                    atMile = milesCovered.roundToInt(),
                    legDistanceBeforeMiles = legMiles.roundToInt(),
                    arriveSocPercent = arriveSoc.roundToInt(),
                    departSocPercent = departSoc.roundToInt(),
                    energyAddedKwh = energyAdded,
                    chargeMinutes = chargeMins,
                ),
            )
            soc = departSoc
        }

        val feasible = milesCovered >= distance - 1.0
        if (!feasible && warning == null) {
            warning = "Trip exceeds the $maxStopsGuard-stop planner limit. Split into shorter legs."
        }

        val totalChargeMinutes = stops.sumOf { it.chargeMinutes }
        return JourneyPlanResult(
            tripDistanceMiles = distance,
            effectiveMiPerKwh = effectiveMiPerKwh,
            estimatedDriveMinutes = driveMinutes,
            estimatedChargeMinutes = totalChargeMinutes,
            totalMinutes = driveMinutes + totalChargeMinutes,
            arrivalSocPercent = soc.roundToInt().coerceIn(0, 100),
            stops = stops,
            isFeasible = feasible,
            warningMessage = warning,
        )
    }

    /**
     * Piece-wise 800V EV charging curve estimate: fast plateau up to 80%, tapered above 80%.
     */
    fun estimateChargeMinutes(
        fromSocPercent: Double,
        toSocPercent: Double,
        batteryCapacityKwh: Double,
        tier: ChargerSpeedTier,
    ): Int {
        if (toSocPercent <= fromSocPercent) return 0
        val lowBandStart = fromSocPercent.coerceIn(0.0, 80.0)
        val lowBandEnd = toSocPercent.coerceIn(0.0, 80.0)
        val highBandStart = fromSocPercent.coerceIn(80.0, 100.0)
        val highBandEnd = toSocPercent.coerceIn(80.0, 100.0)

        val lowKwh = ((lowBandEnd - lowBandStart).coerceAtLeast(0.0) / 100.0) * batteryCapacityKwh
        val highKwh = ((highBandEnd - highBandStart).coerceAtLeast(0.0) / 100.0) * batteryCapacityKwh

        val lowHours = lowKwh / tier.avgKwUpTo80
        val highHours = highKwh / tier.avgKwAbove80
        return ceil((lowHours + highHours) * 60.0).toInt() + PLUG_IN_OVERHEAD_MINUTES
    }

    fun formatDuration(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }
}
