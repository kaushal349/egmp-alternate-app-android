package com.bluewink.android.parking

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import com.bluewink.android.insights.EvInsightsCalculator
import com.bluewink.android.insights.WatchdogScheduler
import com.bluewink.android.model.ActiveDriveSession
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingTriggerSource
import com.bluewink.android.storage.AndroidEncryptedStore
import com.bluewink.android.storage.BluewinkStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume

class BluetoothParkingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_DISCONNECTED && action != BluetoothDevice.ACTION_ACL_CONNECTED) {
            return
        }

        val device = extractBluetoothDevice(intent) ?: return
        val appContext = context.applicationContext
        val storage = BluewinkStorage(AndroidEncryptedStore(appContext))
        val settings = storage.loadParkingSettings()

        val deviceName = if (BluetoothParkingHelper.hasBluetoothPermission(appContext)) {
            runCatching { device.name }.getOrNull()
        } else {
            null
        }
        val deviceAddress = runCatching { device.address }.getOrNull()

        if (!ParkingNavigationMath.matchesCarBluetoothDevice(deviceName, deviceAddress, settings)) {
            return
        }

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                when (action) {
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        handleCarDisconnected(appContext, storage, deviceName, settings.notifyOnAutoPark)
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        handleCarReconnected(appContext, storage, deviceName, settings.autoClearOnReconnect)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleCarDisconnected(
        context: Context,
        storage: BluewinkStorage,
        deviceName: String?,
        notify: Boolean,
    ) {
        if (!BluetoothParkingHelper.hasAnyLocationPermission(context)) {
            if (notify) {
                ParkingNotificationHelper.showLocationUnavailableNotification(context, deviceName)
            }
            return
        }

        val location = captureBestOfflineLocation(context, timeoutMs = 6_500L)
        if (location == null) {
            if (notify) {
                ParkingNotificationHelper.showLocationUnavailableNotification(context, deviceName)
            }
        } else {
            // Archive previous active spot before saving the new one
            storage.loadActiveParkedSpot()?.let { previous ->
                storage.appendParkingHistory(previous)
            }

            val spot = ParkedSpot(
                id = UUID.randomUUID().toString(),
                latitude = location.latitude,
                longitude = location.longitude,
                altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                parkedAtMs = System.currentTimeMillis(),
                source = ParkingTriggerSource.BLUETOOTH_AUTO,
                deviceName = deviceName,
            )
            storage.saveActiveParkedSpot(spot)
            ParkingTimerScheduler.cancel(context)

            if (notify) {
                ParkingNotificationHelper.showAutoParkedNotification(context, spot)
            }
        }

        // Finalize offline automatic trip log if a drive was started when Bluetooth connected
        finalizeDriveTripIfPresent(storage, location, deviceName)

        // Schedule delayed free Bluelink Basic watchdog (Forgot-to-Lock, 12V health, Charge monitor, Trip sync)
        val watchdogSettings = storage.loadWatchdogSettings()
        if (watchdogSettings.lockWatchdogEnabled ||
            watchdogSettings.twelveVoltAlertEnabled ||
            watchdogSettings.chargeTargetAlertEnabled ||
            watchdogSettings.chargeFaultAlertEnabled ||
            watchdogSettings.autoTripLogEnabled
        ) {
            WatchdogScheduler.schedulePostParkCheck(context, delaySeconds = 150L)
        }

        ParkingEventBus.notifyUpdated()
    }

    private suspend fun handleCarReconnected(
        context: Context,
        storage: BluewinkStorage,
        deviceName: String?,
        autoClearParking: Boolean,
    ) {
        val now = System.currentTimeMillis()
        if (autoClearParking) {
            val active = storage.loadActiveParkedSpot()
            if (active != null && (now - active.parkedAtMs) >= RECONNECT_DEBOUNCE_MS) {
                storage.appendParkingHistory(active)
                storage.clearActiveParkedSpot()
                ParkingTimerScheduler.cancel(context)
                ParkingNotificationHelper.cancelParkedNotification(context)
            }
        }

        // Start an automatic drive session snapshot for the Trip Log
        val watchdogSettings = storage.loadWatchdogSettings()
        if (watchdogSettings.autoTripLogEnabled) {
            val existing = storage.loadActiveDriveSession()
            if (existing == null || (now - existing.startedAtMs) > 6 * 60 * 60_000L) {
                val cachedSession = storage.loadSession()
                val config = storage.loadConfig()
                val startLoc = captureBestOfflineLocation(context, timeoutMs = 2_500L)
                storage.saveActiveDriveSession(
                    ActiveDriveSession(
                        id = UUID.randomUUID().toString(),
                        startedAtMs = now,
                        startOdometer = cachedSession?.status?.odometer ?: 0,
                        startSoc = cachedSession?.status?.soc,
                        startLatitude = startLoc?.latitude,
                        startLongitude = startLoc?.longitude,
                        distanceUnit = config?.distanceUnit ?: DistanceUnit.MI,
                        deviceName = deviceName,
                    ),
                )
            }
        }

        ParkingEventBus.notifyUpdated()
    }

    private fun finalizeDriveTripIfPresent(
        storage: BluewinkStorage,
        endLocation: Location?,
        deviceName: String?,
    ) {
        val watchdogSettings = storage.loadWatchdogSettings()
        if (!watchdogSettings.autoTripLogEnabled) return
        val session = storage.loadActiveDriveSession() ?: return
        val now = System.currentTimeMillis()
        val durationMs = now - session.startedAtMs
        if (durationMs < 60_000L) return

        val gpsMiles = if (
            session.startLatitude != null &&
            session.startLongitude != null &&
            endLocation != null
        ) {
            ParkingNavigationMath.distanceMeters(
                session.startLatitude,
                session.startLongitude,
                endLocation.latitude,
                endLocation.longitude,
            ) / 1609.344
        } else {
            0.0
        }

        // Only log trips with meaningful movement (or leave pending Bluelink odometer sync if > 2 min drive)
        if (gpsMiles < 0.2 && durationMs < 2 * 60_000L) {
            storage.clearActiveDriveSession()
            return
        }

        val trip = EvInsightsCalculator.buildTripRecord(
            id = session.id,
            startedAtMs = session.startedAtMs,
            endedAtMs = now,
            distanceMiles = gpsMiles,
            startSoc = session.startSoc,
            endSoc = null,
            settings = watchdogSettings,
            deviceName = deviceName ?: session.deviceName,
            pendingBluelinkSync = true,
        )
        storage.upsertTripRecord(trip)
    }

    @Suppress("DEPRECATION")
    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val RECONNECT_DEBOUNCE_MS = 2 * 60 * 1000L
        private const val MAX_STALE_LOCATION_MS = 10 * 60 * 1000L
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val locationExecutor = Executors.newSingleThreadExecutor()

        @SuppressLint("MissingPermission")
        suspend fun captureBestOfflineLocation(context: Context, timeoutMs: Long = 6_500L): Location? {
            if (!BluetoothParkingHelper.hasAnyLocationPermission(context)) return null
            val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null

            // Prefer fresh fix on API 30+ (uses FUSED or GPS directly, works offline via GPS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val providers = buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        locationManager.allProviders.contains(LocationManager.FUSED_PROVIDER)
                    ) {
                        add(LocationManager.FUSED_PROVIDER)
                    }
                    if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        add(LocationManager.GPS_PROVIDER)
                    }
                    if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        add(LocationManager.NETWORK_PROVIDER)
                    }
                }
                for (provider in providers) {
                    val fresh = withTimeoutOrNull(timeoutMs) {
                        suspendCancellableCoroutine { cont ->
                            val signal = CancellationSignal()
                            cont.invokeOnCancellation { signal.cancel() }
                            runCatching {
                                locationManager.getCurrentLocation(
                                    provider,
                                    signal,
                                    locationExecutor,
                                ) { loc ->
                                    if (cont.isActive) cont.resume(loc)
                                }
                            }.onFailure {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    }
                    if (fresh != null) return fresh
                }
            }

            // Fallback: best recent last-known location across all available providers
            val now = System.currentTimeMillis()
            val candidates = locationManager.allProviders.mapNotNull { provider ->
                runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
            }
            val recent = candidates.filter { (now - it.time) <= MAX_STALE_LOCATION_MS }
            val pool = recent.ifEmpty { candidates }
            return pool.minByOrNull { loc ->
                val agePenalty = ((now - loc.time).coerceAtLeast(0L) / 1000.0) * 0.5
                val accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 100.0
                accuracy + agePenalty
            }
        }
    }
}
