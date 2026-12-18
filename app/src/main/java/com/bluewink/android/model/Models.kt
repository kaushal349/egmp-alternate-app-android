package com.bluewink.android.model

import kotlinx.serialization.Serializable

@Serializable
enum class Region(val label: String) {
    USA("USA"),
    CANADA("Canada"),
    EUROPE("Europe"),
    INDIA("India"),
    AUSTRALIA("Australia"),
}

@Serializable
enum class Manufacturer(val label: String) {
    HYUNDAI("Hyundai"),
    KIA("Kia"),
    GENESIS("Genesis"),
}

@Serializable
enum class TempUnit(val symbol: String) {
    C("°C"),
    F("°F"),
}

@Serializable
enum class DistanceUnit(val label: String) {
    KM("km"),
    MI("mi"),
}

@Serializable
enum class AppTheme(val label: String) {
    OCEAN("Ocean Blue"),
    EMERALD("Cyber Emerald"),
    MIDNIGHT_OLED("Midnight OLED"),
    SUNSET("Sunset Copper"),
    IONIQ_N("IONIQ N Track"),
    SHOOTING_STAR("Shooting Star"),
    DIGITAL_TEAL("Digital Teal"),
    AMETHYST("Royal Amethyst"),
}

@Serializable
enum class DarkModePreference(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class AuthMethod {
    CREDENTIALS,
    REFRESH_TOKEN,
    WEBVIEW,
}

fun getAuthMethod(manufacturer: Manufacturer, region: Region): AuthMethod {
    if (region == Region.EUROPE) {
        return if (manufacturer == Manufacturer.HYUNDAI) AuthMethod.REFRESH_TOKEN else AuthMethod.WEBVIEW
    }
    return AuthMethod.CREDENTIALS
}

@Serializable
data class AuthConfig(
    val username: String = "",
    val password: String = "",
    val pin: String = "",
    val region: Region = Region.USA,
    val refreshToken: String = "",
)

@Serializable
data class AppConfig(
    val manufacturer: Manufacturer = Manufacturer.HYUNDAI,
    val auth: AuthConfig = AuthConfig(),
    val tempUnit: TempUnit = TempUnit.F,
    val distanceUnit: DistanceUnit = DistanceUnit.MI,
    val vin: String? = null,
    val licensePlate: String = "",
    val isDemo: Boolean = false,
    val theme: AppTheme = AppTheme.OCEAN,
    val darkMode: DarkModePreference = DarkModePreference.SYSTEM,
)

@Serializable
data class BluelinkTokens(
    val accessToken: String,
    val refreshToken: String = "",
    val expiryEpochSec: Long,
    val authId: String? = null,
)

@Serializable
data class BluelinkCar(
    val id: String,
    val vin: String,
    val nickName: String,
    val modelName: String,
    val modelYear: String,
    val odometer: Int = 0,
    val generation: String? = null,
)

@Serializable
data class CarOption(
    val vin: String,
    val nickName: String,
    val modelName: String,
    val modelYear: String,
)

@Serializable
data class ChargeLimit(
    val acPercent: Int,
    val dcPercent: Int,
)

@Serializable
data class VehicleLocation(
    val latitude: Double,
    val longitude: Double,
)

@Serializable
data class BluelinkStatus(
    val lastStatusCheckMs: Long,
    val lastRemoteStatusCheckMs: Long,
    val isCharging: Boolean,
    val isPluggedIn: Boolean,
    val chargingPowerKw: Double,
    val remainingChargeTimeMins: Int,
    val range: Int,
    val locked: Boolean,
    val climateOn: Boolean,
    val soc: Double,
    val twelveSoc: Int,
    val odometer: Int,
    val location: VehicleLocation? = null,
    val chargeLimit: ChargeLimit? = null,
    val hoodOpen: Boolean = false,
    val trunkOpen: Boolean = false,
    val anyDoorOpen: Boolean = false,
    val tirePressureWarning: Boolean = false,
    val washerFluidLow: Boolean = false,
    val engineOn: Boolean = false,
)

@Serializable
data class SeatClimateOption(
    val driver: Int = 0,
    val passenger: Int = 0,
    val rearLeft: Int = 0,
    val rearRight: Int = 0,
) {
    val isActive: Boolean
        get() = driver > 0 || passenger > 0 || rearLeft > 0 || rearRight > 0
}

@Serializable
data class ClimateRequest(
    val temp: Double,
    val frontDefrost: Boolean = false,
    val rearDefrost: Boolean = false,
    val steering: Boolean = false,
    val durationMinutes: Int = 10,
    val seatClimateOption: SeatClimateOption? = null,
)

@Serializable
data class ClimateSettings(
    val temp: Double = 66.0,
    val tempUnit: TempUnit = TempUnit.F,
    val defog: Boolean = false,
    val driverSeat: Int = 0,
    val passengerSeat: Int = 0,
    val steering: Boolean = false,
)

@Serializable
data class CachedSession(
    val tokens: BluelinkTokens,
    val car: BluelinkCar,
    val status: BluelinkStatus,
)

data class VehicleSnapshot(
    val car: BluelinkCar,
    val status: BluelinkStatus,
)

data class CommandResult(
    val isSuccess: Boolean,
    val status: BluelinkStatus? = null,
)

@Serializable
enum class ParkingTriggerSource(val label: String) {
    BLUETOOTH_AUTO("Auto (Bluetooth)"),
    MANUAL("Manual Pin"),
    BLUELINK_GPS("Bluelink GPS"),
}

@Serializable
data class ParkedSpot(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val parkedAtMs: Long,
    val source: ParkingTriggerSource = ParkingTriggerSource.MANUAL,
    val deviceName: String? = null,
    val floorLevel: String = "",
    val note: String = "",
    val photoPath: String? = null,
    val timerEndAtMs: Long? = null,
)

@Serializable
data class ParkingSettings(
    val autoParkEnabled: Boolean = true,
    val autoClearOnReconnect: Boolean = true,
    val carBluetoothAddress: String? = null,
    val carBluetoothName: String? = null,
    val autoMatchVehicleName: Boolean = true,
    val notifyOnAutoPark: Boolean = true,
)

data class PairedBluetoothDevice(
    val name: String,
    val address: String,
)

@Serializable
data class TwelveVoltSample(
    val timestampMs: Long,
    val percent: Int,
    val isParked: Boolean = true,
)

@Serializable
data class ActiveDriveSession(
    val id: String,
    val startedAtMs: Long,
    val startOdometer: Int = 0,
    val startSoc: Double? = null,
    val startLatitude: Double? = null,
    val startLongitude: Double? = null,
    val distanceUnit: DistanceUnit = DistanceUnit.MI,
    val deviceName: String? = null,
    val trackedMeters: Double = 0.0,
    val lastTrackedLatitude: Double? = null,
    val lastTrackedLongitude: Double? = null,
    val gpsPointsCount: Int = 0,
    val physicsEnergyKwh: Double = 0.0,
    val elevationGainMeters: Double = 0.0,
    val elevationLossMeters: Double = 0.0,
    val lastAltitudeMeters: Double? = null,
    val lastSpeedMps: Float? = null,
    val climateOnAtStart: Boolean? = null,
)

@Serializable
data class TripRecord(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceMiles: Double,
    val startSoc: Double? = null,
    val endSoc: Double? = null,
    val startOdometer: Int = 0,
    val startOdometerUnit: DistanceUnit = DistanceUnit.MI,
    val energyUsedKwh: Double? = null,
    val efficiencyMiPerKwh: Double? = null,
    val estimatedCostUsd: Double? = null,
    val gasSavingsUsd: Double? = null,
    val deviceName: String? = null,
    val pendingBluelinkSync: Boolean = false,
    val startLatitude: Double? = null,
    val startLongitude: Double? = null,
    val endLatitude: Double? = null,
    val endLongitude: Double? = null,
    val distanceSource: String = "GPS",
    val gpsPointsCount: Int = 0,
    val physicsEnergyKwh: Double? = null,
    val efficiencySource: String? = null,
    val climateOnAtStart: Boolean? = null,
)

@Serializable
data class CloudSyncConfig(
    val driveFileUri: String = "",
    val driveFileName: String = "",
    val autoSyncEnabled: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val lastSyncStatus: String = "",
)

@Serializable
data class MaintenanceItem(
    val id: String,
    val title: String,
    val intervalMiles: Int,
    val lastCompletedOdometer: Int = 0,
    val lastCompletedAtMs: Long? = null,
    val notes: String = "",
)

@Serializable
enum class HvacClimateMode(val label: String) {
    AUTO("Auto (Weather)"),
    OFF("Off"),
    AC("A/C Cooling"),
    HEAT("Heating"),
}

@Serializable
data class WatchdogSettings(
    val lockWatchdogEnabled: Boolean = true,
    val chargeTargetAlertEnabled: Boolean = true,
    val chargeTargetPercent: Int = 80,
    val chargeFaultAlertEnabled: Boolean = true,
    val twelveVoltAlertEnabled: Boolean = true,
    val twelveVoltLowThreshold: Int = 70,
    val autoTripLogEnabled: Boolean = true,
    val electricityRatePerKwh: Double = 0.22,
    val gasPricePerGallon: Double = 4.50,
    val batteryCapacityKwh: Double = 77.4,
    val hvacMode: HvacClimateMode = HvacClimateMode.AUTO,
    val hvacFanSpeed: Int = 3,
)

@Serializable
data class ChargeAlertState(
    val lastWasCharging: Boolean = false,
    val lastSoc: Double = 0.0,
    val targetAlertSentForSession: Boolean = false,
    val faultAlertSentForSession: Boolean = false,
)
