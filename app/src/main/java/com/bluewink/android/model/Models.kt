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
