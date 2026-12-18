package com.bluewink.android.insights

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.bluewink.android.MainActivity
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.HvacClimateMode
import com.bluewink.android.parking.BluetoothParkingHelper
import com.bluewink.android.parking.ParkingNavigationMath
import com.bluewink.android.parking.ParkingNotificationHelper
import com.bluewink.android.storage.BluewinkStorage
import java.util.Locale
import kotlin.math.abs

data class TrackedDriveSnapshot(
    val sessionId: String?,
    val trackedMeters: Double,
    val pointsCount: Int,
    val physicsEnergyKwh: Double,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val lastLatitude: Double?,
    val lastLongitude: Double?,
    val lastFixTimeMs: Long,
    val lastAccuracyMeters: Float?,
)

/**
 * Pure, unit-testable high-precision GPS step filter that uses speed-gated displacement
 * to eliminate stoplight drift while sampling road curves smoothly.
 */
object TripPathFilter {
    const val MAX_ACCURACY_METERS = 28f
    const val MIN_STEP_MOVING_METERS = 3.5
    const val MIN_STEP_STATIONARY_METERS = 15.0
    const val MOVING_SPEED_THRESHOLD_MPS = 0.8f
    const val MAX_PLAUSIBLE_SPEED_MPS = 55.0 // ~123 mph

    fun acceptStepMeters(
        prevLat: Double,
        prevLon: Double,
        prevTimeMs: Long,
        newLat: Double,
        newLon: Double,
        newTimeMs: Long,
        accuracyMeters: Float,
        reportedSpeedMps: Float?,
    ): Double? {
        if (accuracyMeters > MAX_ACCURACY_METERS) return null
        val distMeters = ParkingNavigationMath.distanceMeters(prevLat, prevLon, newLat, newLon)
        val dtSec = ((newTimeMs - prevTimeMs) / 1000.0).coerceAtLeast(0.5)
        val impliedSpeedMps = distMeters / dtSec
        if (impliedSpeedMps > MAX_PLAUSIBLE_SPEED_MPS) return null
        val minStep = if (reportedSpeedMps != null && reportedSpeedMps >= MOVING_SPEED_THRESHOLD_MPS) {
            MIN_STEP_MOVING_METERS
        } else {
            MIN_STEP_STATIONARY_METERS
        }
        return if (distMeters >= minStep) distMeters else null
    }
}

/**
 * Physics-based EV energy model calibrated for Hyundai IONIQ 5 / E-GMP (~2080 kg, Cd*A 0.71 m^2).
 * Integrates aerodynamic drag, rolling resistance, kinetic acceleration/regen, elevation gain/loss,
 * and auxiliary/HVAC load across each GPS segment so trip mi/kWh closely matches the car cluster
 * instead of suffering from Bluelink's +/-1% integer SoC rounding noise.
 */
object EvPhysicsEnergyModel {
    private const val VEHICLE_MASS_KG = 2_080.0
    private const val AIR_DENSITY = 1.225
    private const val CD_AREA_M2 = 0.71
    private const val ROLLING_RESISTANCE = 0.0080
    private const val GRAVITY = 9.81
    private const val DRIVETRAIN_EFFICIENCY = 0.90
    private const val REGEN_EFFICIENCY = 0.70
    private const val BASE_ELECTRONICS_WATTS = 350.0
    private const val JOULES_PER_KWH = 3_600_000.0

    fun segmentEnergyKwh(
        distMeters: Double,
        dtSec: Double,
        prevSpeedMps: Double?,
        newSpeedMps: Double?,
        deltaAltitudeMeters: Double,
    ): Double {
        if (distMeters <= 0.5 || dtSec <= 0.0) return 0.0
        val safeDt = dtSec.coerceIn(0.5, 30.0)
        val impliedSpeed = (distMeters / safeDt).coerceIn(0.5, 45.0)
        val v1 = (prevSpeedMps ?: impliedSpeed).coerceIn(0.0, 45.0)
        val v2 = (newSpeedMps ?: impliedSpeed).coerceIn(0.0, 45.0)
        val vAvg = ((v1 + v2) / 2.0).coerceIn(0.5, 45.0)

        // 1. Aerodynamic drag + rolling resistance work (Joules)
        val aeroForce = 0.5 * AIR_DENSITY * CD_AREA_M2 * vAvg * vAvg
        val rollForce = ROLLING_RESISTANCE * VEHICLE_MASS_KG * GRAVITY
        val tractionWorkJ = (aeroForce + rollForce) * distMeters

        // 2. Elevation work (clamp GPS altitude noise to realistic +/-12% road grade)
        val maxPlausibleGradeDelta = distMeters * 0.12
        val clampedDh = deltaAltitudeMeters.coerceIn(-maxPlausibleGradeDelta, maxPlausibleGradeDelta)
        val elevWorkJ = VEHICLE_MASS_KG * GRAVITY * clampedDh

        // 3. Kinetic energy delta (acceleration vs regenerative braking)
        val kineticWorkJ = 0.5 * VEHICLE_MASS_KG * (v2 * v2 - v1 * v1)

        val netWheelWorkJ = tractionWorkJ + elevWorkJ + kineticWorkJ
        val batteryDriveJ = if (netWheelWorkJ >= 0.0) {
            netWheelWorkJ / DRIVETRAIN_EFFICIENCY
        } else {
            netWheelWorkJ * REGEN_EFFICIENCY
        }

        // 4. Base vehicle electronics only (HVAC + fan speed energy is integrated cleanly over total drive time)
        val auxJ = BASE_ELECTRONICS_WATTS * safeDt
        val totalKwh = (batteryDriveJ + auxJ) / JOULES_PER_KWH
        return totalKwh.coerceIn(-0.04, 0.35)
    }

    /**
     * Estimates additional IONIQ 5 AC/Heating + blower fan power draw (Watts) based on
     * climate mode, blower fan speed (1..8), outdoor ambient temperature, and live Bluelink climate flag.
     */
    fun estimateHvacExtraWatts(
        mode: HvacClimateMode,
        fanSpeed: Int,
        ambientTempCelsius: Double?,
        bluelinkClimateOn: Boolean?,
    ): Double {
        if (mode == HvacClimateMode.OFF) return 0.0
        // If user left mode on AUTO and Bluelink explicitly confirmed climate is OFF at drive start, add 0 W
        if (mode == HvacClimateMode.AUTO && bluelinkClimateOn == false) return 0.0

        val fan = fanSpeed.coerceIn(1, 8)
        // Blower motor draw (~38 W per fan step) + thermal airflow scaling across evaporator/heater core
        val blowerWatts = fan * 38.0
        val fanScale = 0.55 + (fan - 1) * 0.165 // Fan 1 -> 0.55x, Fan 3 -> 0.88x, Fan 5 -> 1.21x, Fan 8 -> 1.70x
        val tempC = ambientTempCelsius ?: 20.0

        val effectiveMode = when (mode) {
            HvacClimateMode.AUTO -> when {
                tempC <= 14.0 -> HvacClimateMode.HEAT
                tempC >= 24.0 -> HvacClimateMode.AC
                else -> HvacClimateMode.OFF
            }
            else -> mode
        }

        val thermalWatts = when (effectiveMode) {
            HvacClimateMode.OFF -> 0.0
            HvacClimateMode.AC -> {
                val baseAc = when {
                    tempC >= 35.0 -> 1_600.0
                    tempC >= 29.0 -> 1_150.0
                    tempC >= 23.0 -> 780.0
                    else -> 520.0
                }
                baseAc * fanScale
            }
            HvacClimateMode.HEAT -> {
                val baseHeat = when {
                    tempC <= -5.0 -> 3_100.0
                    tempC <= 3.0 -> 2_250.0
                    tempC <= 10.0 -> 1_500.0
                    else -> 950.0
                }
                baseHeat * fanScale
            }
            HvacClimateMode.AUTO -> 0.0
        }
        return if (effectiveMode == HvacClimateMode.OFF) 0.0 else (blowerWatts + thermalWatts)
    }

    /**
     * Adds time-integrated AC/Heat + fan-speed energy and cold-battery drivetrain resistance
     * onto the base driving physics energy.
     */
    fun applyHvacAndWeatherEnergy(
        baseDrivePhysicsKwh: Double,
        durationMs: Long,
        mode: HvacClimateMode,
        fanSpeed: Int,
        ambientTempCelsius: Double?,
        bluelinkClimateOn: Boolean?,
    ): Double {
        if (baseDrivePhysicsKwh <= 0.0) return 0.0
        val coldDrivetrainMultiplier = when {
            ambientTempCelsius == null -> 1.0
            ambientTempCelsius <= -5.0 -> 1.12
            ambientTempCelsius <= 4.0 -> 1.06
            else -> 1.0
        }
        val durationHours = (durationMs.coerceIn(0L, 6 * 60 * 60_000L)) / 3_600_000.0
        val hvacWatts = estimateHvacExtraWatts(mode, fanSpeed, ambientTempCelsius, bluelinkClimateOn)
        val hvacKwh = (hvacWatts / 1_000.0) * durationHours
        return (baseDrivePhysicsKwh * coldDrivetrainMultiplier) + hvacKwh
    }
}

/**
 * Lightweight, 100% automatic foreground GNSS path + physics energy recorder that runs ONLY
 * while connected to the car's Bluetooth (zero battery drain while parked).
 */
class DriveTripTrackerService : Service() {
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var maxDurationRunnable: Runnable? = null
    private var distanceUnit: DistanceUnit = DistanceUnit.MI
    private var lastPersistedMeters: Double = 0.0
    private var lastPersistTimeMs: Long = 0L
    private var lastNotifUpdateMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID)
        if (!BluetoothParkingHelper.hasAnyLocationPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val storage = runCatching { BluewinkStorage.getInstance(applicationContext) }.getOrNull()
        distanceUnit = storage?.loadConfig()?.distanceUnit ?: DistanceUnit.MI

        ensureChannel(this)
        val startedForeground = runCatching {
            val notif = buildNotification(0.0, 0.0, distanceUnit)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
            true
        }.getOrDefault(false)

        if (!startedForeground) {
            stopSelf()
            return START_NOT_STICKY
        }

        synchronized(stateLock) {
            if (activeSessionId != sessionId) {
                activeSessionId = sessionId
                val existing = storage?.loadActiveDriveSession()?.takeIf { it.id == sessionId }
                trackedMeters = existing?.trackedMeters ?: 0.0
                pointsCount = existing?.gpsPointsCount ?: 0
                physicsEnergyKwh = existing?.physicsEnergyKwh ?: 0.0
                elevationGainMeters = existing?.elevationGainMeters ?: 0.0
                elevationLossMeters = existing?.elevationLossMeters ?: 0.0
                lastLat = existing?.lastTrackedLatitude ?: existing?.startLatitude
                lastLon = existing?.lastTrackedLongitude ?: existing?.startLongitude
                lastAltitude = existing?.lastAltitudeMeters
                lastSpeedMps = existing?.lastSpeedMps
                lastFixTimeMs = existing?.startedAtMs ?: System.currentTimeMillis()
                lastAccuracy = null
                lastPersistedMeters = trackedMeters
                lastPersistTimeMs = System.currentTimeMillis()
            }
        }

        startSingleCleanGnssUpdates()
        scheduleSafetyAutoStop()
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startSingleCleanGnssUpdates() {
        if (locationListener != null) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handleLocationUpdate(location)
            }

            @Deprecated("Required on older Android versions")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        }
        locationListener = listener

        // Use ONE clean location stream (never mix GPS + FUSED simultaneously, which causes offset zigzag)
        val registeredFused = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                if (lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.FUSED_PROVIDER,
                        1_500L,
                        3f,
                        listener,
                        Looper.getMainLooper(),
                    )
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        } else {
            false
        }

        if (!registeredFused) {
            runCatching {
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        1_500L,
                        3f,
                        listener,
                        Looper.getMainLooper(),
                    )
                }
            }
        }
    }

    private fun handleLocationUpdate(location: Location) {
        val now = System.currentTimeMillis()
        val acc = if (location.hasAccuracy()) location.accuracy else 20f
        val speedMps = if (location.hasSpeed()) location.speed else null
        val altMeters = if (location.hasAltitude() && acc <= 22f) location.altitude else null

        val updatedTotalMeters: Double
        val updatedEnergyKwh: Double
        val shouldPersist: Boolean
        val currentSessionId: String?
        val currentPoints: Int
        val currentElevGain: Double
        val currentElevLoss: Double
        val currentAlt: Double?
        val currentSpd: Float?

        synchronized(stateLock) {
            val prevLat = lastLat
            val prevLon = lastLon
            if (prevLat == null || prevLon == null) {
                if (acc <= TripPathFilter.MAX_ACCURACY_METERS) {
                    lastLat = location.latitude
                    lastLon = location.longitude
                    lastAltitude = altMeters
                    lastSpeedMps = speedMps
                    lastFixTimeMs = now
                    lastAccuracy = acc
                    pointsCount += 1
                }
            } else {
                val accepted = TripPathFilter.acceptStepMeters(
                    prevLat = prevLat,
                    prevLon = prevLon,
                    prevTimeMs = lastFixTimeMs,
                    newLat = location.latitude,
                    newLon = location.longitude,
                    newTimeMs = now,
                    accuracyMeters = acc,
                    reportedSpeedMps = speedMps,
                )
                if (accepted != null) {
                    val dtSec = ((now - lastFixTimeMs) / 1000.0).coerceAtLeast(0.5)
                    val deltaAlt = if (altMeters != null && lastAltitude != null) {
                        val rawDh = altMeters - lastAltitude!!
                        // Smooth out small vertical GNSS jitter (< 1.5m)
                        if (abs(rawDh) >= 1.5) rawDh else 0.0
                    } else {
                        0.0
                    }
                    if (deltaAlt > 0.0) elevationGainMeters += deltaAlt
                    if (deltaAlt < 0.0) elevationLossMeters += abs(deltaAlt)

                    val segKwh = EvPhysicsEnergyModel.segmentEnergyKwh(
                        distMeters = accepted,
                        dtSec = dtSec,
                        prevSpeedMps = lastSpeedMps?.toDouble(),
                        newSpeedMps = speedMps?.toDouble(),
                        deltaAltitudeMeters = deltaAlt,
                    )
                    physicsEnergyKwh = (physicsEnergyKwh + segKwh).coerceAtLeast(0.0)
                    trackedMeters += accepted
                    lastLat = location.latitude
                    lastLon = location.longitude
                    if (altMeters != null) lastAltitude = altMeters
                    lastSpeedMps = speedMps
                    lastFixTimeMs = now
                    lastAccuracy = acc
                    pointsCount += 1
                }
            }
            updatedTotalMeters = trackedMeters
            updatedEnergyKwh = physicsEnergyKwh
            currentSessionId = activeSessionId
            currentPoints = pointsCount
            currentElevGain = elevationGainMeters
            currentElevLoss = elevationLossMeters
            currentAlt = lastAltitude
            currentSpd = lastSpeedMps
            shouldPersist = (updatedTotalMeters - lastPersistedMeters) >= 120.0 ||
                (now - lastPersistTimeMs) >= 15_000L
            if (shouldPersist) {
                lastPersistedMeters = updatedTotalMeters
                lastPersistTimeMs = now
            }
        }

        if (shouldPersist && currentSessionId != null) {
            persistProgress(
                sessionId = currentSessionId,
                meters = updatedTotalMeters,
                points = currentPoints,
                energyKwh = updatedEnergyKwh,
                elevGain = currentElevGain,
                elevLoss = currentElevLoss,
                lat = location.latitude,
                lon = location.longitude,
                alt = currentAlt,
                spd = currentSpd,
            )
        }

        if ((now - lastNotifUpdateMs) >= 8_000L) {
            lastNotifUpdateMs = now
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFICATION_ID, buildNotification(updatedTotalMeters, updatedEnergyKwh, distanceUnit))
        }
    }

    private fun persistProgress(
        sessionId: String,
        meters: Double,
        points: Int,
        energyKwh: Double,
        elevGain: Double,
        elevLoss: Double,
        lat: Double,
        lon: Double,
        alt: Double?,
        spd: Float?,
    ) {
        runCatching {
            val storage = BluewinkStorage.getInstance(applicationContext)
            val current = storage.loadActiveDriveSession() ?: return
            if (current.id != sessionId) return
            storage.saveActiveDriveSession(
                current.copy(
                    trackedMeters = meters,
                    gpsPointsCount = points,
                    physicsEnergyKwh = energyKwh,
                    elevationGainMeters = elevGain,
                    elevationLossMeters = elevLoss,
                    lastTrackedLatitude = lat,
                    lastTrackedLongitude = lon,
                    lastAltitudeMeters = alt,
                    lastSpeedMps = spd,
                    startLatitude = current.startLatitude ?: lat,
                    startLongitude = current.startLongitude ?: lon,
                ),
            )
        }
    }

    private fun scheduleSafetyAutoStop() {
        maxDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { stopTrackingAndSelf() }
        maxDurationRunnable = r
        mainHandler.postDelayed(r, MAX_TRACKING_DURATION_MS)
    }

    private fun stopTrackingAndSelf() {
        maxDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        maxDurationRunnable = null
        locationListener?.let { listener ->
            runCatching { locationManager?.removeUpdates(listener) }
        }
        locationListener = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        maxDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        locationListener?.let { listener ->
            runCatching { locationManager?.removeUpdates(listener) }
        }
        locationListener = null
        super.onDestroy()
    }

    private fun buildNotification(meters: Double, energyKwh: Double, unit: DistanceUnit): Notification {
        val miles = meters / 1609.344
        val distLabel = if (unit == DistanceUnit.KM) {
            String.format(Locale.US, "%.1f km", miles * 1.60934)
        } else {
            String.format(Locale.US, "%.1f mi", miles)
        }
        val effSuffix = if (miles >= 0.4 && energyKwh >= 0.08) {
            val miPerKwh = (miles / energyKwh).coerceIn(1.0, 7.0)
            if (unit == DistanceUnit.KM) {
                String.format(Locale.US, " • %.1f km/kWh", miPerKwh * 1.60934)
            } else {
                String.format(Locale.US, " • %.1f mi/kWh", miPerKwh)
            }
        } else {
            ""
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ParkingNotificationHelper.EXTRA_OPEN_TAB, WatchdogNotificationHelper.TAB_DRIVE)
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            5101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Recording EV Drive • $distLabel$effSuffix")
            .setContentText("Stops automatically when you park")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingOpen)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "bluewink_drive_tracker"
        private const val NOTIFICATION_ID = 4210
        private const val ACTION_START = "com.bluewink.android.action.START_DRIVE_TRACKER"
        private const val ACTION_STOP = "com.bluewink.android.action.STOP_DRIVE_TRACKER"
        private const val EXTRA_SESSION_ID = "session_id"
        private const val MAX_TRACKING_DURATION_MS = 6 * 60 * 60_000L

        private val stateLock = Any()
        private var activeSessionId: String? = null
        private var trackedMeters: Double = 0.0
        private var pointsCount: Int = 0
        private var physicsEnergyKwh: Double = 0.0
        private var elevationGainMeters: Double = 0.0
        private var elevationLossMeters: Double = 0.0
        private var lastLat: Double? = null
        private var lastLon: Double? = null
        private var lastAltitude: Double? = null
        private var lastSpeedMps: Float? = null
        private var lastFixTimeMs: Long = 0L
        private var lastAccuracy: Float? = null

        fun startForSession(context: Context, sessionId: String) {
            val app = context.applicationContext
            val canStartBgLocation = BluetoothParkingHelper.hasAnyLocationPermission(app) &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || BluetoothParkingHelper.hasBackgroundLocationPermission(app))
            if (!canStartBgLocation) return

            val intent = Intent(app, DriveTripTrackerService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
            runCatching {
                ContextCompat.startForegroundService(app, intent)
            }
        }

        fun stopAndCollect(context: Context, expectedSessionId: String?): TrackedDriveSnapshot {
            val snapshot = synchronized(stateLock) {
                val matches = expectedSessionId == null || activeSessionId == expectedSessionId
                val snap = if (matches) {
                    TrackedDriveSnapshot(
                        sessionId = activeSessionId,
                        trackedMeters = trackedMeters,
                        pointsCount = pointsCount,
                        physicsEnergyKwh = physicsEnergyKwh,
                        elevationGainMeters = elevationGainMeters,
                        elevationLossMeters = elevationLossMeters,
                        lastLatitude = lastLat,
                        lastLongitude = lastLon,
                        lastFixTimeMs = lastFixTimeMs,
                        lastAccuracyMeters = lastAccuracy,
                    )
                } else {
                    TrackedDriveSnapshot(null, 0.0, 0, 0.0, 0.0, 0.0, null, null, 0L, null)
                }
                activeSessionId = null
                trackedMeters = 0.0
                pointsCount = 0
                physicsEnergyKwh = 0.0
                elevationGainMeters = 0.0
                elevationLossMeters = 0.0
                lastLat = null
                lastLon = null
                lastAltitude = null
                lastSpeedMps = null
                lastFixTimeMs = 0L
                lastAccuracy = null
                snap
            }
            val app = context.applicationContext
            runCatching {
                app.stopService(Intent(app, DriveTripTrackerService::class.java))
            }
            return snapshot
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Active Drive Tracker",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Silently records exact road distance & efficiency while driving"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }
}
