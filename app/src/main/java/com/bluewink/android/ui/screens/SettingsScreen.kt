package com.bluewink.android.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.AuthConfig
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.Manufacturer
import com.bluewink.android.model.Region
import com.bluewink.android.model.TempUnit
import com.bluewink.android.storage.CloudDriveSyncManager
import com.bluewink.android.ui.theme.themeSwatchColor
import com.bluewink.android.viewmodel.CarUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
    onUpdateLicensePlate: (String) -> Unit = {},
    onLinkGoogleDriveDb: (Uri, String) -> Unit = { _, _ -> },
    onRestoreGoogleDriveDb: (Uri, String, String) -> Result<Unit> = { _, _, _ -> Result.failure(IllegalStateException()) },
    onSyncCloudDriveNow: () -> Unit = {},
    onSetCloudAutoSync: (Boolean) -> Unit = {},
    onUnlinkCloudDrive: () -> Unit = {},
    onResetAll: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf(state.config.auth.username) }
    var password by remember { mutableStateOf(state.config.auth.password) }
    var pin by remember { mutableStateOf(state.config.auth.pin) }
    var vin by remember { mutableStateOf(state.config.vin.orEmpty()) }
    var licensePlate by remember { mutableStateOf(state.config.licensePlate) }
    val tempUnit = state.config.tempUnit
    val distanceUnit = state.config.distanceUnit
    val appTheme = state.config.theme
    val darkMode = state.config.darkMode

    var showPassword by remember { mutableStateOf(false) }
    var showPin by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf<String?>(null) } // "link" or "restore"
    var backupPassphrase by remember { mutableStateOf("") }
    var pendingLinkPassphrase by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRestoreUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRestoreContent by rememberSaveable { mutableStateOf<String?>(null) }
    var backupFeedback by remember { mutableStateOf<String?>(null) }
    var isProcessingBackup by remember { mutableStateOf(false) }

    val createDriveDbLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val pass = pendingLinkPassphrase
        pendingLinkPassphrase = null
        if (uri == null || pass.isNullOrBlank()) return@rememberLauncherForActivityResult
        onLinkGoogleDriveDb(uri, pass)
    }

    val openDriveDbLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isProcessingBackup = true
            val rawResult = CloudDriveSyncManager.readFromUri(context, uri)
            isProcessingBackup = false
            rawResult.onSuccess { raw ->
                pendingRestoreUriString = uri.toString()
                pendingRestoreContent = raw
                backupPassphrase = ""
                backupMode = "restore"
            }.onFailure {
                backupFeedback = it.message ?: "Could not read selected Google Drive database file."
            }
        }
    }

    // Separate LaunchedEffects so editing License Plate NEVER wipes unsaved Email/Password/PIN/VIN
    LaunchedEffect(state.config.auth, state.config.vin) {
        username = state.config.auth.username
        password = state.config.auth.password
        pin = state.config.auth.pin
        vin = state.config.vin.orEmpty()
    }
    LaunchedEffect(state.config.licensePlate) {
        if (state.config.licensePlate != licensePlate) {
            licensePlate = state.config.licensePlate
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Connected car banner with License Plate + full copyable 17-digit VIN
        if (state.isConnected && state.car != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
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
                                    text = "${state.car.modelYear} ${state.car.modelName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                )
                            }
                        }
                        if (state.config.licensePlate.isNotBlank()) {
                            LicensePlateBadge(
                                plate = state.config.licensePlate,
                                compact = true,
                                onClick = { copyTextToClipboard(context, "License Plate", state.config.licensePlate) },
                            )
                        }
                    }

                    if (state.car.vin.isNotBlank()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { copyTextToClipboard(context, "VIN", state.car.vin) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.1f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = state.car.vin,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 0.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy VIN",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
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

        // Connection card (Hyundai USA)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("HYUNDAI USA (BLUELINK)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

                OutlinedTextField(
                    value = username,
                    onValueChange = {
                        username = it
                        validationError = null
                    },
                    label = { Text("Email") },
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

                OutlinedTextField(
                    value = pin,
                    onValueChange = {
                        pin = it
                        validationError = null
                    },
                    label = { Text("Bluelink PIN (optional)") },
                    supportingText = { Text("Optional — only needed if your account requires a PIN for status/location") },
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

                OutlinedTextField(
                    value = licensePlate,
                    onValueChange = {
                        val cleaned = it.uppercase().take(12)
                        licensePlate = cleaned
                        onUpdateLicensePlate(cleaned)
                    },
                    label = { Text("License Plate (saved locally)") },
                    supportingText = { Text("Shown on Status & Parking for quick copy at meters/kiosks") },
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
                        if (trimmedUser.isEmpty() || password.isEmpty()) {
                            validationError = "Please enter your MyHyundai email and password."
                            return@Button
                        }
                        validationError = null
                        onConnect(
                            AppConfig(
                                manufacturer = Manufacturer.HYUNDAI,
                                auth = AuthConfig(
                                    username = trimmedUser,
                                    password = password,
                                    pin = pin.trim(),
                                    region = Region.USA,
                                ),
                                tempUnit = tempUnit,
                                distanceUnit = distanceUnit,
                                vin = vin.trim().ifBlank { null },
                                licensePlate = licensePlate.trim().uppercase(),
                                isDemo = false,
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

        // Google Drive Encrypted Cloud Database Sync & Restore Card
        val cloudSync = state.cloudSyncConfig
        val isDriveLinked = cloudSync.driveFileUri.isNotBlank()
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isDriveLinked) Icons.Rounded.CloudDone else Icons.Rounded.CloudUpload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text("GOOGLE DRIVE DATABASE", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "Auto-save your encrypted login, trip history, mi/kWh stats, 12V health history, maintenance, and parking spots to a single Google Drive DB file — restore everything in 1 tap after any fresh install.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (isDriveLinked) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cloudSync.driveFileName.ifBlank { "bluewink_db.bwdb" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val syncedTime = if (cloudSync.lastSyncedAtMs > 0L) {
                                        runCatching {
                                            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                                                .withZone(ZoneId.systemDefault())
                                                .format(Instant.ofEpochMilli(cloudSync.lastSyncedAtMs))
                                        }.getOrDefault("")
                                    } else {
                                        ""
                                    }
                                    val statusText = listOfNotNull(
                                        cloudSync.lastSyncStatus.takeIf { it.isNotBlank() },
                                        syncedTime.takeIf { it.isNotBlank() },
                                    ).joinToString(" • ")
                                    if (statusText.isNotBlank()) {
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (state.isSyncingCloud) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Auto-sync after trips & updates",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                Switch(
                                    checked = cloudSync.autoSyncEnabled,
                                    onCheckedChange = onSetCloudAutoSync,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = onSyncCloudDriveNow,
                                    enabled = !state.isSyncingCloud,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Sync Now")
                                }
                                TextButton(onClick = onUnlinkCloudDrive) {
                                    Text("Unlink")
                                }
                            }
                        }
                    }
                }

                val displayCloudMsg = backupFeedback ?: state.cloudSyncFeedback
                displayCloudMsg?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            backupPassphrase = ""
                            backupFeedback = null
                            backupMode = "link"
                        },
                        enabled = !state.isSyncingCloud && !isProcessingBackup,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isDriveLinked) "New Drive DB" else "Save to Drive")
                    }
                    OutlinedButton(
                        onClick = {
                            backupFeedback = null
                            openDriveDbLauncher.launch(arrayOf("*/*"))
                        },
                        enabled = !state.isSyncingCloud && !isProcessingBackup,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Restore DB")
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

    if (backupMode != null) {
        val isLink = backupMode == "link"
        AlertDialog(
            onDismissRequest = {
                backupMode = null
                backupPassphrase = ""
                pendingRestoreContent = null
                pendingRestoreUriString = null
            },
            title = { Text(if (isLink) "Save Database to Google Drive" else "Restore Database from Google Drive") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isLink) {
                            "Choose a passphrase (4+ chars) to encrypt your full Bluewink database (login, trips, mi/kWh stats, 12V history, maintenance & parking). On the next screen, pick Google Drive to save & enable auto-sync."
                        } else {
                            "Enter your passphrase to restore all stats, trips, 12V history, login, and re-enable Google Drive auto-sync."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = backupPassphrase,
                        onValueChange = { backupPassphrase = it },
                        label = { Text("Passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = backupPassphrase.length >= 4 && !isProcessingBackup,
                    onClick = {
                        val pass = backupPassphrase
                        if (isLink) {
                            backupMode = null
                            backupPassphrase = ""
                            pendingLinkPassphrase = pass
                            createDriveDbLauncher.launch("bluewink_db.bwdb")
                        } else {
                            val raw = pendingRestoreContent.orEmpty()
                            val uri = pendingRestoreUriString?.let { Uri.parse(it) }
                            backupMode = null
                            backupPassphrase = ""
                            pendingRestoreContent = null
                            pendingRestoreUriString = null
                            scope.launch {
                                isProcessingBackup = true
                                val result = withContext(Dispatchers.Default) {
                                    if (uri != null) {
                                        onRestoreGoogleDriveDb(uri, raw, pass)
                                    } else {
                                        Result.failure(IllegalStateException("Missing file URI"))
                                    }
                                }
                                isProcessingBackup = false
                                result.onSuccess {
                                    backupFeedback = "Restored login, trips, 12V history & re-linked Google Drive auto-sync!"
                                }.onFailure {
                                    backupFeedback = "Wrong passphrase or invalid database file."
                                }
                            }
                        }
                    },
                ) {
                    Text(if (isLink) "Pick Google Drive" else "Restore All")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        backupMode = null
                        backupPassphrase = ""
                        pendingRestoreContent = null
                        pendingRestoreUriString = null
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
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
