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
import com.bluewink.android.parking.BluetoothParkingHelper
import com.bluewink.android.parking.ParkingNavigationMath
import com.bluewink.android.parking.ParkingNotificationHelper
import com.bluewink.android.storage.BluewinkStorage
import java.util.Locale

data class TrackedDriveSnapshot(
    val sessionId: String?,
    val trackedMeters: Double,
    val pointsCount: Int,
    val lastLatitude: Double?,
    val lastLongitude: Double?,
    val lastFixTimeMs: Long,
    val lastAccuracyMeters: Float?,
)

/**
 * Pure, unit-testable GPS step filter that rejects GPS jitter when stopped and
 * impossible speed jumps/teleports while accumulating true road-by-road distance.
 */
object TripPathFilter {
    const val MAX_ACCURACY_METERS = 40f
    const val MIN_STEP_MOVING_METERS = 6.0
    const val MIN_STEP_SLOW_METERS = 12.0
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
        val minStep = if (reportedSpeedMps != null && reportedSpeedMps >= 1.5f) {
            MIN_STEP_MOVING_METERS
        } else {
            MIN_STEP_SLOW_METERS
        }
        return if (distMeters >= minStep) distMeters else null
    }
}

/**
 * Lightweight, 100% automatic foreground GPS path recorder that runs ONLY while
 * connected to the car's Bluetooth (zero battery drain while parked).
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
            val notif = buildNotification(0.0, distanceUnit)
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
                lastLat = existing?.lastTrackedLatitude ?: existing?.startLatitude
                lastLon = existing?.lastTrackedLongitude ?: existing?.startLongitude
                lastFixTimeMs = existing?.startedAtMs ?: System.currentTimeMillis()
                lastAccuracy = null
                lastPersistedMeters = trackedMeters
                lastPersistTimeMs = System.currentTimeMillis()
            }
        }

        startGpsUpdates()
        scheduleSafetyAutoStop()
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startGpsUpdates() {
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

        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    3_000L,
                    8f,
                    listener,
                    Looper.getMainLooper(),
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                if (lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.FUSED_PROVIDER,
                        4_000L,
                        10f,
                        listener,
                        Looper.getMainLooper(),
                    )
                }
            }
        }
    }

    private fun handleLocationUpdate(location: Location) {
        val now = System.currentTimeMillis()
        val acc = if (location.hasAccuracy()) location.accuracy else 25f
        val speedMps = if (location.hasSpeed()) location.speed else null

        val updatedTotalMeters: Double
        val shouldPersist: Boolean
        val currentSessionId: String?
        val currentPoints: Int

        synchronized(stateLock) {
            val prevLat = lastLat
            val prevLon = lastLon
            if (prevLat == null || prevLon == null) {
                if (acc <= TripPathFilter.MAX_ACCURACY_METERS) {
                    lastLat = location.latitude
                    lastLon = location.longitude
                    lastFixTimeMs = now
                    lastAccuracy = acc
                    pointsCount = (pointsCount + 1)
                }
                updatedTotalMeters = trackedMeters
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
                    trackedMeters += accepted
                    lastLat = location.latitude
                    lastLon = location.longitude
                    lastFixTimeMs = now
                    lastAccuracy = acc
                    pointsCount += 1
                }
                updatedTotalMeters = trackedMeters
            }
            currentSessionId = activeSessionId
            currentPoints = pointsCount
            shouldPersist = (updatedTotalMeters - lastPersistedMeters) >= 150.0 ||
                (now - lastPersistTimeMs) >= 20_000L
            if (shouldPersist) {
                lastPersistedMeters = updatedTotalMeters
                lastPersistTimeMs = now
            }
        }

        if (shouldPersist && currentSessionId != null) {
            persistProgress(currentSessionId, updatedTotalMeters, currentPoints, location.latitude, location.longitude)
        }

        if ((now - lastNotifUpdateMs) >= 8_000L) {
            lastNotifUpdateMs = now
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFICATION_ID, buildNotification(updatedTotalMeters, distanceUnit))
        }
    }

    private fun persistProgress(
        sessionId: String,
        meters: Double,
        points: Int,
        lat: Double,
        lon: Double,
    ) {
        runCatching {
            val storage = BluewinkStorage.getInstance(applicationContext)
            val current = storage.loadActiveDriveSession() ?: return
            if (current.id != sessionId) return
            storage.saveActiveDriveSession(
                current.copy(
                    trackedMeters = meters,
                    gpsPointsCount = points,
                    lastTrackedLatitude = lat,
                    lastTrackedLongitude = lon,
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

    private fun buildNotification(meters: Double, unit: DistanceUnit): Notification {
        val miles = meters / 1609.344
        val distLabel = if (unit == DistanceUnit.KM) {
            String.format(Locale.US, "%.1f km", miles * 1.60934)
        } else {
            String.format(Locale.US, "%.1f mi", miles)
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
            .setContentTitle("Recording EV Drive • $distLabel")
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
        private var lastLat: Double? = null
        private var lastLon: Double? = null
        private var lastFixTimeMs: Long = 0L
        private var lastAccuracy: Float? = null

        fun startForSession(context: Context, sessionId: String) {
            val app = context.applicationContext
            // Android 10+ requires background location ("Allow all the time") to start a location FGS from a BroadcastReceiver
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
                        lastLatitude = lastLat,
                        lastLongitude = lastLon,
                        lastFixTimeMs = lastFixTimeMs,
                        lastAccuracyMeters = lastAccuracy,
                    )
                } else {
                    TrackedDriveSnapshot(null, 0.0, 0, null, null, 0L, null)
                }
                activeSessionId = null
                trackedMeters = 0.0
                pointsCount = 0
                lastLat = null
                lastLon = null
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
                description = "Silently records exact road distance while connected to your car"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }
}
