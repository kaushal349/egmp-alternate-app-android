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
import com.bluewink.android.model.ChargeAlertState
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingTriggerSource
import com.bluewink.android.storage.BluewinkStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class BluetoothParkingReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_DISCONNECTED && action != BluetoothDevice.ACTION_ACL_CONNECTED) {
            return
        }

        val device = extractBluetoothDevice(intent) ?: return
        val appContext = context.applicationContext
        val deviceName = if (BluetoothParkingHelper.hasBluetoothPermission(appContext)) {
            runCatching { device.name }.getOrNull()
        } else {
            null
        }
        val deviceAddress = runCatching { device.address }.getOrNull()
        val eventTimeMs = System.currentTimeMillis()

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                val storage = runCatching { BluewinkStorage.getInstance(appContext) }.getOrNull() ?: return@launch
                val settings = storage.loadParkingSettings()

                // Match car Bluetooth device FIRST so AirPods/Watches never affect car connect/disconnect signals
                if (!ParkingNavigationMath.matchesCarBluetoothDevice(
                        deviceName = deviceName,
                        deviceAddress = deviceAddress,
                        settings = settings,
                        requireAutoParkEnabled = false,
                    )
                ) {
                    return@launch
                }

                // Signal matching car reconnect immediately (before acquiring mutex) so any in-flight GPS wait aborts
                if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                    lastConnectSignalMs = eventTimeMs
                    lastHandledDisconnectMs = 0L
                }

                receiverMutex.withLock {
                    when (action) {
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                            // Debounce simultaneous disconnects (e.g. car BT + wireless Android Auto USB dongle)
                            if ((eventTimeMs - lastHandledDisconnectMs) < DUPLICATE_DISCONNECT_DEBOUNCE_MS) {
                                return@withLock
                            }
                            lastHandledDisconnectMs = eventTimeMs
                            handleCarDisconnected(
                                context = appContext,
                                storage = storage,
                                deviceName = deviceName,
                                autoParkEnabled = settings.autoParkEnabled,
                                notify = settings.notifyOnAutoPark,
                                disconnectTimeMs = eventTimeMs,
                            )
                        }
                        BluetoothDevice.ACTION_ACL_CONNECTED -> {
                            handleCarReconnected(
                                context = appContext,
                                storage = storage,
                                deviceName = deviceName,
                                autoClearParking = settings.autoClearOnReconnect,
                            )
                        }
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
        autoParkEnabled: Boolean,
        notify: Boolean,
        disconnectTimeMs: Long,
    ) {
        val hasLocPerm = BluetoothParkingHelper.hasAnyLocationPermission(context)
        val location = if (hasLocPerm) {
            captureBestOfflineLocation(context, timeoutMs = 6_000L)
        } else {
            null
        }

        // If the car reconnected while we were waiting for GPS, abort pinning/watchdog so we don't fire while driving
        if (lastConnectSignalMs > disconnectTimeMs) {
            lastHandledDisconnectMs = 0L
            return
        }

        if (autoParkEnabled) {
            if (location == null) {
                if (notify) {
                    ParkingNotificationHelper.showLocationUnavailableNotification(context, deviceName)
                }
            } else {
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
        }

        finalizeDriveTripIfPresent(storage, location, deviceName)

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
        WatchdogScheduler.cancelPostParkCheck(context)
        storage.saveChargeAlertState(ChargeAlertState())
        WatchdogScheduler.cancelChargingMonitor(context)

        if (autoClearParking) {
            val active = storage.loadActiveParkedSpot()
            if (active != null && (now - active.parkedAtMs) >= RECONNECT_DEBOUNCE_MS) {
                storage.appendParkingHistory(active)
                storage.clearActiveParkedSpot()
                ParkingTimerScheduler.cancel(context)
                ParkingNotificationHelper.cancelParkedNotification(context)
            }
        }

        val watchdogSettings = storage.loadWatchdogSettings()
        if (watchdogSettings.autoTripLogEnabled) {
            val existing = storage.loadActiveDriveSession()
            if (existing == null || (now - existing.startedAtMs) > 6 * 60 * 60_000L) {
                val cachedSession = storage.loadSession()
                val sessionFresh = cachedSession != null &&
                    (now - cachedSession.status.lastStatusCheckMs) <= MAX_CACHED_STATUS_AGE_MS
                val config = storage.loadConfig()
                val startLoc = captureBestOfflineLocation(context, timeoutMs = 2_500L)
                storage.saveActiveDriveSession(
                    ActiveDriveSession(
                        id = UUID.randomUUID().toString(),
                        startedAtMs = now,
                        startOdometer = if (sessionFresh) cachedSession?.status?.odometer ?: 0 else 0,
                        startSoc = if (sessionFresh) cachedSession?.status?.soc else null,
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
        val session = storage.loadActiveDriveSession() ?: return
        storage.clearActiveDriveSession()

        val watchdogSettings = storage.loadWatchdogSettings()
        if (!watchdogSettings.autoTripLogEnabled) return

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

        if (gpsMiles < 0.2 && durationMs < 2 * 60_000L) {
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
            startOdometer = session.startOdometer,
            startOdometerUnit = session.distanceUnit,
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
        private const val DUPLICATE_DISCONNECT_DEBOUNCE_MS = 6_000L
        private const val MAX_STALE_LOCATION_MS = 10 * 60 * 1000L
        private const val MAX_CACHED_STATUS_AGE_MS = 18 * 60 * 60 * 1000L
        private const val FINE_ACCURACY_EARLY_FINISH_METERS = 25f

        @Volatile
        private var lastConnectSignalMs: Long = 0L

        @Volatile
        private var lastHandledDisconnectMs: Long = 0L

        private val receiverMutex = Mutex()
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val locationExecutor = Executors.newCachedThreadPool()

        /**
         * Races all enabled location providers in parallel under a single timeout budget,
         * only finishing early on a fine fix (<= 25m) so coarse Network fixes never cancel GPS/Fused.
         */
        @SuppressLint("MissingPermission")
        suspend fun captureBestOfflineLocation(context: Context, timeoutMs: Long = 6_000L): Location? {
            if (!BluetoothParkingHelper.hasAnyLocationPermission(context)) return null
            val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val providers = buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        locationManager.allProviders.contains(LocationManager.FUSED_PROVIDER) &&
                        runCatching { locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(true)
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

                if (providers.isNotEmpty()) {
                    val done = CompletableDeferred<Location?>()
                    val bestCandidate = AtomicReference<Location?>(null)
                    val remaining = AtomicInteger(providers.size)
                    val signals = providers.map { CancellationSignal() }

                    fun consider(loc: Location?) {
                        if (loc != null) {
                            bestCandidate.updateAndGet { current ->
                                if (current == null || isBetterFix(loc, current)) loc else current
                            }
                            val isFine = loc.hasAccuracy() && loc.accuracy <= FINE_ACCURACY_EARLY_FINISH_METERS
                            if (isFine) {
                                done.complete(bestCandidate.get())
                                return
                            }
                        }
                        if (remaining.decrementAndGet() == 0) {
                            done.complete(bestCandidate.get())
                        }
                    }

                    providers.forEachIndexed { idx, provider ->
                        runCatching {
                            locationManager.getCurrentLocation(
                                provider,
                                signals[idx],
                                locationExecutor,
                            ) { loc -> consider(loc) }
                        }.onFailure {
                            consider(null)
                        }
                    }

                    val fresh = withTimeoutOrNull(timeoutMs) { done.await() } ?: bestCandidate.get()
                    signals.forEach { runCatching { it.cancel() } }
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

        private fun isBetterFix(candidate: Location, current: Location): Boolean {
            val candAcc = if (candidate.hasAccuracy()) candidate.accuracy else 150f
            val currAcc = if (current.hasAccuracy()) current.accuracy else 150f
            return candAcc < currAcc
        }
    }
}
