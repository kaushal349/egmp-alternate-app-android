package com.bluewink.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.AuthConfig
import com.bluewink.android.model.AuthMethod
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.Manufacturer
import com.bluewink.android.model.Region
import com.bluewink.android.model.TempUnit
import com.bluewink.android.model.getAuthMethod
import com.bluewink.android.ui.theme.themeSwatchColor
import com.bluewink.android.viewmodel.CarUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: CarUiState,
    onConnect: (AppConfig) -> Unit,
    onStartDemo: () -> Unit,
    onSelectCar: (String) -> Unit,
    onSwitchVehicle: () -> Unit,
    onUpdatePreferences: (TempUnit, DistanceUnit) -> Unit,
    onUpdateTheme: (AppTheme, DarkModePreference) -> Unit,
    onResetAll: () -> Unit,
) {
    var manufacturer by remember { mutableStateOf(state.config.manufacturer) }
    var region by remember { mutableStateOf(state.config.auth.region) }
    var username by remember { mutableStateOf(state.config.auth.username) }
    var password by remember { mutableStateOf(state.config.auth.password) }
    var pin by remember { mutableStateOf(state.config.auth.pin) }
    var refreshToken by remember { mutableStateOf(state.config.auth.refreshToken) }
    var vin by remember { mutableStateOf(state.config.vin.orEmpty()) }
    var tempUnit by remember { mutableStateOf(state.config.tempUnit) }
    var distanceUnit by remember { mutableStateOf(state.config.distanceUnit) }
    var appTheme by remember { mutableStateOf(state.config.theme) }
    var darkMode by remember { mutableStateOf(state.config.darkMode) }

    var showPassword by remember { mutableStateOf(false) }
    var showPin by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    LaunchedEffect(state.config.auth, state.config.manufacturer, state.config.vin) {
        manufacturer = state.config.manufacturer
        region = state.config.auth.region
        username = state.config.auth.username
        password = state.config.auth.password
        pin = state.config.auth.pin
        refreshToken = state.config.auth.refreshToken
        vin = state.config.vin.orEmpty()
    }

    LaunchedEffect(state.config.tempUnit, state.config.distanceUnit, state.config.theme, state.config.darkMode) {
        tempUnit = state.config.tempUnit
        distanceUnit = state.config.distanceUnit
        appTheme = state.config.theme
        darkMode = state.config.darkMode
    }

    val authMethod = getAuthMethod(manufacturer, region)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Connected car banner
        if (state.isConnected && state.car != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DirectionsCar,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Column {
                        Text(
                            text = state.car.nickName.ifBlank { state.car.modelName },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = "${state.car.modelYear} ${state.car.modelName} — ${state.car.vin}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }

        // Multi-vehicle picker
        if (state.carOptions.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("SELECT VEHICLE", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    state.carOptions.forEach { option ->
                        FilledTonalButton(
                            onClick = { onSelectCar(option.vin) },
                            enabled = !state.isLoading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(option.nickName.ifBlank { "${option.modelYear} ${option.modelName}" }, fontWeight = FontWeight.SemiBold)
                                Text(option.vin, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        // Connection card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("CONNECTION", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

                Text("Manufacturer", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Manufacturer.entries.forEach { m ->
                        FilterChip(
                            selected = manufacturer == m,
                            onClick = {
                                manufacturer = m
                                validationError = null
                            },
                            label = { Text(m.label) },
                        )
                    }
                }

                Text("Region", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Region.entries.forEach { r ->
                        FilterChip(
                            selected = region == r,
                            onClick = {
                                region = r
                                validationError = null
                                if (r == Region.USA && !state.isConnected) {
                                    tempUnit = TempUnit.F
                                    distanceUnit = DistanceUnit.MI
                                }
                            },
                            label = { Text(r.label) },
                        )
                    }
                }

                if (authMethod == AuthMethod.REFRESH_TOKEN) {
                    OutlinedTextField(
                        value = refreshToken,
                        onValueChange = {
                            refreshToken = it
                            validationError = null
                        },
                        label = { Text("Refresh Token (or DEMO)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    )
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = {
                            username = it
                            validationError = null
                        },
                        label = { Text("Username / Email") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            validationError = null
                        },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle password visibility",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("Vehicle PIN") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPin = !showPin }) {
                            Icon(
                                imageVector = if (showPin) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle PIN visibility",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = vin,
                    onValueChange = { vin = it.uppercase() },
                    label = { Text("VIN (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                val displayError = validationError ?: state.error
                if (displayError != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(displayError, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Button(
                    onClick = {
                        val trimmedUser = username.trim()
                        val trimmedRefresh = refreshToken.trim()
                        if (authMethod == AuthMethod.REFRESH_TOKEN && trimmedRefresh.isEmpty()) {
                            validationError = "Please enter your refresh token (or tap Try Demo Mode)."
                            return@Button
                        }
                        if (authMethod == AuthMethod.CREDENTIALS && (trimmedUser.isEmpty() || password.isEmpty())) {
                            validationError = "Please enter your username/email and password."
                            return@Button
                        }
                        validationError = null
                        onConnect(
                            AppConfig(
                                manufacturer = manufacturer,
                                auth = AuthConfig(
                                    username = trimmedUser,
                                    password = password,
                                    pin = pin.trim(),
                                    region = region,
                                    refreshToken = trimmedRefresh,
                                ),
                                tempUnit = tempUnit,
                                distanceUnit = distanceUnit,
                                vin = vin.trim().ifBlank { null },
                                isDemo = trimmedRefresh.equals("DEMO", ignoreCase = true),
                                theme = appTheme,
                                darkMode = darkMode,
                            ),
                        )
                    },
                    enabled = !state.isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text(if (state.isConnected) "Reconnect" else "Connect", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (!state.isConnected) {
                    OutlinedButton(
                        onClick = onStartDemo,
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Try Demo Mode (No Account Needed)")
                    }
                }
            }
        }

        // Appearance / Themes card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("APPEARANCE", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

                Text("Theme", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AppTheme.entries.forEach { option ->
                        FilterChip(
                            selected = appTheme == option,
                            onClick = {
                                appTheme = option
                                onUpdateTheme(option, darkMode)
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(themeSwatchColor(option)),
                                )
                            },
                            label = { Text(option.label) },
                        )
                    }
                }

                Text("Mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DarkModePreference.entries.forEach { mode ->
                        FilterChip(
                            selected = darkMode == mode,
                            onClick = {
                                darkMode = mode
                                onUpdateTheme(appTheme, mode)
                            },
                            label = { Text(mode.label) },
                        )
                    }
                }
            }
        }

        // Units / Preferences card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("UNITS", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

                Text("Temperature", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TempUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = tempUnit == unit,
                            onClick = {
                                tempUnit = unit
                                onUpdatePreferences(unit, distanceUnit)
                            },
                            label = { Text(if (unit == TempUnit.C) "Celsius (°C)" else "Fahrenheit (°F)") },
                        )
                    }
                }

                Text("Distance", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DistanceUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = distanceUnit == unit,
                            onClick = {
                                distanceUnit = unit
                                onUpdatePreferences(tempUnit, unit)
                            },
                            label = { Text(if (unit == DistanceUnit.KM) "Kilometers (km)" else "Miles (mi)") },
                        )
                    }
                }
            }
        }

        // Account actions
        if (state.isConnected) {
            FilledTonalButton(
                onClick = onSwitchVehicle,
                enabled = !state.isLoading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Switch Vehicle")
            }
        }

        OutlinedButton(
            onClick = { confirmReset = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = if (state.isConnected) Icons.Rounded.LinkOff else Icons.Rounded.DeleteOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (state.isConnected) "Disconnect & Clear Credentials" else "Reset All Data",
                color = MaterialTheme.colorScheme.error,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Disconnect & Clear Data") },
            text = { Text("This removes your encrypted credentials, cached tokens, and saved preferences from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        onResetAll()
                    },
                ) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
