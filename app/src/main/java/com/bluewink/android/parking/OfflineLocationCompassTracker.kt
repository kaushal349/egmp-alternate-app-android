package com.bluewink.android.parking

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

data class LiveNavigationTelemetry(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val speedMps: Float? = null,
    val gpsBearingDegrees: Float? = null,
    val headingDegrees: Float? = null,
    val hasCompassSensor: Boolean = true,
    val needsCompassCalibration: Boolean = false,
    val isGpsEnabled: Boolean = true,
    val breadcrumbs: List<Pair<Double, Double>> = emptyList(),
)

/**
 * Pure-Android offline GPS + Magnetometer/RotationVector tracker.
 * Works with zero internet / in Airplane Mode using device GPS satellites and compass sensors.
 * Remaps sensor coordinates when held upright so the arrow stays stable during normal walking.
 */
class OfflineLocationCompassTracker(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val _telemetry = MutableStateFlow(LiveNavigationTelemetry())
    val telemetry: StateFlow<LiveNavigationTelemetry> = _telemetry.asStateFlow()

    private var sensorsStarted = false
    private var locationStarted = false
    private var smoothedHeading: Float? = null
    private var lastLocation: Location? = null
    private var cachedDeclinationDeg: Float = 0f
    private var declinationLocation: Location? = null

    private val rotationMatrix = FloatArray(9)
    private val remappedRotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var gravityValues: FloatArray? = null
    private var magneticValues: FloatArray? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleNewLocation(location)
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        override fun onProviderEnabled(provider: String) {
            updateGpsEnabledState()
        }

        override fun onProviderDisabled(provider: String) {
            updateGpsEnabledState()
        }
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val rawMagneticAzimuthDeg: Float? = when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    extractStableAzimuthDegrees(rotationMatrix)
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    gravityValues = event.values.clone()
                    computeAccelMagAzimuth()
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    magneticValues = event.values.clone()
                    computeAccelMagAzimuth()
                }
                else -> null
            }

            if (rawMagneticAzimuthDeg != null) {
                val trueNorthDeg = ParkingNavigationMath.normalizeDegrees(
                    rawMagneticAzimuthDeg.toDouble() + cachedDeclinationDeg.toDouble(),
                ).toFloat()
                val nextHeading = smoothedHeading?.let { current ->
                    ParkingNavigationMath.smoothAngleDegrees(current, trueNorthDeg, alpha = 0.22f)
                } ?: trueNorthDeg
                smoothedHeading = nextHeading

                _telemetry.update { it.copy(headingDegrees = nextHeading) }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
                val needsCal = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                    accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
                _telemetry.update { it.copy(needsCompassCalibration = needsCal) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        updateGpsEnabledState()
        if (!sensorsStarted) {
            startSensors()
        }

        if (locationStarted || !BluetoothParkingHelper.hasAnyLocationPermission(appContext)) return
        val lm = locationManager ?: return
        locationStarted = true

        // Seed immediately with best last-known location so distance appears right away
        val seed = lm.allProviders.mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.minByOrNull { loc ->
            val ageSec = ((System.currentTimeMillis() - loc.time).coerceAtLeast(0L)) / 1000.0
            val acc = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 100.0
            acc + ageSec * 0.5
        }
        if (seed != null) {
            handleNewLocation(seed)
        }

        val providers = buildList {
            if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                lm.allProviders.contains(LocationManager.FUSED_PROVIDER)
            ) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
        }
        for (provider in providers) {
            runCatching {
                lm.requestLocationUpdates(
                    provider,
                    1_500L,
                    1.0f,
                    locationListener,
                    Looper.getMainLooper(),
                )
            }
        }
    }

    fun stop() {
        if (locationStarted) {
            locationStarted = false
            runCatching { locationManager?.removeUpdates(locationListener) }
        }
        if (sensorsStarted) {
            sensorsStarted = false
            runCatching { sensorManager?.unregisterListener(sensorListener) }
        }
    }

    fun clearBreadcrumbs() {
        _telemetry.update { it.copy(breadcrumbs = emptyList()) }
    }

    private fun startSensors() {
        val sm = sensorManager
        if (sm == null) {
            _telemetry.update { it.copy(hasCompassSensor = false) }
            return
        }
        val rotationVector = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVector != null) {
            sensorsStarted = true
            sm.registerListener(sensorListener, rotationVector, SensorManager.SENSOR_DELAY_UI)
            _telemetry.update { it.copy(hasCompassSensor = true) }
            return
        }

        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (accel != null && mag != null) {
            sensorsStarted = true
            sm.registerListener(sensorListener, accel, SensorManager.SENSOR_DELAY_UI)
            sm.registerListener(sensorListener, mag, SensorManager.SENSOR_DELAY_UI)
            _telemetry.update { it.copy(hasCompassSensor = true) }
        } else {
            _telemetry.update { it.copy(hasCompassSensor = false) }
        }
    }

    /**
     * Prevents gimbal lock when the user holds the phone upright (pitched up or down) while walking.
     */
    private fun extractStableAzimuthDegrees(matrix: FloatArray): Float {
        SensorManager.getOrientation(matrix, orientationAngles)
        val pitchDeg = Math.toDegrees(orientationAngles[1].toDouble())
        return when {
            pitchDeg < -55.0 -> {
                SensorManager.remapCoordinateSystem(
                    matrix,
                    SensorManager.AXIS_X,
                    SensorManager.AXIS_Z,
                    remappedRotationMatrix,
                )
                SensorManager.getOrientation(remappedRotationMatrix, orientationAngles)
                Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
            }
            pitchDeg > 55.0 -> {
                SensorManager.remapCoordinateSystem(
                    matrix,
                    SensorManager.AXIS_X,
                    SensorManager.AXIS_MINUS_Z,
                    remappedRotationMatrix,
                )
                SensorManager.getOrientation(remappedRotationMatrix, orientationAngles)
                Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
            }
            else -> Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
        }
    }

    private fun handleNewLocation(location: Location) {
        val previous = lastLocation
        if (previous != null) {
            // Reject stale cached network fixes that are older than our latest GPS fix
            if (location.time + 2_000L < previous.time) return
            val prevAgeMs = location.time - previous.time
            val isMuchWorse = location.hasAccuracy() && previous.hasAccuracy() &&
                location.accuracy > previous.accuracy * 2.5f &&
                location.accuracy > 35f &&
                prevAgeMs <= 15_000L
            if (isMuchWorse) return
        }

        lastLocation = location
        updateCachedDeclination(location)

        _telemetry.update { state ->
            val updatedTrail = appendBreadcrumb(state.breadcrumbs, location.latitude, location.longitude)
            state.copy(
                latitude = location.latitude,
                longitude = location.longitude,
                altitudeMeters = if (location.hasAltitude()) location.altitude else state.altitudeMeters,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else state.accuracyMeters,
                speedMps = if (location.hasSpeed()) location.speed else null,
                gpsBearingDegrees = if (location.hasBearing() && location.speed > 0.6f) location.bearing else state.gpsBearingDegrees,
                breadcrumbs = updatedTrail,
            )
        }
    }

    private fun updateCachedDeclination(location: Location) {
        val prev = declinationLocation
        if (prev != null && prev.distanceTo(location) < 1_000f) return
        declinationLocation = location
        cachedDeclinationDeg = runCatching {
            GeomagneticField(
                location.latitude.toFloat(),
                location.longitude.toFloat(),
                location.altitude.toFloat(),
                System.currentTimeMillis(),
            ).declination
        }.getOrDefault(0f)
    }

    private fun appendBreadcrumb(
        existing: List<Pair<Double, Double>>,
        lat: Double,
        lon: Double,
    ): List<Pair<Double, Double>> {
        val last = existing.lastOrNull()
        if (last != null) {
            val moved = ParkingNavigationMath.distanceMeters(last.first, last.second, lat, lon)
            if (moved < MIN_BREADCRUMB_STEP_METERS) return existing
        }
        return (existing + (lat to lon)).takeLast(MAX_BREADCRUMBS)
    }

    private fun computeAccelMagAzimuth(): Float? {
        val g = gravityValues ?: return null
        val m = magneticValues ?: return null
        val success = SensorManager.getRotationMatrix(rotationMatrix, null, g, m)
        if (!success) return null
        return extractStableAzimuthDegrees(rotationMatrix)
    }

    private fun updateGpsEnabledState() {
        val lm = locationManager
        val enabled = lm != null && (
            runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ||
                runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
            )
        _telemetry.update { it.copy(isGpsEnabled = enabled) }
    }

    companion object {
        private const val MIN_BREADCRUMB_STEP_METERS = 3.0
        private const val MAX_BREADCRUMBS = 150
    }
}
