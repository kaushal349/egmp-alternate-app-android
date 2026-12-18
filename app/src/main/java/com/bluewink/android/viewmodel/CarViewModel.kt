package com.bluewink.android.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bluewink.android.api.ApiUtils
import com.bluewink.android.api.BluelinkClient
import com.bluewink.android.api.BluelinkFactory
import com.bluewink.android.insights.AbrpRouteEngine
import com.bluewink.android.insights.AbrpRoutePlan
import com.bluewink.android.insights.ChargerNetworkFilter
import com.bluewink.android.insights.ChargerSpeedTier
import com.bluewink.android.insights.CruisingSpeed
import com.bluewink.android.insights.DriveTripTrackerService
import com.bluewink.android.insights.EvInsightsCalculator
import com.bluewink.android.insights.PlaceSuggestion
import com.bluewink.android.insights.WatchdogScheduler
import com.bluewink.android.insights.WeatherCondition
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.BluelinkCar
import com.bluewink.android.model.BluelinkStatus
import com.bluewink.android.model.CarOption
import com.bluewink.android.model.ChargeAlertState
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.ClimateSettings
import com.bluewink.android.model.CloudSyncConfig
import com.bluewink.android.model.CommandResult
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.MaintenanceItem
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingSettings
import com.bluewink.android.model.ParkingTriggerSource
import com.bluewink.android.model.TempUnit
import com.bluewink.android.model.TripRecord
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import com.bluewink.android.parking.BluetoothParkingHelper
import com.bluewink.android.parking.BluetoothParkingReceiver
import com.bluewink.android.parking.ParkingEventBus
import com.bluewink.android.parking.ParkingNotificationHelper
import com.bluewink.android.parking.ParkingTimerScheduler
import com.bluewink.android.security.BluewinkBackupPayload
import com.bluewink.android.security.CredentialBackupCrypto
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.CloudDriveSyncManager
import com.bluewink.android.utils.ErrorMessages
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RoutePlannerUiState(
    val originQuery: String = CURRENT_GPS_LABEL,
    val selectedOrigin: PlaceSuggestion? = null,
    val destinationQuery: String = "",
    val selectedDestination: PlaceSuggestion? = null,
    val startSocOverride: Float? = null,
    val speed: CruisingSpeed = CruisingSpeed.HIGHWAY_70,
    val weather: WeatherCondition = WeatherCondition.MILD,
    val chargerTier: ChargerSpeedTier = ChargerSpeedTier.FAST_800V,
    val networkFilter: ChargerNetworkFilter = ChargerNetworkFilter.ANY_FAST,
    val arrivalBuffer: Int = 15,
    val chargeToPercent: Int = 80,
    val offlineTripMiles: Double = 280.0,
) {
    companion object {
        const val CURRENT_GPS_LABEL = "Current GPS Location"
    }
}

data class CarUiState(
    val config: AppConfig = AppConfig(),
    val car: BluelinkCar? = null,
    val status: BluelinkStatus? = null,
    val carOptions: List<CarOption> = emptyList(),
    val climateSettings: ClimateSettings = ClimateSettings(),
    val isConnected: Boolean = false,
    val isDemo: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isAutoWaking: Boolean = false,
    val activeCommand: String? = null,
    val commandFeedback: CommandFeedback? = null,
    val error: String? = null,
    val commandError: String? = null,
    val activeParkedSpot: ParkedSpot? = null,
    val parkingHistory: List<ParkedSpot> = emptyList(),
    val parkingSettings: ParkingSettings = ParkingSettings(),
    val isSavingParkingSpot: Boolean = false,
    val parkingMessage: String? = null,
    val watchdogSettings: WatchdogSettings = WatchdogSettings(),
    val twelveVoltHistory: List<TwelveVoltSample> = emptyList(),
    val tripHistory: List<TripRecord> = emptyList(),
    val maintenanceItems: List<MaintenanceItem> = emptyList(),
    val cloudSyncConfig: CloudSyncConfig = CloudSyncConfig(),
    val isSyncingCloud: Boolean = false,
    val cloudSyncFeedback: String? = null,
    val planner: RoutePlannerUiState = RoutePlannerUiState(),
    val routePlan: AbrpRoutePlan? = null,
    val isPlanningRoute: Boolean = false,
    val routePlanError: String? = null,
    val originSuggestions: List<PlaceSuggestion> = emptyList(),
    val destinationSuggestions: List<PlaceSuggestion> = emptyList(),
    val isLocatingOrigin: Boolean = false,
)

data class CommandFeedback(
    val message: String,
    val isError: Boolean,
)

class CarViewModel(application: Application) : AndroidViewModel(application) {
    private val storage = BluewinkStorage.getInstance(application)
    private var client: BluelinkClient? = null
    private var connectJob: Job? = null
    private var refreshJob: Job? = null
    private var autoWakeLoopJob: Job? = null
    private var commandJob: Job? = null
    private var originSearchJob: Job? = null
    private var destSearchJob: Job? = null
    private var locateOriginJob: Job? = null
    private var routePlanJob: Job? = null
    private var isAppInForeground: Boolean = false
    private var lastWakeTriggeredMs: Long = 0L

    private val _uiState = MutableStateFlow(CarUiState())
    val uiState: StateFlow<CarUiState> = _uiState.asStateFlow()

    init {
        val savedConfig = storage.loadConfig() ?: AppConfig()
        val savedClimate = resolveClimateSettings(storage.loadClimateSettings(), savedConfig.tempUnit)
        val savedSpot = storage.loadActiveParkedSpot()
        val savedHistory = storage.loadParkingHistory()
        val savedParkingSettings = storage.loadParkingSettings()
        val savedWatchdogSettings = storage.loadWatchdogSettings()
        val saved12v = storage.loadTwelveVoltHistory()
        val savedTrips = storage.loadTripHistory()
        val savedMaintenance = storage.loadMaintenanceItems()
        val savedCloudSync = storage.loadCloudSyncConfig()
        _uiState.update {
            it.copy(
                config = savedConfig,
                climateSettings = savedClimate,
                activeParkedSpot = savedSpot,
                parkingHistory = savedHistory,
                parkingSettings = savedParkingSettings,
                watchdogSettings = savedWatchdogSettings,
                twelveVoltHistory = saved12v,
                tripHistory = savedTrips,
                maintenanceItems = savedMaintenance,
                cloudSyncConfig = savedCloudSync,
            )
        }
        viewModelScope.launch {
            ParkingEventBus.updates.collect {
                reloadParkingFromStorage()
            }
        }
        if (savedConfig.isDemo || savedConfig.auth.username.isNotBlank() || savedConfig.auth.refreshToken.isNotBlank()) {
            connect(savedConfig, forceFreshLogin = false)
        }
    }

    fun connect(config: AppConfig, forceFreshLogin: Boolean = true) {
        connectJob?.cancel()
        refreshJob?.cancel()
        autoWakeLoopJob?.cancel()
        autoWakeLoopJob = null
        commandJob?.cancel()
        connectJob = viewModelScope.launch {
            storage.saveConfig(config)
            val syncedClimate = resolveClimateSettings(_uiState.value.climateSettings, config.tempUnit)
            _uiState.update {
                it.copy(
                    config = config,
                    climateSettings = syncedClimate,
                    isLoading = true,
                    isRefreshing = false,
                    isAutoWaking = false,
                    activeCommand = null,
                    error = null,
                    carOptions = emptyList(),
                    car = if (forceFreshLogin) null else it.car,
                    status = if (forceFreshLogin) null else it.status,
                    isConnected = if (forceFreshLogin) false else it.isConnected,
                    isDemo = if (forceFreshLogin) false else it.isDemo,
                )
            }
            try {
                if (forceFreshLogin) {
                    storage.clearSession()
                }
                val newClient = BluelinkFactory.createAndInit(config, storage, refreshAuth = true)
                client = newClient

                if (newClient.loginFailed) {
                    client = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isConnected = false,
                            error = "Authentication failed. Please check your credentials.",
                        )
                    }
                    return@launch
                }

                if (newClient.carOptions.isNotEmpty()) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isConnected = false,
                            carOptions = newClient.carOptions,
                        )
                    }
                    return@launch
                }

                val snapshot = newClient.getCachedSnapshot()
                if (snapshot == null) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isConnected = false,
                            error = "No vehicle found on your account.",
                        )
                    }
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        car = snapshot.car,
                        status = snapshot.status,
                        isConnected = true,
                        isDemo = newClient.isDemo,
                        isLoading = false,
                        error = null,
                    )
                }
                recordStatusTelemetry(snapshot.status, isDemo = newClient.isDemo)

                // Immediately wake vehicle on app open and keep refreshing every 1 min while open
                if (!newClient.isDemo) {
                    if (!forceFreshLogin) {
                        refreshStatus(forceWake = true, includeLocation = true, silentAutoWake = true)
                    }
                    startAutoWakeLoopIfConnected()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                client = null
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isConnected = false,
                        error = ErrorMessages.friendly(e),
                    )
                }
            }
        }
    }

    fun startDemoMode() {
        val demoConfig = _uiState.value.config.copy(isDemo = true)
        connect(demoConfig, forceFreshLogin = true)
    }

    fun selectCar(vin: String) {
        val updated = _uiState.value.config.copy(vin = vin)
        connect(updated, forceFreshLogin = true)
    }

    fun switchVehicle() {
        val withoutVin = _uiState.value.config.copy(vin = null)
        connect(withoutVin, forceFreshLogin = true)
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (!inForeground) {
            autoWakeLoopJob?.cancel()
            autoWakeLoopJob = null
            return
        }
        startAutoWakeLoopIfConnected()
    }

    private fun startAutoWakeLoopIfConnected() {
        autoWakeLoopJob?.cancel()
        if (!isAppInForeground) return
        autoWakeLoopJob = viewModelScope.launch {
            while (true) {
                val s = _uiState.value
                if (s.isConnected && !s.isDemo && client != null) {
                    val now = System.currentTimeMillis()
                    val elapsed = now - lastWakeTriggeredMs
                    if (lastWakeTriggeredMs == 0L || elapsed >= AUTO_WAKE_MIN_GAP_MS) {
                        refreshStatus(forceWake = true, includeLocation = true, silentAutoWake = true)
                    }
                }
                delay(AUTO_WAKE_INTERVAL_MS)
            }
        }
    }

    fun refreshStatus(
        forceWake: Boolean = false,
        includeLocation: Boolean = false,
        fromPullToRefresh: Boolean = false,
        silentAutoWake: Boolean = false,
    ) {
        val activeClient = client ?: return
        val currentState = _uiState.value
        // Prevent overlapping cellular wakes (e.g. pulling down or auto-wake tick while a wake is already in flight)
        if (forceWake && (currentState.isLoading || currentState.isRefreshing || currentState.isAutoWaking)) {
            return
        }
        if (forceWake) {
            lastWakeTriggeredMs = System.currentTimeMillis()
        }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = fromPullToRefresh || (!forceWake && !silentAutoWake),
                    isLoading = forceWake && !fromPullToRefresh && !silentAutoWake,
                    isAutoWaking = silentAutoWake,
                    error = if (silentAutoWake) it.error else null,
                )
            }
            try {
                val snapshot = activeClient.getStatus(
                    forceUpdate = forceWake,
                    noCache = true,
                    includeLocation = includeLocation,
                )
                if (forceWake) {
                    lastWakeTriggeredMs = System.currentTimeMillis()
                }
                _uiState.update {
                    it.copy(
                        car = snapshot.car,
                        status = snapshot.status,
                        isRefreshing = false,
                        isLoading = false,
                        isAutoWaking = false,
                        error = null,
                    )
                }
                recordStatusTelemetry(snapshot.status, isDemo = activeClient.isDemo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        isLoading = false,
                        isAutoWaking = false,
                        error = ErrorMessages.friendly(e),
                    )
                }
            }
        }
    }

    fun updatePreferences(tempUnit: TempUnit, distanceUnit: DistanceUnit) {
        val previousDistanceUnit = _uiState.value.config.distanceUnit
        val updatedConfig = _uiState.value.config.copy(tempUnit = tempUnit, distanceUnit = distanceUnit)
        storage.saveConfig(updatedConfig)
        val syncedClimate = resolveClimateSettings(_uiState.value.climateSettings, tempUnit)
        storage.saveClimateSettings(syncedClimate)
        client?.updateConfig(updatedConfig)

        _uiState.update { state ->
            val convertedStatus = if (previousDistanceUnit != distanceUnit && state.status != null) {
                state.status.copy(
                    range = if (state.status.range > 0) {
                        ApiUtils.convertDistanceRounded(state.status.range.toDouble(), previousDistanceUnit, distanceUnit)
                    } else {
                        0
                    },
                    odometer = if (state.status.odometer > 0) {
                        ApiUtils.convertDistanceRounded(state.status.odometer.toDouble(), previousDistanceUnit, distanceUnit)
                    } else {
                        0
                    },
                )
            } else {
                state.status
            }
            state.copy(
                config = updatedConfig,
                climateSettings = syncedClimate,
                status = convertedStatus,
            )
        }
    }

    fun updateTheme(theme: AppTheme, darkMode: DarkModePreference) {
        val updatedConfig = _uiState.value.config.copy(theme = theme, darkMode = darkMode)
        storage.saveConfig(updatedConfig)
        client?.updateConfig(updatedConfig)
        _uiState.update { it.copy(config = updatedConfig) }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication())
    }

    fun updateLicensePlate(plate: String) {
        val cleaned = plate.uppercase().take(12)
        val updatedConfig = _uiState.value.config.copy(licensePlate = cleaned)
        storage.saveConfig(updatedConfig)
        client?.updateConfig(updatedConfig)
        _uiState.update { it.copy(config = updatedConfig) }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication())
    }

    fun buildEncryptedBackup(passphrase: String): Result<String> = runCatching {
        val payload = CloudDriveSyncManager.buildFullPayload(storage)
        CredentialBackupCrypto.encrypt(payload, passphrase)
    }

    fun restoreFromEncryptedBackup(
        encoded: String,
        passphrase: String,
        linkedDriveUri: Uri? = null,
    ): Result<Unit> = runCatching {
        val app = getApplication<Application>()
        val restored = CredentialBackupCrypto.decrypt(encoded, passphrase)
        CloudDriveSyncManager.restoreFullPayload(storage, restored)
        val syncedClimate = resolveClimateSettings(_uiState.value.climateSettings, restored.config.tempUnit)
        storage.saveClimateSettings(syncedClimate)

        // If restored directly from a Google Drive / SAF file, automatically re-link it for ongoing auto-sync!
        var updatedCloudSync = storage.loadCloudSyncConfig()
        if (linkedDriveUri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { app.contentResolver.takePersistableUriPermission(linkedDriveUri, flags) }
            val name = CloudDriveSyncManager.resolveDisplayName(app, linkedDriveUri)
            storage.saveCloudSyncPassphrase(passphrase)
            updatedCloudSync = CloudSyncConfig(
                driveFileUri = linkedDriveUri.toString(),
                driveFileName = name,
                autoSyncEnabled = true,
                lastSyncedAtMs = System.currentTimeMillis(),
                lastSyncStatus = "Restored (${restored.tripHistory.size} trips, ${restored.twelveVoltHistory.size} 12V pts)",
            )
            storage.saveCloudSyncConfig(updatedCloudSync)
        }

        val hasAccount = restored.config.isDemo ||
            restored.config.auth.username.isNotBlank() ||
            restored.config.auth.refreshToken.isNotBlank()
        if (!hasAccount) {
            connectJob?.cancel()
            refreshJob?.cancel()
            autoWakeLoopJob?.cancel()
            autoWakeLoopJob = null
            commandJob?.cancel()
            client = null
            storage.clearSession()
        }
        _uiState.update {
            it.copy(
                config = restored.config,
                climateSettings = syncedClimate,
                parkingSettings = restored.parkingSettings,
                watchdogSettings = restored.watchdogSettings,
                maintenanceItems = storage.loadMaintenanceItems(),
                tripHistory = storage.loadTripHistory(),
                twelveVoltHistory = storage.loadTwelveVoltHistory(),
                activeParkedSpot = storage.loadActiveParkedSpot(),
                parkingHistory = storage.loadParkingHistory(),
                cloudSyncConfig = updatedCloudSync,
                car = if (hasAccount) it.car else null,
                status = if (hasAccount) it.status else null,
                isConnected = if (hasAccount) it.isConnected else false,
                isDemo = if (hasAccount) it.isDemo else false,
                isLoading = if (hasAccount) it.isLoading else false,
                isRefreshing = if (hasAccount) it.isRefreshing else false,
                isAutoWaking = if (hasAccount) it.isAutoWaking else false,
                activeCommand = if (hasAccount) it.activeCommand else null,
            )
        }
        if (hasAccount) {
            connect(restored.config, forceFreshLogin = true)
        }
    }

    fun linkAndSyncGoogleDriveDb(uri: Uri, passphrase: String) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingCloud = true, cloudSyncFeedback = null) }
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { app.contentResolver.takePersistableUriPermission(uri, flags) }
            val displayName = CloudDriveSyncManager.resolveDisplayName(app, uri)
            val syncCfg = CloudSyncConfig(
                driveFileUri = uri.toString(),
                driveFileName = displayName,
                autoSyncEnabled = true,
                lastSyncedAtMs = 0L,
                lastSyncStatus = "Syncing…",
            )
            storage.saveCloudSyncPassphrase(passphrase)
            storage.saveCloudSyncConfig(syncCfg)
            _uiState.update { it.copy(cloudSyncConfig = syncCfg) }

            val result = CloudDriveSyncManager.syncToLinkedDriveFile(app)
            val refreshedCfg = storage.loadCloudSyncConfig()
            _uiState.update {
                it.copy(
                    isSyncingCloud = false,
                    cloudSyncConfig = refreshedCfg,
                    cloudSyncFeedback = if (result.isSuccess) {
                        "Database synced to $displayName! Auto-sync is now ON."
                    } else {
                        result.exceptionOrNull()?.message ?: "Could not sync to Google Drive."
                    },
                )
            }
        }
    }

    fun syncCloudDriveNow() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingCloud = true, cloudSyncFeedback = null) }
            val result = CloudDriveSyncManager.syncToLinkedDriveFile(app)
            val refreshedCfg = storage.loadCloudSyncConfig()
            _uiState.update {
                it.copy(
                    isSyncingCloud = false,
                    cloudSyncConfig = refreshedCfg,
                    cloudSyncFeedback = if (result.isSuccess) {
                        "Synced all trips, 12V stats, and settings to Google Drive!"
                    } else {
                        result.exceptionOrNull()?.message ?: "Sync failed — try re-linking your Drive DB file."
                    },
                )
            }
        }
    }

    fun setCloudAutoSyncEnabled(enabled: Boolean) {
        val updated = _uiState.value.cloudSyncConfig.copy(autoSyncEnabled = enabled)
        storage.saveCloudSyncConfig(updated)
        _uiState.update { it.copy(cloudSyncConfig = updated) }
        if (enabled) {
            CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication(), delaySeconds = 2L)
        } else {
            CloudDriveSyncManager.cancelPendingSync(getApplication())
        }
    }

    fun unlinkCloudDriveDb() {
        val app = getApplication<Application>()
        CloudDriveSyncManager.cancelPendingSync(app)
        storage.clearCloudSync()
        _uiState.update {
            it.copy(
                cloudSyncConfig = CloudSyncConfig(),
                cloudSyncFeedback = "Unlinked Google Drive database.",
            )
        }
    }

    fun updateClimateSettings(settings: ClimateSettings) {
        storage.saveClimateSettings(settings)
        _uiState.update { it.copy(climateSettings = settings) }
    }

    fun sendLock() = runCommand("Lock") { it.sendLock() }
    fun sendUnlock() = runCommand("Unlock") { it.sendUnlock() }
    fun sendStartCharge() = runCommand("Start Charge") { it.sendStartCharge() }
    fun sendStopCharge() = runCommand("Stop Charge") { it.sendStopCharge() }
    fun sendClimateOff() = runCommand("Stop Climate") { it.sendClimateOff() }
    fun sendSetChargeLimit(limit: ChargeLimit) = runCommand("Set Charge Limit") { it.sendSetChargeLimit(limit) }
    fun sendFlashLights() = runCommand("Flash Lights") { it.sendFlashLights() }
    fun sendHornAndLights() = runCommand("Horn & Lights") { it.sendHornAndLights() }

    fun sendClimateOn(request: ClimateRequest) {
        storage.saveClimateSettings(_uiState.value.climateSettings)
        runCommand("Start Climate") { it.sendClimateOn(request) }
    }

    fun disconnectAndReset() {
        connectJob?.cancel()
        refreshJob?.cancel()
        autoWakeLoopJob?.cancel()
        autoWakeLoopJob = null
        lastWakeTriggeredMs = 0L
        commandJob?.cancel()
        originSearchJob?.cancel()
        destSearchJob?.cancel()
        locateOriginJob?.cancel()
        routePlanJob?.cancel()
        val app = getApplication<Application>()
        DriveTripTrackerService.stopAndCollect(app, null)
        ParkingTimerScheduler.cancel(app)
        ParkingNotificationHelper.cancelParkedNotification(app)
        WatchdogScheduler.cancelDriveStartSync(app)
        WatchdogScheduler.cancelChargingMonitor(app)
        WatchdogScheduler.cancelPostParkCheck(app)
        CloudDriveSyncManager.cancelPendingSync(app)
        runCatching { File(app.filesDir, "parking_photos").deleteRecursively() }
        storage.clearAll()
        client = null
        val fresh = AppConfig()
        _uiState.value = CarUiState(
            config = fresh,
            climateSettings = resolveClimateSettings(null, fresh.tempUnit),
            maintenanceItems = storage.loadMaintenanceItems(),
        )
    }

    fun reloadParkingFromStorage() {
        val cachedStatus = storage.loadSession()?.status
        _uiState.update { current ->
            val fresherStatus = if (
                cachedStatus != null &&
                !current.isDemo &&
                (current.status == null || cachedStatus.lastStatusCheckMs > current.status.lastStatusCheckMs)
            ) {
                cachedStatus
            } else {
                current.status
            }
            current.copy(
                status = fresherStatus,
                activeParkedSpot = storage.loadActiveParkedSpot(),
                parkingHistory = storage.loadParkingHistory(),
                parkingSettings = storage.loadParkingSettings(),
                watchdogSettings = storage.loadWatchdogSettings(),
                twelveVoltHistory = storage.loadTwelveVoltHistory(),
                tripHistory = storage.loadTripHistory(),
                maintenanceItems = storage.loadMaintenanceItems(),
                cloudSyncConfig = storage.loadCloudSyncConfig(),
            )
        }
    }

    fun saveCurrentLocationAsParkedSpot() {
        val app = getApplication<Application>()
        if (!BluetoothParkingHelper.hasAnyLocationPermission(app)) {
            _uiState.update { it.copy(parkingMessage = "Location permission is needed to save your spot.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingParkingSpot = true, parkingMessage = null) }
            val location = BluetoothParkingReceiver.captureBestOfflineLocation(app, timeoutMs = 8_000L)
            if (location == null) {
                _uiState.update {
                    it.copy(
                        isSavingParkingSpot = false,
                        parkingMessage = "Couldn't get a GPS fix yet. Step near an opening or try again.",
                    )
                }
                return@launch
            }
            val previous = storage.loadActiveParkedSpot()
            val updatedHistory = if (previous != null) {
                storage.appendParkingHistory(previous)
            } else {
                storage.loadParkingHistory()
            }
            val carLabel = _uiState.value.car?.nickName?.ifBlank { _uiState.value.car?.modelName }
                ?: _uiState.value.parkingSettings.carBluetoothName
            val spot = ParkedSpot(
                id = UUID.randomUUID().toString(),
                latitude = location.latitude,
                longitude = location.longitude,
                altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                parkedAtMs = System.currentTimeMillis(),
                source = ParkingTriggerSource.MANUAL,
                deviceName = carLabel,
            )
            storage.saveActiveParkedSpot(spot)
            ParkingTimerScheduler.cancel(app)
            _uiState.update {
                it.copy(
                    activeParkedSpot = spot,
                    parkingHistory = updatedHistory,
                    isSavingParkingSpot = false,
                    parkingMessage = "Parking spot saved offline",
                )
            }
        }
    }

    fun saveBluelinkLocationAsParkedSpot() {
        val loc = _uiState.value.status?.location ?: return
        val app = getApplication<Application>()
        val previous = storage.loadActiveParkedSpot()
        val updatedHistory = if (previous != null) {
            storage.appendParkingHistory(previous)
        } else {
            storage.loadParkingHistory()
        }
        val carLabel = _uiState.value.car?.nickName?.ifBlank { _uiState.value.car?.modelName }
        val spot = ParkedSpot(
            id = UUID.randomUUID().toString(),
            latitude = loc.latitude,
            longitude = loc.longitude,
            parkedAtMs = System.currentTimeMillis(),
            source = ParkingTriggerSource.BLUELINK_GPS,
            deviceName = carLabel,
        )
        storage.saveActiveParkedSpot(spot)
        ParkingTimerScheduler.cancel(app)
        _uiState.update {
            it.copy(
                activeParkedSpot = spot,
                parkingHistory = updatedHistory,
                parkingMessage = "Saved using your car's Bluelink GPS",
            )
        }
    }

    fun updateParkedSpotDetails(floorLevel: String, note: String) {
        val current = _uiState.value.activeParkedSpot ?: return
        val updated = current.copy(
            floorLevel = floorLevel.trim(),
            note = note.trim(),
        )
        storage.saveActiveParkedSpot(updated)
        _uiState.update { it.copy(activeParkedSpot = updated, parkingMessage = "Spot details saved") }
    }

    fun attachParkingPhoto(photoPath: String?) {
        val current = _uiState.value.activeParkedSpot ?: return
        val oldPath = current.photoPath
        if (oldPath != null && oldPath != photoPath) {
            runCatching { File(oldPath).delete() }
        }
        val updated = current.copy(photoPath = photoPath)
        storage.saveActiveParkedSpot(updated)
        _uiState.update {
            it.copy(
                activeParkedSpot = updated,
                parkingMessage = if (photoPath != null) "Photo saved offline" else "Photo removed",
            )
        }
    }

    fun setParkingTimer(durationMinutes: Int?) {
        val current = _uiState.value.activeParkedSpot ?: return
        val app = getApplication<Application>()
        val endMs = durationMinutes?.let { System.currentTimeMillis() + it * 60_000L }
        if (endMs != null) {
            ParkingTimerScheduler.schedule(app, endMs)
        } else {
            ParkingTimerScheduler.cancel(app)
        }
        val updated = current.copy(timerEndAtMs = endMs)
        storage.saveActiveParkedSpot(updated)
        _uiState.update {
            it.copy(
                activeParkedSpot = updated,
                parkingMessage = if (durationMinutes != null) "Timer set for $durationMinutes min" else "Timer cleared",
            )
        }
    }

    fun markReturnedToCar() {
        val current = _uiState.value.activeParkedSpot ?: return
        val app = getApplication<Application>()
        val updatedHistory = storage.appendParkingHistory(current)
        storage.clearActiveParkedSpot()
        ParkingTimerScheduler.cancel(app)
        ParkingNotificationHelper.cancelParkedNotification(app)
        _uiState.update {
            it.copy(
                activeParkedSpot = null,
                parkingHistory = updatedHistory,
                parkingMessage = "Cleared — welcome back to your car!",
            )
        }
    }

    fun restoreSpotFromHistory(spot: ParkedSpot) {
        val app = getApplication<Application>()
        val current = _uiState.value.activeParkedSpot
        val historyWithoutTarget = storage.loadParkingHistory().filterNot { it.id == spot.id }
        val updatedHistory = if (current != null) {
            (listOf(current) + historyWithoutTarget).take(15)
        } else {
            historyWithoutTarget
        }
        ParkingTimerScheduler.cancel(app)
        val now = System.currentTimeMillis()
        val restoredEnd = spot.timerEndAtMs?.takeIf { it > now }
        val cleanSpot = spot.copy(timerEndAtMs = restoredEnd)
        if (restoredEnd != null) {
            ParkingTimerScheduler.schedule(app, restoredEnd)
        }
        storage.saveParkingHistory(updatedHistory)
        storage.saveActiveParkedSpot(cleanSpot)
        _uiState.update {
            it.copy(
                activeParkedSpot = cleanSpot,
                parkingHistory = updatedHistory,
                parkingMessage = "Navigating to saved spot",
            )
        }
    }

    fun clearParkingHistory() {
        storage.loadParkingHistory().forEach { spot ->
            spot.photoPath?.let { path -> runCatching { File(path).delete() } }
        }
        storage.clearParkingHistory()
        _uiState.update { it.copy(parkingHistory = emptyList()) }
    }

    fun updateParkingSettings(settings: ParkingSettings) {
        storage.saveParkingSettings(settings)
        _uiState.update { it.copy(parkingSettings = settings) }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication())
    }

    fun clearParkingMessage() {
        _uiState.update { it.copy(parkingMessage = null) }
    }

    fun updateWatchdogSettings(settings: WatchdogSettings) {
        val prevSettings = _uiState.value.watchdogSettings
        storage.saveWatchdogSettings(settings)
        _uiState.update { it.copy(watchdogSettings = settings) }
        val app = getApplication<Application>()
        if (settings.chargeTargetPercent > prevSettings.chargeTargetPercent) {
            val prevCharge = storage.loadChargeAlertState()
            storage.saveChargeAlertState(prevCharge.copy(targetAlertSentForSession = false))
        }
        if (!settings.chargeTargetAlertEnabled && !settings.chargeFaultAlertEnabled) {
            WatchdogScheduler.cancelChargingMonitor(app)
        } else if (_uiState.value.status?.isCharging == true && !_uiState.value.isDemo) {
            WatchdogScheduler.scheduleChargingMonitor(app, delayMinutes = 10L, fromSelf = false)
        }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(app)
    }

    fun markMaintenanceCompleted(itemId: String, odometerMiles: Int) {
        val now = System.currentTimeMillis()
        val updated = _uiState.value.maintenanceItems.map { item ->
            if (item.id == itemId) {
                item.copy(lastCompletedOdometer = odometerMiles.coerceAtLeast(0), lastCompletedAtMs = now)
            } else {
                item
            }
        }
        storage.saveMaintenanceItems(updated)
        _uiState.update { it.copy(maintenanceItems = updated) }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication())
    }

    fun addManualTrip(distanceMiles: Double, startSoc: Double?, endSoc: Double?) {
        val now = System.currentTimeMillis()
        val trip = EvInsightsCalculator.buildTripRecord(
            id = UUID.randomUUID().toString(),
            startedAtMs = now - 30 * 60_000L,
            endedAtMs = now,
            distanceMiles = distanceMiles,
            startSoc = startSoc,
            endSoc = endSoc,
            settings = _uiState.value.watchdogSettings,
            deviceName = _uiState.value.car?.nickName?.ifBlank { _uiState.value.car?.modelName } ?: "Manual Entry",
            pendingBluelinkSync = false,
            distanceSource = "Manual",
        )
        val updated = storage.upsertTripRecord(trip)
        _uiState.update { it.copy(tripHistory = updated) }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication())
    }

    fun clearTripHistory() {
        storage.clearTripHistory()
        _uiState.update { it.copy(tripHistory = emptyList()) }
        CloudDriveSyncManager.scheduleAutoSyncIfEnabled(getApplication())
    }

    private fun recordStatusTelemetry(status: BluelinkStatus, isDemo: Boolean) {
        if (status.twelveSoc in 1..100) {
            val updated12v = storage.appendTwelveVoltSample(
                TwelveVoltSample(
                    timestampMs = System.currentTimeMillis(),
                    percent = status.twelveSoc,
                    isParked = !status.engineOn,
                ),
            )
            _uiState.update { it.copy(twelveVoltHistory = updated12v) }
        }
        if (!isDemo) {
            val watchdog = _uiState.value.watchdogSettings
            val app = getApplication<Application>()
            val prevCharge = storage.loadChargeAlertState()
            if (!status.isPluggedIn && !status.isCharging) {
                if (prevCharge.lastWasCharging || prevCharge.targetAlertSentForSession || prevCharge.faultAlertSentForSession) {
                    storage.saveChargeAlertState(ChargeAlertState(lastSoc = status.soc))
                }
                WatchdogScheduler.cancelChargingMonitor(app)
            } else if (status.isCharging) {
                val isNewSession = status.soc < (prevCharge.lastSoc - 3.0) ||
                    (prevCharge.targetAlertSentForSession && status.soc < (watchdog.chargeTargetPercent - 5).toDouble())
                val nextTargetSent = if (isNewSession) false else prevCharge.targetAlertSentForSession
                storage.saveChargeAlertState(
                    prevCharge.copy(
                        lastWasCharging = true,
                        lastSoc = status.soc,
                        targetAlertSentForSession = nextTargetSent,
                        faultAlertSentForSession = if (isNewSession) false else prevCharge.faultAlertSentForSession,
                    ),
                )
                if (!nextTargetSent && (watchdog.chargeTargetAlertEnabled || watchdog.chargeFaultAlertEnabled)) {
                    WatchdogScheduler.scheduleChargingMonitor(app, delayMinutes = 10L, fromSelf = false)
                }
            }
        }
    }

    fun clearCommandFeedback() {
        _uiState.update { it.copy(commandFeedback = null, commandError = null) }
    }

    // ------------------------------------------------------------------------
    // ABRP-Style Free EV Route Planner (Hoisted State — Survives Tab Switches)
    // ------------------------------------------------------------------------

    fun updatePlannerOriginQuery(query: String) {
        locateOriginJob?.cancel()
        routePlanJob?.cancel()
        _uiState.update {
            it.copy(
                isLocatingOrigin = false,
                isPlanningRoute = false,
                planner = it.planner.copy(originQuery = query, selectedOrigin = null),
            )
        }
        searchOriginPlaces(query)
    }

    fun selectPlannerOrigin(place: PlaceSuggestion) {
        locateOriginJob?.cancel()
        originSearchJob?.cancel()
        routePlanJob?.cancel()
        val label = if (place.subtitle.isNotBlank()) "${place.displayName}, ${place.subtitle}" else place.displayName
        _uiState.update {
            it.copy(
                isLocatingOrigin = false,
                isPlanningRoute = false,
                originSuggestions = emptyList(),
                planner = it.planner.copy(originQuery = label, selectedOrigin = place),
            )
        }
    }

    fun updatePlannerDestinationQuery(query: String) {
        routePlanJob?.cancel()
        _uiState.update {
            it.copy(
                isPlanningRoute = false,
                planner = it.planner.copy(destinationQuery = query, selectedDestination = null),
            )
        }
        searchDestinationPlaces(query)
    }

    fun selectPlannerDestination(place: PlaceSuggestion) {
        destSearchJob?.cancel()
        routePlanJob?.cancel()
        val label = if (place.subtitle.isNotBlank()) "${place.displayName}, ${place.subtitle}" else place.displayName
        _uiState.update {
            it.copy(
                isPlanningRoute = false,
                destinationSuggestions = emptyList(),
                planner = it.planner.copy(destinationQuery = label, selectedDestination = place),
            )
        }
    }

    fun swapPlannerEndpoints() {
        locateOriginJob?.cancel()
        originSearchJob?.cancel()
        destSearchJob?.cancel()
        routePlanJob?.cancel()
        _uiState.update { state ->
            val p = state.planner
            state.copy(
                isLocatingOrigin = false,
                isPlanningRoute = false,
                originSuggestions = emptyList(),
                destinationSuggestions = emptyList(),
                planner = p.copy(
                    originQuery = p.destinationQuery,
                    selectedOrigin = p.selectedDestination,
                    destinationQuery = p.originQuery,
                    selectedDestination = p.selectedOrigin,
                ),
            )
        }
    }

    fun updatePlannerParams(
        startSocOverride: Float? = _uiState.value.planner.startSocOverride,
        speed: CruisingSpeed = _uiState.value.planner.speed,
        weather: WeatherCondition = _uiState.value.planner.weather,
        chargerTier: ChargerSpeedTier = _uiState.value.planner.chargerTier,
        networkFilter: ChargerNetworkFilter = _uiState.value.planner.networkFilter,
        arrivalBuffer: Int = _uiState.value.planner.arrivalBuffer,
        chargeToPercent: Int = _uiState.value.planner.chargeToPercent,
        offlineTripMiles: Double = _uiState.value.planner.offlineTripMiles,
    ) {
        _uiState.update { state ->
            state.copy(
                planner = state.planner.copy(
                    startSocOverride = startSocOverride,
                    speed = speed,
                    weather = weather,
                    chargerTier = chargerTier,
                    networkFilter = networkFilter,
                    arrivalBuffer = arrivalBuffer,
                    chargeToPercent = chargeToPercent,
                    offlineTripMiles = offlineTripMiles,
                ),
            )
        }
    }

    private fun searchOriginPlaces(query: String) {
        originSearchJob?.cancel()
        if (query.trim().length < 2 || query.equals(RoutePlannerUiState.CURRENT_GPS_LABEL, ignoreCase = true)) {
            _uiState.update { it.copy(originSuggestions = emptyList()) }
            return
        }
        originSearchJob = viewModelScope.launch {
            delay(280L)
            val bias = _uiState.value.status?.location
            val results = AbrpRouteEngine.searchPlaces(query, bias?.latitude, bias?.longitude)
            _uiState.update { it.copy(originSuggestions = results) }
        }
    }

    private fun searchDestinationPlaces(query: String) {
        destSearchJob?.cancel()
        if (query.trim().length < 2 || query.equals(RoutePlannerUiState.CURRENT_GPS_LABEL, ignoreCase = true)) {
            _uiState.update { it.copy(destinationSuggestions = emptyList()) }
            return
        }
        destSearchJob = viewModelScope.launch {
            delay(280L)
            val bias = _uiState.value.planner.selectedOrigin?.let { it.latitude to it.longitude }
                ?: _uiState.value.status?.location?.let { it.latitude to it.longitude }
            val results = AbrpRouteEngine.searchPlaces(query, bias?.first, bias?.second)
            _uiState.update { it.copy(destinationSuggestions = results) }
        }
    }

    fun clearOriginSuggestions() {
        originSearchJob?.cancel()
        _uiState.update { it.copy(originSuggestions = emptyList()) }
    }

    fun clearDestinationSuggestions() {
        destSearchJob?.cancel()
        _uiState.update { it.copy(destinationSuggestions = emptyList()) }
    }

    fun useCurrentLocationAsOrigin() {
        locateOriginJob?.cancel()
        originSearchJob?.cancel()
        locateOriginJob = viewModelScope.launch {
            _uiState.update { it.copy(isLocatingOrigin = true, routePlanError = null, originSuggestions = emptyList()) }
            val resolved = resolveCurrentLocationPlace()
            _uiState.update { state ->
                state.copy(
                    isLocatingOrigin = false,
                    planner = if (resolved != null) {
                        state.planner.copy(
                            originQuery = resolved.displayName,
                            selectedOrigin = resolved,
                        )
                    } else {
                        state.planner
                    },
                    routePlanError = if (resolved == null) {
                        "Couldn't read GPS yet — type a starting city or grant Location permission."
                    } else {
                        null
                    },
                )
            }
        }
    }

    private suspend fun resolveCurrentLocationPlace(): PlaceSuggestion? {
        val app = getApplication<Application>()
        val gps = if (BluetoothParkingHelper.hasAnyLocationPermission(app)) {
            BluetoothParkingReceiver.captureBestOfflineLocation(app, timeoutMs = 4_500L)
        } else {
            null
        }
        return when {
            gps != null -> PlaceSuggestion(
                displayName = RoutePlannerUiState.CURRENT_GPS_LABEL,
                subtitle = String.format(java.util.Locale.US, "%.4f, %.4f", gps.latitude, gps.longitude),
                latitude = gps.latitude,
                longitude = gps.longitude,
            )
            _uiState.value.status?.location != null -> {
                val carLoc = _uiState.value.status!!.location!!
                PlaceSuggestion(
                    displayName = "Car's Bluelink Location",
                    subtitle = String.format(java.util.Locale.US, "%.4f, %.4f", carLoc.latitude, carLoc.longitude),
                    latitude = carLoc.latitude,
                    longitude = carLoc.longitude,
                )
            }
            _uiState.value.activeParkedSpot != null -> {
                val spot = _uiState.value.activeParkedSpot!!
                PlaceSuggestion(
                    displayName = "Parked Car Location",
                    subtitle = String.format(java.util.Locale.US, "%.4f, %.4f", spot.latitude, spot.longitude),
                    latitude = spot.latitude,
                    longitude = spot.longitude,
                )
            }
            else -> null
        }
    }

    fun planAbrpRoute() {
        routePlanJob?.cancel()
        routePlanJob = viewModelScope.launch {
            val stateSnapshot = _uiState.value
            val p = stateSnapshot.planner
            val liveSoc = stateSnapshot.status?.soc?.takeIf { it > 0.0 }?.toDouble()
            val startSoc = p.startSocOverride?.toDouble() ?: liveSoc ?: 80.0

            _uiState.update {
                it.copy(
                    isPlanningRoute = true,
                    routePlanError = null,
                    originSuggestions = emptyList(),
                    destinationSuggestions = emptyList(),
                )
            }
            try {
                // Resolve Origin (selected -> GPS placeholder/blank -> geocode query)
                val origin = when {
                    p.selectedOrigin != null -> p.selectedOrigin
                    p.originQuery.isBlank() || p.originQuery.equals(RoutePlannerUiState.CURRENT_GPS_LABEL, ignoreCase = true) -> {
                        resolveCurrentLocationPlace()
                            ?: throw IllegalStateException("Enter a starting city or tap GPS to use your current location.")
                    }
                    else -> {
                        AbrpRouteEngine.searchPlaces(p.originQuery).firstOrNull()
                            ?: throw IllegalStateException("Could not find starting place \"${p.originQuery}\".")
                    }
                }

                // Resolve Destination (selected -> GPS placeholder after swap -> geocode query)
                val destination = when {
                    p.selectedDestination != null -> p.selectedDestination
                    p.destinationQuery.equals(RoutePlannerUiState.CURRENT_GPS_LABEL, ignoreCase = true) -> {
                        resolveCurrentLocationPlace()
                            ?: throw IllegalStateException("Couldn't read GPS for destination — type a destination city.")
                    }
                    p.destinationQuery.isNotBlank() -> {
                        AbrpRouteEngine.searchPlaces(p.destinationQuery, origin.latitude, origin.longitude).firstOrNull()
                            ?: throw IllegalStateException("Could not find destination \"${p.destinationQuery}\".")
                    }
                    else -> throw IllegalStateException("Enter a destination city or address.")
                }

                val plan = AbrpRouteEngine.planEvRoute(
                    origin = origin,
                    destination = destination,
                    startSocPercent = startSoc,
                    arrivalBufferPercent = p.arrivalBuffer,
                    chargeToPercent = p.chargeToPercent,
                    batteryCapacityKwh = stateSnapshot.watchdogSettings.batteryCapacityKwh,
                    speed = p.speed,
                    weather = p.weather,
                    preferredChargerTier = p.chargerTier,
                    networkFilter = p.networkFilter,
                )
                _uiState.update {
                    it.copy(
                        isPlanningRoute = false,
                        routePlan = plan,
                        routePlanError = null,
                        planner = it.planner.copy(
                            selectedOrigin = if (it.planner.originQuery == p.originQuery) origin else it.planner.selectedOrigin,
                            selectedDestination = if (it.planner.destinationQuery == p.destinationQuery) destination else it.planner.selectedDestination,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isPlanningRoute = false,
                        routePlanError = e.message ?: "Unable to plan EV route right now.",
                    )
                }
            }
        }
    }

    fun clearRoutePlan() {
        routePlanJob?.cancel()
        _uiState.update { it.copy(routePlan = null, routePlanError = null, isPlanningRoute = false) }
    }

    private fun runCommand(name: String, block: suspend (BluelinkClient) -> CommandResult) {
        val activeClient = client ?: return
        if (_uiState.value.activeCommand != null) return
        commandJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeCommand = name,
                    commandError = null,
                    commandFeedback = null,
                )
            }
            try {
                val result = block(activeClient)
                _uiState.update { state ->
                    state.copy(
                        activeCommand = null,
                        status = result.status ?: state.status,
                        commandFeedback = CommandFeedback(
                            message = if (result.isSuccess) "$name completed" else "$name timed out",
                            isError = !result.isSuccess,
                        ),
                    )
                }
                result.status?.let { recordStatusTelemetry(it, isDemo = activeClient.isDemo) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        activeCommand = null,
                        commandError = ErrorMessages.friendly(e),
                        commandFeedback = CommandFeedback(message = "$name failed", isError = true),
                    )
                }
            }
        }
    }

    private fun resolveClimateSettings(saved: ClimateSettings?, targetUnit: TempUnit): ClimateSettings {
        val range = if (targetUnit == TempUnit.F) 62.0..82.0 else 17.0..27.0
        if (saved != null && saved.tempUnit == targetUnit) {
            return saved.copy(temp = saved.temp.coerceIn(range))
        }
        return ClimateSettings(
            temp = if (targetUnit == TempUnit.F) 66.0 else 19.0,
            tempUnit = targetUnit,
            defog = saved?.defog ?: false,
            driverSeat = saved?.driverSeat ?: 0,
            passengerSeat = saved?.passengerSeat ?: 0,
            steering = saved?.steering ?: false,
        )
    }

    companion object {
        private const val AUTO_WAKE_INTERVAL_MS = 60_000L
        private const val AUTO_WAKE_MIN_GAP_MS = 15_000L
    }
}
