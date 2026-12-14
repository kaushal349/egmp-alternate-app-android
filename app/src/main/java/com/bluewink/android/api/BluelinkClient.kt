package com.bluewink.android.api

import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.CarOption
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.CommandResult
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.VehicleSnapshot
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

interface BluelinkClient {
    val isDemo: Boolean
    val loginFailed: Boolean
    val carOptions: List<CarOption>
    val config: AppConfig

    fun getCachedSnapshot(): VehicleSnapshot?
    fun updateConfig(newConfig: AppConfig)

    suspend fun init(refreshAuth: Boolean = true)
    suspend fun getStatus(forceUpdate: Boolean = false, noCache: Boolean = false, includeLocation: Boolean = false): VehicleSnapshot
    suspend fun sendLock(): CommandResult
    suspend fun sendUnlock(): CommandResult
    suspend fun sendStartCharge(): CommandResult
    suspend fun sendStopCharge(): CommandResult
    suspend fun sendClimateOn(request: ClimateRequest): CommandResult
    suspend fun sendClimateOff(): CommandResult
    suspend fun sendSetChargeLimit(limit: ChargeLimit): CommandResult
    suspend fun sendFlashLights(): CommandResult
    suspend fun sendHornAndLights(): CommandResult
}

object ApiUtils {
    fun convertDistance(value: Double, from: DistanceUnit, to: DistanceUnit): Int {
        if (from == to) return floor(value).toInt()
        return if (from == DistanceUnit.KM) {
            floor(value * 0.621371).toInt()
        } else {
            floor(value * 1.60934).toInt()
        }
    }

    fun convertDistanceRounded(value: Double, from: DistanceUnit, to: DistanceUnit): Int {
        if (from == to) return value.roundToInt()
        return if (from == DistanceUnit.KM) {
            (value * 0.621371).roundToInt()
        } else {
            (value * 1.60934).roundToInt()
        }
    }

    fun getHeatingValue(rearDefrost: Boolean, steering: Boolean): Int = when {
        rearDefrost && steering -> 4
        rearDefrost -> 2
        steering -> 3
        else -> 0
    }

    /** Short hour offset like "-8", "-10", "+5" for Hyundai USA `offset` header. */
    fun formatTimeZoneOffset(totalOffsetSeconds: Int = ZonedDateTime.now(ZoneId.systemDefault()).offset.totalSeconds): String {
        val sign = if (totalOffsetSeconds >= 0) "+" else "-"
        val hours = abs(totalOffsetSeconds) / 3600
        return "$sign$hours"
    }

    /** ISO-8601 full offset like "-10:00", "+05:30", "+00:00". */
    fun formatTimeZoneFull(totalOffsetSeconds: Int = ZonedDateTime.now(ZoneId.systemDefault()).offset.totalSeconds): String {
        val sign = if (totalOffsetSeconds >= 0) "+" else "-"
        val absSeconds = abs(totalOffsetSeconds)
        val hours = absSeconds / 3600
        val mins = (absSeconds % 3600) / 60
        return "%s%02d:%02d".format(sign, hours, mins)
    }
}
