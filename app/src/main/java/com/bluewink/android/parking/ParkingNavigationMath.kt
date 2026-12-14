package com.bluewink.android.parking

import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.ParkingSettings
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object ParkingNavigationMath {
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val METERS_PER_MILE = 1609.344
    private const val FEET_PER_METER = 3.28084
    private const val WALKING_SPEED_MPS = 1.35 // ~3.0 mph / 4.86 km/h
    private const val METERS_PER_GARAGE_FLOOR = 3.2

    const val ARRIVAL_THRESHOLD_METERS = 15.0

    private val VEHICLE_BT_KEYWORDS = listOf(
        "ioniq",
        "hyundai",
        "kia",
        "genesis",
        "ev6",
        "ev9",
        "gv60",
        "gv70",
        "gv80",
        "kona",
        "niro",
        "bluelink",
        "carplay",
        "android auto",
        "androidauto",
        "aawireless",
        "motorola ma1",
        "carlink",
        "ottocast",
        "autobox",
        "smartbox",
        "handsfree",
        "hands-free",
        "my car",
        "car audio",
        "car bt",
        "car kit",
        "uconnect",
        "tesla",
        "rivian",
        "polestar",
    )

    private val NON_CAR_BT_EXCLUSIONS = listOf(
        "airpods",
        "earbuds",
        "pixel buds",
        "galaxy buds",
        "headphone",
        "watch",
        "fitbit",
        "garmin",
        "speaker",
        "soundbar",
        "keyboard",
        "mouse",
    )

    /** Great-circle distance in meters using the Haversine formula. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)

        val a = (sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(rLat1) * cos(rLat2) * sin(dLon / 2.0) * sin(dLon / 2.0)).coerceIn(0.0, 1.0)
        val c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
        return EARTH_RADIUS_METERS * c
    }

    /** Initial forward azimuth (true north bearing) from point 1 to point 2 in [0, 360). */
    fun initialBearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)

        val y = sin(dLon) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
        return normalizeDegrees(Math.toDegrees(atan2(y, x)))
    }

    /** Normalizes any angle in degrees into [0.0, 360.0). */
    fun normalizeDegrees(deg: Double): Double {
        val mod = deg % 360.0
        return if (mod < 0.0) mod + 360.0 else mod
    }

    /**
     * Shortest signed angular delta in [-180, 180) from deviceHeadingDeg to targetBearingDeg.
     * Uses floor-style positive modulo so unbounded unwrapped angles (e.g. 720°) never whip backward.
     */
    fun relativeBearingDegrees(targetBearingDeg: Double, deviceHeadingDeg: Double): Float {
        val positiveMod = (((targetBearingDeg - deviceHeadingDeg + 180.0) % 360.0) + 360.0) % 360.0
        return (positiveMod - 180.0).toFloat()
    }

    /**
     * Circular low-pass filter for compass heading angles so crossing 359° <-> 0° never spins backwards.
     */
    fun smoothAngleDegrees(currentDeg: Float, targetDeg: Float, alpha: Float = 0.2f): Float {
        val clampedAlpha = alpha.coerceIn(0.01f, 1.0f)
        val delta = relativeBearingDegrees(targetDeg.toDouble(), currentDeg.toDouble())
        return normalizeDegrees((currentDeg + delta * clampedAlpha).toDouble()).toFloat()
    }

    /** Local flat-earth East (x) and North (y) offsets in meters from origin to target. */
    fun projectRelativeMeters(
        originLat: Double,
        originLon: Double,
        targetLat: Double,
        targetLon: Double,
    ): Pair<Double, Double> {
        val avgLatRad = Math.toRadians((originLat + targetLat) / 2.0)
        val northMeters = Math.toRadians(targetLat - originLat) * EARTH_RADIUS_METERS
        val eastMeters = Math.toRadians(targetLon - originLon) * EARTH_RADIUS_METERS * cos(avgLatRad)
        return eastMeters to northMeters
    }

    fun cardinalDirection(bearingDeg: Double): String {
        val normalized = normalizeDegrees(bearingDeg)
        val directions = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val index = ((normalized + 22.5) / 45.0).toInt() % directions.size
        return directions[index]
    }

    /** Plain-English turn guidance from relative angle in [-180, 180). */
    fun turnGuidanceText(relativeBearingDeg: Float): String {
        val absAngle = abs(relativeBearingDeg)
        return when {
            absAngle <= 15f -> "Straight ahead"
            absAngle <= 45f -> if (relativeBearingDeg > 0f) "Slightly to your right" else "Slightly to your left"
            absAngle <= 135f -> if (relativeBearingDeg > 0f) "Turn right" else "Turn left"
            else -> "Behind you — turn around"
        }
    }

    fun isAlignedWithCar(relativeBearingDeg: Float?, toleranceDeg: Float = 15f): Boolean {
        return relativeBearingDeg != null && abs(relativeBearingDeg) <= toleranceDeg
    }

    fun formatDistance(meters: Double, unit: DistanceUnit): String {
        val safeMeters = meters.coerceAtLeast(0.0)
        return when (unit) {
            DistanceUnit.MI -> {
                val feet = safeMeters * FEET_PER_METER
                if (feet < 528.0) {
                    "${feet.roundToInt()} ft"
                } else {
                    val miles = safeMeters / METERS_PER_MILE
                    if (miles < 10.0) {
                        String.format(Locale.US, "%.2f mi", miles)
                    } else {
                        String.format(Locale.US, "%.1f mi", miles)
                    }
                }
            }
            DistanceUnit.KM -> {
                if (safeMeters < 1000.0) {
                    "${safeMeters.roundToInt()} m"
                } else {
                    val km = safeMeters / 1000.0
                    if (km < 10.0) {
                        String.format(Locale.US, "%.2f km", km)
                    } else {
                        String.format(Locale.US, "%.1f km", km)
                    }
                }
            }
        }
    }

    fun formatAccuracy(accuracyMeters: Float, unit: DistanceUnit): String {
        val safe = accuracyMeters.coerceAtLeast(1f)
        return when (unit) {
            DistanceUnit.MI -> "±${(safe * FEET_PER_METER).roundToInt()} ft"
            DistanceUnit.KM -> "±${safe.roundToInt()} m"
        }
    }

    fun estimateWalkingMinutes(meters: Double): Int {
        if (meters <= ARRIVAL_THRESHOLD_METERS) return 0
        return ceil(meters / WALKING_SPEED_MPS / 60.0).toInt().coerceAtLeast(1)
    }

    fun formatWalkingEta(meters: Double): String {
        if (meters <= ARRIVAL_THRESHOLD_METERS) return "You're right by your car"
        if (meters < 60.0) return "< 1 min walk"
        val mins = estimateWalkingMinutes(meters)
        return if (mins < 60) {
            "$mins min walk"
        } else {
            val h = mins / 60
            val m = mins % 60
            if (m == 0) "${h} hr walk" else "${h} hr ${m} min walk"
        }
    }

    fun estimateFloorDelta(currentAltMeters: Double?, parkedAltMeters: Double?): String? {
        if (currentAltMeters == null || parkedAltMeters == null) return null
        val diff = parkedAltMeters - currentAltMeters
        if (abs(diff) < 2.6) return null
        val floors = (abs(diff) / METERS_PER_GARAGE_FLOOR).roundToInt().coerceAtLeast(1)
        val unit = if (floors == 1) "floor" else "floors"
        return if (diff > 0) "~$floors $unit above you" else "~$floors $unit below you"
    }

    fun formatCoordinates(latitude: Double, longitude: Double): String {
        return String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
    }

    fun matchesCarBluetoothDevice(
        deviceName: String?,
        deviceAddress: String?,
        settings: ParkingSettings,
        requireAutoParkEnabled: Boolean = true,
    ): Boolean {
        if (requireAutoParkEnabled && !settings.autoParkEnabled) return false

        val configuredAddress = settings.carBluetoothAddress?.trim().orEmpty()
        if (configuredAddress.isNotEmpty()) {
            return deviceAddress != null && deviceAddress.equals(configuredAddress, ignoreCase = true)
        }

        if (!settings.autoMatchVehicleName) return false
        val normalizedName = deviceName?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalizedName.isEmpty()) return false
        if (NON_CAR_BT_EXCLUSIONS.any { normalizedName.contains(it) }) return false
        return VEHICLE_BT_KEYWORDS.any { normalizedName.contains(it) }
    }
}
