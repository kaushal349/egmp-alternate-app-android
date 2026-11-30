package com.bluewink.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.ClimateSettings
import com.bluewink.android.model.SeatClimateOption
import com.bluewink.android.model.TempUnit
import com.bluewink.android.viewmodel.CarUiState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val SEAT_LEVELS = listOf(
    "Off" to 0,
    "Low" to 6,
    "High" to 8,
)

@Composable
fun CommandsScreen(
    state: CarUiState,
    onOpenSettings: () -> Unit,
    onLock: () -> Unit,
    onUnlock: () -> Unit,
    onStartCharge: () -> Unit,
    onStopCharge: () -> Unit,
    onUpdateClimate: (ClimateSettings) -> Unit,
    onStartClimate: (ClimateRequest) -> Unit,
    onStopClimate: () -> Unit,
    onSetChargeLimit: (ChargeLimit) -> Unit,
    onFlashLights: () -> Unit = {},
    onHornAndLights: () -> Unit = {},
    onClearFeedback: () -> Unit = {},
) {
    if (!state.isConnected) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    imageVector = Icons.Rounded.DirectionsCar,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.outlineVariant,
                )
                Text("Not Connected", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Connect your vehicle in Settings to send remote commands.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onOpenSettings) {
                    Text("Open Settings")
                }
            }
        }
        return
    }

    val isBusy = state.activeCommand != null
    val climate = state.climateSettings
    val tempUnit = state.config.tempUnit
    val minTemp = if (tempUnit == TempUnit.F) 62.0 else 17.0
    val maxTemp = if (tempUnit == TempUnit.F) 82.0 else 27.0
    val tempStep = if (tempUnit == TempUnit.F) 1.0 else 0.5
    val supportsSeats = true

    // Sync sliders with live car charge limits whenever status updates
    var acLimit by remember { mutableFloatStateOf((state.status?.chargeLimit?.acPercent ?: 80).toFloat()) }
    var dcLimit by remember { mutableFloatStateOf((state.status?.chargeLimit?.dcPercent ?: 80).toFloat()) }
    LaunchedEffect(state.status?.chargeLimit?.acPercent, state.status?.chargeLimit?.dcPercent) {
        state.status?.chargeLimit?.let { limit ->
            if (limit.acPercent in 50..100) acLimit = limit.acPercent.toFloat()
            if (limit.dcPercent in 50..100) dcLimit = limit.dcPercent.toFloat()
        }
    }

    LaunchedEffect(state.commandFeedback) {
        if (state.commandFeedback != null && !state.commandFeedback.isError) {
            delay(4000)
            onClearFeedback()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Active command or feedback banner
        if (state.activeCommand != null) {
            StatusBanner(
                text = "Sending ${state.activeCommand}…",
                isProgress = true,
                isError = false,
            )
        } else if (state.commandFeedback != null) {
            StatusBanner(
                text = state.commandFeedback.message,
                isProgress = false,
                isError = state.commandFeedback.isError,
            )
        }

        state.commandError?.let { err ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text(err, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // Doors
        SectionHeader("DOORS")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onLock,
                enabled = !isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                CommandButtonContent(Icons.Rounded.Lock, "Lock", state.activeCommand == "Lock")
            }
            OutlinedButton(
                onClick = onUnlock,
                enabled = !isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                CommandButtonContent(Icons.Rounded.LockOpen, "Unlock", state.activeCommand == "Unlock")
            }
        }

        // Find Vehicle (Hazard Lights / Horn & Lights)
        SectionHeader("FIND VEHICLE")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(
                onClick = onFlashLights,
                enabled = !isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                CommandButtonContent(Icons.Rounded.Highlight, "Flash Lights", state.activeCommand == "Flash Lights")
            }
            OutlinedButton(
                onClick = onHornAndLights,
                enabled = !isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                CommandButtonContent(
                    Icons.Rounded.NotificationsActive,
                    "Horn & Lights",
                    state.activeCommand == "Horn & Lights",
                )
            }
        }

        // Charging
        SectionHeader("CHARGING")
        val isCharging = state.status?.isCharging == true
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(
                onClick = onStartCharge,
                enabled = !isBusy && !isCharging,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                CommandButtonContent(
                    Icons.Rounded.EvStation,
                    if (isCharging) "Charging" else "Start Charge",
                    state.activeCommand == "Start Charge",
                )
            }
            OutlinedButton(
                onClick = onStopCharge,
                enabled = !isBusy && isCharging,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                CommandButtonContent(
                    Icons.Rounded.PowerOff,
                    if (!isCharging) "Not Charging" else "Stop Charge",
                    state.activeCommand == "Stop Charge",
                )
            }
        }

        // Climate card
        SectionHeader("CLIMATE")
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Presets
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(
                        onClick = {
                            onUpdateClimate(
                                ClimateSettings(
                                    temp = if (tempUnit == TempUnit.F) 66.0 else 19.0,
                                    tempUnit = tempUnit,
                                    defog = false,
                                    driverSeat = 0,
                                    passengerSeat = 0,
                                    steering = false,
                                ),
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.AcUnit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Cool")
                    }
                    FilledTonalButton(
                        onClick = {
                            onUpdateClimate(
                                ClimateSettings(
                                    temp = if (tempUnit == TempUnit.F) 71.0 else 21.5,
                                    tempUnit = tempUnit,
                                    defog = true,
                                    driverSeat = 8,
                                    passengerSeat = 8,
                                    steering = true,
                                ),
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.LocalFireDepartment, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Warm")
                    }
                }

                // Temperature stepper
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedIconButton(
                        onClick = {
                            val next = ((climate.temp - tempStep) * 10.0).roundToInt() / 10.0
                            if (next >= minTemp) onUpdateClimate(climate.copy(temp = next))
                        },
                        enabled = !isBusy && climate.temp > minTemp,
                    ) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease temperature")
                    }
                    val tempDisplay = if (tempUnit == TempUnit.F || climate.temp % 1.0 == 0.0) {
                        "${climate.temp.toInt()}${tempUnit.symbol}"
                    } else {
                        "${climate.temp}${tempUnit.symbol}"
                    }
                    Text(
                        text = tempDisplay,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    OutlinedIconButton(
                        onClick = {
                            val next = ((climate.temp + tempStep) * 10.0).roundToInt() / 10.0
                            if (next <= maxTemp) onUpdateClimate(climate.copy(temp = next))
                        },
                        enabled = !isBusy && climate.temp < maxTemp,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase temperature")
                    }
                }

                // Defog toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Defog (Front & Rear)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Switch(
                        checked = climate.defog,
                        onCheckedChange = { onUpdateClimate(climate.copy(defog = it)) },
                        enabled = !isBusy,
                    )
                }

                if (supportsSeats) {
                    SeatSelector(
                        label = "Driver Seat",
                        selectedValue = climate.driverSeat,
                        enabled = !isBusy,
                        onSelect = { onUpdateClimate(climate.copy(driverSeat = it)) },
                    )
                    SeatSelector(
                        label = "Passenger Seat",
                        selectedValue = climate.passengerSeat,
                        enabled = !isBusy,
                        onSelect = { onUpdateClimate(climate.copy(passengerSeat = it)) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Steering Wheel Heat", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Switch(
                            checked = climate.steering,
                            onCheckedChange = { onUpdateClimate(climate.copy(steering = it)) },
                            enabled = !isBusy,
                        )
                    }
                }

                // Start / Stop Climate
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            val seatOpt = if (supportsSeats && (climate.driverSeat > 0 || climate.passengerSeat > 0)) {
                                SeatClimateOption(driver = climate.driverSeat, passenger = climate.passengerSeat)
                            } else {
                                null
                            }
                            onStartClimate(
                                ClimateRequest(
                                    temp = climate.temp,
                                    frontDefrost = climate.defog,
                                    rearDefrost = climate.defog,
                                    steering = climate.steering,
                                    durationMinutes = 10,
                                    seatClimateOption = seatOpt,
                                ),
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        CommandButtonContent(Icons.Rounded.PlayArrow, "Start", state.activeCommand == "Start Climate")
                    }
                    OutlinedButton(
                        onClick = onStopClimate,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        CommandButtonContent(Icons.Rounded.Stop, "Stop", state.activeCommand == "Stop Climate")
                    }
                }
            }
        }

        // Charge Limit card
        SectionHeader("CHARGE LIMIT")
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LimitSliderRow(label = "AC", value = acLimit, onValueChange = { acLimit = it })
                LimitSliderRow(label = "DC", value = dcLimit, onValueChange = { dcLimit = it })
                Button(
                    onClick = {
                        val acRounded = (acLimit / 10f).roundToInt() * 10
                        val dcRounded = (dcLimit / 10f).roundToInt() * 10
                        onSetChargeLimit(ChargeLimit(acPercent = acRounded, dcPercent = dcRounded))
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.activeCommand == "Set Charge Limit") {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text("Apply Charge Limits", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CommandButtonContent(icon: ImageVector, label: String, loading: Boolean) {
    if (loading) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
    } else {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    }
    Spacer(modifier = Modifier.width(6.dp))
    Text(label, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun StatusBanner(text: String, isProgress: Boolean, isError: Boolean) {
    val bg = when {
        isProgress -> MaterialTheme.colorScheme.secondaryContainer
        isError -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val fg = when {
        isProgress -> MaterialTheme.colorScheme.onSecondaryContainer
        isError -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isProgress) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
            } else {
                Icon(
                    imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(text = text, color = fg, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SeatSelector(
    label: String,
    selectedValue: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SEAT_LEVELS.forEach { (text, value) ->
                FilterChip(
                    selected = selectedValue == value,
                    onClick = { onSelect(value) },
                    enabled = enabled,
                    label = { Text(text) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun LimitSliderRow(label: String, value: Float, onValueChange: (Float) -> Unit) {
    val rounded = (value / 10f).roundToInt() * 10
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(28.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 50f..100f,
            steps = 4,
            modifier = Modifier.weight(1f),
        )
        Text("$rounded%", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(44.dp))
    }
}
