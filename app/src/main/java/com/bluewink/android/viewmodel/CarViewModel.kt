package com.bluewink.android.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bluewink.android.api.BluelinkClient
import com.bluewink.android.api.BluelinkFactory
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.BluelinkCar
import com.bluewink.android.model.BluelinkStatus
import com.bluewink.android.model.CarOption
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.ClimateSettings
import com.bluewink.android.model.CommandResult
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.TempUnit
import com.bluewink.android.storage.AndroidEncryptedStore
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.utils.ErrorMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val activeCommand: String? = null,
    val commandFeedback: CommandFeedback? = null,
    val error: String? = null,
    val commandError: String? = null,
)

data class CommandFeedback(
    val message: String,
    val isError: Boolean,
)

class CarViewModel(application: Application) : AndroidViewModel(application) {
    private val storage = BluewinkStorage(AndroidEncryptedStore(application))
    private var client: BluelinkClient? = null

    private val _uiState = MutableStateFlow(CarUiState())
    val uiState: StateFlow<CarUiState> = _uiState.asStateFlow()

    init {
        val savedConfig = storage.loadConfig() ?: AppConfig()
        val savedClimate = resolveClimateSettings(storage.loadClimateSettings(), savedConfig.tempUnit)
        _uiState.update {
            it.copy(config = savedConfig, climateSettings = savedClimate)
        }
        if (savedConfig.isDemo || savedConfig.auth.username.isNotBlank() || savedConfig.auth.refreshToken.isNotBlank()) {
            connect(savedConfig, forceFreshLogin = false)
        }
    }

    fun connect(config: AppConfig, forceFreshLogin: Boolean = true) {
        viewModelScope.launch {
            storage.saveConfig(config)
            val syncedClimate = resolveClimateSettings(_uiState.value.climateSettings, config.tempUnit)
            _uiState.update {
                it.copy(
                    config = config,
                    climateSettings = syncedClimate,
                    isLoading = true,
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

                // When restoring a cached session on app startup, immediately fetch latest server status in background
                if (!forceFreshLogin && !newClient.isDemo) {
                    refreshStatus(forceWake = false, includeLocation = false)
                }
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

    fun refreshStatus(forceWake: Boolean = false, includeLocation: Boolean = false) {
        val activeClient = client ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = !forceWake,
                    isLoading = forceWake,
                    error = null,
                )
            }
            try {
                val snapshot = activeClient.getStatus(
                    forceUpdate = forceWake,
                    noCache = true,
                    includeLocation = includeLocation,
                )
                _uiState.update {
                    it.copy(
                        car = snapshot.car,
                        status = snapshot.status,
                        isRefreshing = false,
                        isLoading = false,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        isLoading = false,
                        error = ErrorMessages.friendly(e),
                    )
                }
            }
        }
    }

    fun updatePreferences(tempUnit: TempUnit, distanceUnit: DistanceUnit) {
        val updatedConfig = _uiState.value.config.copy(tempUnit = tempUnit, distanceUnit = distanceUnit)
        storage.saveConfig(updatedConfig)
        val syncedClimate = resolveClimateSettings(_uiState.value.climateSettings, tempUnit)
        storage.saveClimateSettings(syncedClimate)
        _uiState.update { it.copy(config = updatedConfig, climateSettings = syncedClimate) }

        val activeClient = client ?: return
        activeClient.updateConfig(updatedConfig)
        // Re-fetch cached server status WITHOUT waking the vehicle to re-convert distance units
        viewModelScope.launch {
            try {
                val snapshot = activeClient.getStatus(forceUpdate = false, noCache = true)
                _uiState.update { it.copy(car = snapshot.car, status = snapshot.status) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = ErrorMessages.friendly(e)) }
            }
        }
    }

    fun updateTheme(theme: AppTheme, darkMode: DarkModePreference) {
        val updatedConfig = _uiState.value.config.copy(theme = theme, darkMode = darkMode)
        storage.saveConfig(updatedConfig)
        client?.updateConfig(updatedConfig)
        _uiState.update { it.copy(config = updatedConfig) }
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
        storage.clearAll()
        client = null
        val fresh = AppConfig()
        _uiState.value = CarUiState(
            config = fresh,
            climateSettings = resolveClimateSettings(null, fresh.tempUnit),
        )
    }

    fun clearCommandFeedback() {
        _uiState.update { it.copy(commandFeedback = null, commandError = null) }
    }

    private fun runCommand(name: String, block: suspend (BluelinkClient) -> CommandResult) {
        val activeClient = client ?: return
        if (_uiState.value.activeCommand != null) return
        viewModelScope.launch {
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
}
