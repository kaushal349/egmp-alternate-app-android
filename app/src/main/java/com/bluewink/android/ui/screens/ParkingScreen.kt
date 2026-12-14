package com.bluewink.android.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.PairedBluetoothDevice
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingSettings
import com.bluewink.android.parking.BluetoothParkingHelper
import com.bluewink.android.parking.LiveNavigationTelemetry
import com.bluewink.android.parking.OfflineLocationCompassTracker
import com.bluewink.android.parking.ParkingNavigationMath
import com.bluewink.android.ui.components.OfflineStreetMapCard
import com.bluewink.android.viewmodel.CarUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

private val QUICK_FLOOR_OPTIONS = listOf("P1", "P2", "P3", "P4", "B1", "B2", "Roof", "Street")
private val QUICK_TIMER_MINUTES = listOf(30, 60, 120, 180)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParkingScreen(
    state: CarUiState,
    onSaveSpotNow: () -> Unit,
    onSaveBluelinkSpot: () -> Unit,
    onUpdateDetails: (String, String) -> Unit,
    onAttachPhoto: (String?) -> Unit,
    onSetTimer: (Int?) -> Unit,
    onMarkReturned: () -> Unit,
    onRestoreHistorySpot: (ParkedSpot) -> Unit,
    onClearHistory: () -> Unit,
    onUpdateSettings: (ParkingSettings) -> Unit,
    onClearMessage: () -> Unit,
) {
    val context = LocalContext.current
    val tracker = remember(context) { OfflineLocationCompassTracker(context) }
    val telemetry by tracker.telemetry.collectAsState()

    var hasLocationPerm by remember { mutableStateOf(BluetoothParkingHelper.hasAnyLocationPermission(context)) }
    var hasFineLocationPerm by remember { mutableStateOf(BluetoothParkingHelper.hasFineLocationPermission(context)) }
    var hasBluetoothPerm by remember { mutableStateOf(BluetoothParkingHelper.hasBluetoothPermission(context)) }
    var hasBackgroundLocPerm by remember { mutableStateOf(BluetoothParkingHelper.hasBackgroundLocationPermission(context)) }
    var pairedDevices by remember { mutableStateOf<List<PairedBluetoothDevice>>(emptyList()) }

    var showAutoParkSheet by remember { mutableStateOf(false) }
    var showNoteSheet by remember { mutableStateOf(false) }
    var showTimerSheet by remember { mutableStateOf(false) }
    var showFullPhoto by remember { mutableStateOf(false) }
    var showHistoryExpanded by remember { mutableStateOf(false) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var pendingPhotoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var saveAfterPermGrant by rememberSaveable { mutableStateOf(false) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.activeParkedSpot?.id, state.activeParkedSpot?.timerEndAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    LaunchedEffect(state.parkingMessage) {
        if (state.parkingMessage != null) {
            delay(3_500L)
            onClearMessage()
        }
    }

    fun refreshPermissionsAndDevices() {
        hasLocationPerm = BluetoothParkingHelper.hasAnyLocationPermission(context)
        hasFineLocationPerm = BluetoothParkingHelper.hasFineLocationPermission(context)
        hasBluetoothPerm = BluetoothParkingHelper.hasBluetoothPermission(context)
        hasBackgroundLocPerm = BluetoothParkingHelper.hasBackgroundLocationPermission(context)
        if (hasBluetoothPerm) {
            pairedDevices = BluetoothParkingHelper.getPairedDevices(context)
        }
    }

    LaunchedEffect(Unit) {
        refreshPermissionsAndDevices()
    }

    // Start offline GPS + compass ONLY when foregrounded (ON_START..ON_STOP) with an active spot & permission
    val activeSpot = state.activeParkedSpot
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, activeSpot?.id, hasLocationPerm) {
        val shouldTrack = activeSpot != null && hasLocationPerm
        if (shouldTrack && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            tracker.clearBreadcrumbs()
            tracker.start()
        } else {
            tracker.stop()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> refreshPermissionsAndDevices()
                Lifecycle.Event.ON_START -> {
                    if (activeSpot != null && BluetoothParkingHelper.hasAnyLocationPermission(context)) {
                        tracker.start()
                    }
                }
                Lifecycle.Event.ON_STOP -> tracker.stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            tracker.stop()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshPermissionsAndDevices()
        if (saveAfterPermGrant && BluetoothParkingHelper.hasAnyLocationPermission(context)) {
            saveAfterPermGrant = false
            onSaveSpotNow()
        } else {
            saveAfterPermGrant = false
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val path = pendingPhotoPath
        pendingPhotoPath = null
        if (success && path != null && File(path).exists()) {
            onAttachPhoto(path)
        } else if (path != null) {
            runCatching { File(path).delete() }
        }
    }

    fun requestCorePermissions(andSaveSpot: Boolean = false) {
        saveAfterPermGrant = andSaveSpot
        val needed = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(needed)
    }

    fun launchParkingCamera() {
        val spotId = activeSpot?.id ?: return
        val dir = File(context.filesDir, "parking_photos").apply { mkdirs() }
        val file = File(dir, "spot_${spotId}_${System.currentTimeMillis()}.jpg")
        pendingPhotoPath = file.absolutePath
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            takePictureLauncher.launch(uri)
        }
    }

    val distanceUnit = state.config.distanceUnit

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Quiet Auto-Park status pill OR 1-tap setup banner
        AutoParkHeaderCard(
            settings = state.parkingSettings,
            hasLocationPerm = hasLocationPerm,
            hasBluetoothPerm = hasBluetoothPerm,
            hasBackgroundLocPerm = hasBackgroundLocPerm,
            onEnablePermissions = { requestCorePermissions(andSaveSpot = false) },
            onOpenSettingsSheet = {
                refreshPermissionsAndDevices()
                showAutoParkSheet = true
            },
        )

        // Subtle inline feedback toast banner
        AnimatedVisibility(visible = state.parkingMessage != null) {
            state.parkingMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 2. Main state: Active Parked Spot vs Ready to Park
        if (activeSpot != null) {
            ActiveParkedSpotSection(
                spot = activeSpot,
                telemetry = telemetry,
                distanceUnit = distanceUnit,
                darkMode = state.config.darkMode,
                licensePlate = state.config.licensePlate,
                nowMs = nowMs,
                hasLocationPerm = hasLocationPerm,
                hasFineLocationPerm = hasFineLocationPerm,
                onRequestLocation = { requestCorePermissions(andSaveSpot = false) },
                onOpenAppSettings = { openAppSystemSettings(context) },
                onOpenWalkingMaps = { openOfflineWalkingDirections(context, activeSpot) },
                onShareSpot = { shareParkedSpot(context, activeSpot) },
                onMarkReturned = onMarkReturned,
                onOpenNoteSheet = { showNoteSheet = true },
                onCapturePhoto = { launchParkingCamera() },
                onViewPhoto = { showFullPhoto = true },
                onRemovePhoto = { onAttachPhoto(null) },
                onOpenTimerSheet = { showTimerSheet = true },
            )
        } else {
            ReadyToParkCard(
                settings = state.parkingSettings,
                isSaving = state.isSavingParkingSpot,
                hasBluelinkLocation = state.status?.location != null,
                onSaveNow = {
                    if (hasLocationPerm) {
                        onSaveSpotNow()
                    } else {
                        requestCorePermissions(andSaveSpot = true)
                    }
                },
                onUseBluelinkLocation = onSaveBluelinkSpot,
            )
        }

        // 3. Optional collapsible Recent Spots (hidden when empty to keep screen calm)
        if (state.parkingHistory.isNotEmpty()) {
            RecentParkingHistoryCard(
                history = state.parkingHistory,
                expanded = showHistoryExpanded,
                onToggleExpanded = { showHistoryExpanded = !showHistoryExpanded },
                onNavigateToSpot = onRestoreHistorySpot,
                onClearHistory = { confirmClearHistory = true },
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    // --- Bottom Sheets & Dialogs ---

    if (showAutoParkSheet) {
        AutoParkSettingsSheet(
            settings = state.parkingSettings,
            pairedDevices = pairedDevices,
            hasBluetoothPerm = hasBluetoothPerm,
            hasBackgroundLocPerm = hasBackgroundLocPerm,
            onDismiss = { showAutoParkSheet = false },
            onRequestPermissions = { requestCorePermissions(andSaveSpot = false) },
            onOpenAppSettings = { openAppSystemSettings(context) },
            onUpdateSettings = onUpdateSettings,
        )
    }

    if (showNoteSheet && activeSpot != null) {
        SpotDetailsBottomSheet(
            initialFloor = activeSpot.floorLevel,
            initialNote = activeSpot.note,
            onDismiss = { showNoteSheet = false },
            onSave = { floor, note ->
                onUpdateDetails(floor, note)
                showNoteSheet = false
            },
        )
    }

    if (showTimerSheet && activeSpot != null) {
        ParkingTimerBottomSheet(
            hasActiveTimer = activeSpot.timerEndAtMs != null,
            onDismiss = { showTimerSheet = false },
            onSelectMinutes = { mins ->
                onSetTimer(mins)
                showTimerSheet = false
            },
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("Clear Parking History?") },
            text = { Text("This removes your saved recent parking spots and their photos from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearHistory = false
                        onClearHistory()
                    },
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showFullPhoto && activeSpot?.photoPath != null) {
        ParkingPhotoFullDialog(
            photoPath = activeSpot.photoPath,
            onDismiss = { showFullPhoto = false },
            onDelete = {
                showFullPhoto = false
                onAttachPhoto(null)
            },
        )
    }
}

@Composable
private fun AutoParkHeaderCard(
    settings: ParkingSettings,
    hasLocationPerm: Boolean,
    hasBluetoothPerm: Boolean,
    hasBackgroundLocPerm: Boolean,
    onEnablePermissions: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
) {
    val permissionsMissing = !hasLocationPerm || !hasBluetoothPerm
    if (permissionsMissing && settings.autoParkEnabled) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Set up automatic parking",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = "Saves your car's spot automatically & 100% free when your car Bluetooth disconnects.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onEnablePermissions,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Enable Auto-Park", fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onOpenSettingsSheet) {
                        Text("Options")
                    }
                }
            }
        }
        return
    }

    // Quiet, compact single-line status pill once permissions are granted
    val statusText = when {
        !settings.autoParkEnabled -> "Auto-park off • Tap to configure"
        !settings.carBluetoothName.isNullOrBlank() -> "Auto-park: ${settings.carBluetoothName}"
        else -> "Auto-park: Any car Bluetooth"
    }
    val subHint = if (settings.autoParkEnabled && !hasBackgroundLocPerm) {
        " • Tap to allow background GPS"
    } else {
        ""
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(100.dp))
            .clickable(onClick = onOpenSettingsSheet),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(100.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(
                        if (settings.autoParkEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                    ),
            )
            Text(
                text = statusText + subHint,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "Auto-park settings",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveParkedSpotSection(
    spot: ParkedSpot,
    telemetry: LiveNavigationTelemetry,
    distanceUnit: DistanceUnit,
    darkMode: DarkModePreference,
    licensePlate: String,
    nowMs: Long,
    hasLocationPerm: Boolean,
    hasFineLocationPerm: Boolean,
    onRequestLocation: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenWalkingMaps: () -> Unit,
    onShareSpot: () -> Unit,
    onMarkReturned: () -> Unit,
    onOpenNoteSheet: () -> Unit,
    onCapturePhoto: () -> Unit,
    onViewPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onOpenTimerSheet: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val hasUserFix = telemetry.latitude != null && telemetry.longitude != null
    val distanceMeters = if (hasUserFix) {
        ParkingNavigationMath.distanceMeters(
            telemetry.latitude!!,
            telemetry.longitude!!,
            spot.latitude,
            spot.longitude,
        )
    } else {
        null
    }
    val targetBearing = if (hasUserFix) {
        ParkingNavigationMath.initialBearingDegrees(
            telemetry.latitude!!,
            telemetry.longitude!!,
            spot.latitude,
            spot.longitude,
        )
    } else {
        null
    }
    val headingDeg = telemetry.headingDegrees?.toDouble() ?: telemetry.gpsBearingDegrees?.toDouble()
    val relativeArrowDeg = if (targetBearing != null && headingDeg != null) {
        ParkingNavigationMath.relativeBearingDegrees(targetBearing, headingDeg)
    } else {
        null
    }
    val hasArrived = distanceMeters != null && distanceMeters <= ParkingNavigationMath.ARRIVAL_THRESHOLD_METERS
    val isAligned = !hasArrived && ParkingNavigationMath.isAlignedWithCar(relativeArrowDeg, toleranceDeg = 15f)
    val floorDelta = ParkingNavigationMath.estimateFloorDelta(telemetry.altitudeMeters, spot.altitudeMeters)

    // Precision haptic tick when locking onto car direction or arriving
    var wasAligned by remember { mutableStateOf(false) }
    var wasArrived by remember { mutableStateOf(false) }
    LaunchedEffect(isAligned, hasArrived) {
        if (hasArrived && !wasArrived) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        } else if (isAligned && !wasAligned) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        wasAligned = isAligned
        wasArrived = hasArrived
    }

    val alignedMint = Color(0xFF00C896)
    val baseContainer = MaterialTheme.colorScheme.primaryContainer
    val alignedContainer = Color(0xFF0B3D32)
    val heroTint by animateColorAsState(
        targetValue = if (hasArrived || isAligned) alignedContainer else baseContainer,
        animationSpec = tween(durationMillis = 380),
        label = "beaconHeroBg",
    )
    val heroContent by animateColorAsState(
        targetValue = if (hasArrived || isAligned) Color(0xFFE6FFF7) else MaterialTheme.colorScheme.onPrimaryContainer,
        animationSpec = tween(durationMillis = 380),
        label = "beaconHeroFg",
    )
    val beaconAccent by animateColorAsState(
        targetValue = if (hasArrived || isAligned) alignedMint else MaterialTheme.colorScheme.primary,
        animationSpec = tween(durationMillis = 320),
        label = "beaconAccent",
    )

    // 1. COMPACT LIVE CAR POINTER HERO (Owns Turn Guidance, Distance, ETA, Accuracy & Floor Delta)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            beaconAccent.copy(alpha = if (hasArrived || isAligned) 0.28f else 0.14f),
                            heroTint,
                        ),
                    ),
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasLocationPerm && !hasFineLocationPerm) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = heroContent.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenAppSettings),
                    ) {
                        Text(
                            text = "Approximate location is on — tap to enable Precise Location for exact pointer accuracy.",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = heroContent,
                        )
                    }
                }

                if (!hasLocationPerm) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MyLocation,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = heroContent,
                        )
                        Text(
                            text = "Allow location to point you back to your car offline",
                            style = MaterialTheme.typography.bodyMedium,
                            color = heroContent,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = onRequestLocation) {
                            Text("Allow Location")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CarPointerBeacon(
                            relativeArrowDeg = relativeArrowDeg,
                            phoneHeadingDeg = headingDeg?.toFloat(),
                            isAligned = isAligned,
                            hasArrived = hasArrived,
                            accentColor = beaconAccent,
                            contentColor = heroContent,
                            dialSizeDp = 136,
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            val badgeText = when {
                                hasArrived -> "Arrived"
                                relativeArrowDeg != null -> ParkingNavigationMath.turnGuidanceText(relativeArrowDeg)
                                else -> "Locating…"
                            }
                            Surface(
                                shape = RoundedCornerShape(100.dp),
                                color = if (isAligned || hasArrived) alignedMint.copy(alpha = 0.25f) else heroContent.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = badgeText,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isAligned || hasArrived) Color(0xFF7CFAD5) else heroContent,
                                    maxLines = 1,
                                )
                            }

                            if (distanceMeters != null) {
                                Text(
                                    text = if (hasArrived) "Here!" else ParkingNavigationMath.formatDistance(distanceMeters, distanceUnit),
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = heroContent,
                                )
                                val dirPart = targetBearing?.let { " • ${ParkingNavigationMath.cardinalDirection(it)}" }.orEmpty()
                                val accPart = telemetry.accuracyMeters?.let {
                                    " • ${ParkingNavigationMath.formatAccuracy(it, distanceUnit)}"
                                }.orEmpty()
                                Text(
                                    text = if (hasArrived) {
                                        "Right next to your car"
                                    } else {
                                        ParkingNavigationMath.formatWalkingEta(distanceMeters) + dirPart + accPart
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = heroContent.copy(alpha = 0.88f),
                                )
                            } else {
                                Text(
                                    text = if (telemetry.isGpsEnabled) "Finding GPS…" else "Turn on GPS",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = heroContent,
                                )
                                Text(
                                    text = "Works offline with GPS",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = heroContent.copy(alpha = 0.8f),
                                )
                            }

                            if (floorDelta != null && !hasArrived) {
                                Text(
                                    text = floorDelta,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = heroContent.copy(alpha = 0.82f),
                                )
                            }
                            if (telemetry.needsCompassCalibration && !hasArrived) {
                                Text(
                                    text = "Move phone in a figure-8 to calibrate",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = heroContent.copy(alpha = 0.72f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. PURE STREET-LEVEL OFFLINE MAP ON THE SAME SCREEN (Zero Duplicate Turn Text)
    OfflineStreetMapCard(
        spot = spot,
        telemetry = telemetry,
        darkMode = darkMode,
        isAlignedOrArrived = isAligned || hasArrived,
        onOpenExternalMaps = onOpenWalkingMaps,
    )

    // Prominent "I'm at My Car" button only when arrived right next to the car
    if (hasArrived) {
        Button(
            onClick = onMarkReturned,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(100.dp),
        ) {
            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("I'm at My Car — Clear Spot", fontWeight = FontWeight.SemiBold)
        }
    }

    // 3. COMPACT SPOT DETAILS + QUICK-COPY LICENSE PLATE + 1-TAP CHIPS
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val headerText = if (spot.floorLevel.isNotBlank()) {
                        "Parked ${formatElapsedTime(spot.parkedAtMs, nowMs)} • ${spot.floorLevel}"
                    } else {
                        "Parked ${formatElapsedTime(spot.parkedAtMs, nowMs)}"
                    }
                    Text(
                        text = headerText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    val subLine = spot.note.ifBlank {
                        buildString {
                            append(spot.source.label)
                            if (!spot.deviceName.isNullOrBlank()) {
                                append(" • ")
                                append(spot.deviceName)
                            }
                        }
                    }
                    Text(
                        text = subLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (licensePlate.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    LicensePlateBadge(
                        plate = licensePlate,
                        compact = true,
                        onClick = { copyTextToClipboard(context, "License Plate", licensePlate) },
                    )
                }
            }

            // Active parking meter timer pill (only if set)
            spot.timerEndAtMs?.let { endMs ->
                val remainingMs = endMs - nowMs
                val expired = remainingMs <= 0L
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (expired) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenTimerSheet),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Timer,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (expired) {
                                "Parking timer expired"
                            } else {
                                "Timer: ${formatRemainingMinutes(remainingMs)} left"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (expired) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                        )
                    }
                }
            }

            // Photo thumbnail (decoded off main thread with EXIF orientation applied)
            spot.photoPath?.let { path ->
                val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = path) {
                    value = withContext(Dispatchers.IO) { decodeSampledBitmap(path, maxDimensionPx = 640) }
                }
                thumbnail?.let { bmp ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(onClick = onViewPhoto),
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Parking spot photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        IconButton(
                            onClick = onRemovePhoto,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f)),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove photo",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Quick 1-tap chips (including subtle Clear chip since Bluetooth auto-clears automatically)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AssistChip(
                    onClick = onOpenNoteSheet,
                    leadingIcon = {
                        Icon(Icons.Rounded.EditNote, contentDescription = null, modifier = Modifier.size(17.dp))
                    },
                    label = {
                        Text(if (spot.floorLevel.isNotBlank() || spot.note.isNotBlank()) "Edit Note" else "Note")
                    },
                )
                AssistChip(
                    onClick = onCapturePhoto,
                    leadingIcon = {
                        Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(17.dp))
                    },
                    label = {
                        Text(if (spot.photoPath != null) "Retake" else "Photo")
                    },
                )
                AssistChip(
                    onClick = onOpenTimerSheet,
                    leadingIcon = {
                        Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(17.dp))
                    },
                    label = {
                        Text(if (spot.timerEndAtMs != null) "Timer" else "Timer")
                    },
                )
                AssistChip(
                    onClick = onShareSpot,
                    leadingIcon = {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                    },
                    label = { Text("Share") },
                )
                if (!hasArrived) {
                    AssistChip(
                        onClick = onMarkReturned,
                        leadingIcon = {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(17.dp))
                        },
                        label = { Text("Clear") },
                    )
                }
            }
        }
    }
}

@Composable
private fun FinderModePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(100.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(100.dp),
        color = if (selected) contentColor.copy(alpha = 0.18f) else Color.Transparent,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = contentColor)
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun CarPointerBeacon(
    relativeArrowDeg: Float?,
    phoneHeadingDeg: Float?,
    isAligned: Boolean,
    hasArrived: Boolean,
    accentColor: Color,
    contentColor: Color,
    dialSizeDp: Int = 136,
) {
    // Continuous unwrapped rotation so spring never snaps awkwardly across +-180 degrees
    var continuousTargetDeg by remember { mutableStateOf(0f) }
    LaunchedEffect(relativeArrowDeg) {
        if (relativeArrowDeg != null) {
            val delta = ParkingNavigationMath.relativeBearingDegrees(
                targetBearingDeg = relativeArrowDeg.toDouble(),
                deviceHeadingDeg = continuousTargetDeg.toDouble(),
            )
            continuousTargetDeg += delta
        }
    }
    val smoothArrowDeg by animateFloatAsState(
        targetValue = continuousTargetDeg,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "pointerAngle",
    )

    // Soft sonar pulse rings
    val infiniteTransition = rememberInfiniteTransition(label = "beaconSonar")
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isAligned || hasArrived) 1_600 else 2_400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sonarRing",
    )

    Box(
        modifier = Modifier.size(dialSizeDp.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerRadius = size.minDimension / 2f - 10.dp.toPx()

            // Expanding sonar pulse halo
            val sonarRadius = outerRadius * (0.38f + 0.62f * pulseProgress)
            val sonarAlpha = (1f - pulseProgress) * if (isAligned || hasArrived) 0.45f else 0.22f
            drawCircle(
                color = accentColor.copy(alpha = sonarAlpha),
                radius = sonarRadius,
                center = center,
                style = Stroke(width = 2.5.dp.toPx()),
            )

            // Outer compass halo ring
            drawCircle(
                color = if (isAligned || hasArrived) accentColor.copy(alpha = 0.5f) else contentColor.copy(alpha = 0.2f),
                radius = outerRadius,
                center = center,
                style = Stroke(width = 3.dp.toPx()),
            )

            // Subtle inner medallion halo
            drawCircle(
                color = accentColor.copy(alpha = if (isAligned || hasArrived) 0.22f else 0.1f),
                radius = outerRadius * 0.54f,
                center = center,
            )

            // Subtle rotating compass ticks (red North indicator)
            val dialRotation = -(phoneHeadingDeg ?: 0f)
            rotate(degrees = dialRotation, pivot = center) {
                for (i in 0 until 24) {
                    val angleRad = Math.toRadians((i * 15).toDouble() - 90.0)
                    val isCardinal = i % 6 == 0
                    val tickLen = if (isCardinal) 10.dp.toPx() else 5.dp.toPx()
                    val start = Offset(
                        x = center.x + ((outerRadius - tickLen) * cos(angleRad)).toFloat(),
                        y = center.y + ((outerRadius - tickLen) * sin(angleRad)).toFloat(),
                    )
                    val end = Offset(
                        x = center.x + (outerRadius * cos(angleRad)).toFloat(),
                        y = center.y + (outerRadius * sin(angleRad)).toFloat(),
                    )
                    val tickColor = when {
                        i == 0 -> Color(0xFFFF5252)
                        isCardinal -> contentColor.copy(alpha = 0.55f)
                        else -> contentColor.copy(alpha = 0.2f)
                    }
                    drawLine(
                        color = tickColor,
                        start = start,
                        end = end,
                        strokeWidth = if (i == 0) 3.dp.toPx() else if (isCardinal) 2.dp.toPx() else 1.2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Glowing directional pointer orbiting the center car medallion
            if (!hasArrived) {
                rotate(degrees = smoothArrowDeg, pivot = center) {
                    // Soft directional spotlight cone
                    val conePath = Path().apply {
                        moveTo(center.x, center.y)
                        lineTo(center.x - outerRadius * 0.32f, center.y - outerRadius * 0.88f)
                        lineTo(center.x + outerRadius * 0.32f, center.y - outerRadius * 0.88f)
                        close()
                    }
                    drawPath(
                        path = conePath,
                        color = accentColor.copy(alpha = if (isAligned) 0.22f else 0.12f),
                    )

                    // Crisp floating directional chevron pointing at the car
                    val tipY = center.y - outerRadius * 0.90f
                    val baseY = center.y - outerRadius * 0.50f
                    val wingX = outerRadius * 0.25f
                    val pointerPath = Path().apply {
                        moveTo(center.x, tipY)
                        lineTo(center.x + wingX, baseY)
                        lineTo(center.x, baseY - outerRadius * 0.11f)
                        lineTo(center.x - wingX, baseY)
                        close()
                    }
                    drawPath(
                        path = pointerPath,
                        color = if (relativeArrowDeg != null) accentColor else contentColor.copy(alpha = 0.4f),
                    )
                }
            }
        }

        // Center Car Medallion (glows Emerald Mint when aligned or arrived)
        val medallionDp = (dialSizeDp * if (hasArrived) 0.42f else 0.35f).dp
        val iconDp = (dialSizeDp * if (hasArrived) 0.22f else 0.18f).dp
        Surface(
            shape = CircleShape,
            color = if (hasArrived || isAligned) accentColor else contentColor.copy(alpha = 0.14f),
            modifier = Modifier.size(medallionDp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.DirectionsCar,
                    contentDescription = "Your car beacon",
                    modifier = Modifier.size(iconDp),
                    tint = if (hasArrived || isAligned) Color(0xFF002117) else contentColor,
                )
            }
        }
    }
}

@Composable
private fun OfflineBreadcrumbRadar(
    spot: ParkedSpot,
    telemetry: LiveNavigationTelemetry,
    headingDeg: Double,
    distanceUnit: DistanceUnit,
    accentColor: Color,
    contentColor: Color,
) {
    val userLat = telemetry.latitude
    val userLon = telemetry.longitude

    val carOffset = if (userLat != null && userLon != null) {
        ParkingNavigationMath.projectRelativeMeters(userLat, userLon, spot.latitude, spot.longitude)
    } else {
        0.0 to 0.0
    }
    val rawDist = hypot(carOffset.first, carOffset.second)
    val radarRangeMeters = when {
        rawDist <= 25.0 -> 30.0
        rawDist <= 60.0 -> 75.0
        rawDist <= 140.0 -> 175.0
        rawDist <= 300.0 -> 350.0
        else -> max(rawDist * 1.25, 500.0)
    }

    Box(
        modifier = Modifier.size(188.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f - 8.dp.toPx()

            // Concentric radar circles
            listOf(1.0f, 0.66f, 0.33f).forEach { factor ->
                drawCircle(
                    color = contentColor.copy(alpha = 0.16f),
                    radius = radius * factor,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            // Crosshairs
            drawLine(
                color = contentColor.copy(alpha = 0.12f),
                start = Offset(center.x - radius, center.y),
                end = Offset(center.x + radius, center.y),
                strokeWidth = 1.dp.toPx(),
            )
            drawLine(
                color = contentColor.copy(alpha = 0.12f),
                start = Offset(center.x, center.y - radius),
                end = Offset(center.x, center.y + radius),
                strokeWidth = 1.dp.toPx(),
            )

            if (userLat != null && userLon != null) {
                val headingRad = Math.toRadians(headingDeg)
                fun worldToRadar(eastMeters: Double, northMeters: Double): Offset {
                    // Rotate into heading-up coordinates so "up" is where the phone points
                    val rx = eastMeters * cos(headingRad) - northMeters * sin(headingRad)
                    val ry = eastMeters * sin(headingRad) + northMeters * cos(headingRad)
                    val scale = (radius / radarRangeMeters).toFloat()
                    return Offset(
                        x = center.x + (rx * scale).toFloat(),
                        y = center.y - (ry * scale).toFloat(),
                    )
                }

                // Draw walking breadcrumb trail clipped strictly inside radar circle
                if (telemetry.breadcrumbs.size >= 2) {
                    val radarClip = Path().apply {
                        addOval(Rect(center = center, radius = radius))
                    }
                    clipPath(radarClip) {
                        val trailPath = Path()
                        telemetry.breadcrumbs.forEachIndexed { idx, (lat, lon) ->
                            val (e, n) = ParkingNavigationMath.projectRelativeMeters(userLat, userLon, lat, lon)
                            val pt = worldToRadar(e, n)
                            if (idx == 0) trailPath.moveTo(pt.x, pt.y) else trailPath.lineTo(pt.x, pt.y)
                        }
                        drawPath(
                            path = trailPath,
                            color = accentColor.copy(alpha = 0.45f),
                            style = Stroke(
                                width = 3.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }

                // Direct guide line from user to car
                val carPt = worldToRadar(carOffset.first, carOffset.second)
                val clampedCarPt = clampToCircle(center, carPt, radius - 6.dp.toPx())
                drawLine(
                    color = accentColor.copy(alpha = 0.5f),
                    start = center,
                    end = clampedCarPt,
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )

                // Parked Car Pin
                drawCircle(
                    color = accentColor,
                    radius = 9.dp.toPx(),
                    center = clampedCarPt,
                )
                drawCircle(
                    color = Color.White,
                    radius = 4.dp.toPx(),
                    center = clampedCarPt,
                )
            }

            // You (center dot)
            drawCircle(
                color = contentColor,
                radius = 6.dp.toPx(),
                center = center,
            )
        }

        // Subtle scale badge at bottom of radar
        Text(
            text = "Ring: ${ParkingNavigationMath.formatDistance(radarRangeMeters, distanceUnit)}",
            style = MaterialTheme.typography.labelSmall,
            color = contentColor.copy(alpha = 0.7f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 2.dp),
        )
    }
}

private fun clampToCircle(center: Offset, point: Offset, maxRadius: Float): Offset {
    val dx = point.x - center.x
    val dy = point.y - center.y
    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
    if (dist <= maxRadius || dist == 0f) return point
    val ratio = maxRadius / dist
    return Offset(center.x + dx * ratio, center.y + dy * ratio)
}

@Composable
private fun ReadyToParkCard(
    settings: ParkingSettings,
    isSaving: Boolean,
    hasBluelinkLocation: Boolean,
    onSaveNow: () -> Unit,
    onUseBluelinkLocation: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.LocalParking,
                        contentDescription = null,
                        modifier = Modifier.size(38.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Text(
                text = "Ready to remember your spot",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            val subtitle = if (settings.autoParkEnabled) {
                val carName = settings.carBluetoothName?.takeIf { it.isNotBlank() } ?: "your car Bluetooth"
                "Saves automatically when $carName disconnects — 100% free & offline."
            } else {
                "Tap below anytime you park to get offline compass directions back to your car."
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Button(
                onClick = onSaveNow,
                enabled = !isSaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(100.dp),
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Getting GPS fix…", fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(Icons.Rounded.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save Parking Spot", fontWeight = FontWeight.SemiBold)
                }
            }

            if (hasBluelinkLocation) {
                OutlinedButton(
                    onClick = onUseBluelinkLocation,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(100.dp),
                ) {
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Use Car's Bluelink GPS")
                }
            }
        }
    }
}

@Composable
private fun RecentParkingHistoryCard(
    history: List<ParkedSpot>,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onNavigateToSpot: (ParkedSpot) -> Unit,
    onClearHistory: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Recent Spots (${history.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = if (expanded) "Hide" else "Show",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    history.take(6).forEach { spot ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onNavigateToSpot(spot) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                val title = listOfNotNull(
                                    spot.floorLevel.takeIf { it.isNotBlank() },
                                    spot.note.takeIf { it.isNotBlank() },
                                ).joinToString(" • ").ifBlank { formatShortDateTime(spot.parkedAtMs) }
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatShortDateTime(spot.parkedAtMs)} • ${ParkingNavigationMath.formatCoordinates(spot.latitude, spot.longitude)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Navigation,
                                contentDescription = "Navigate to spot",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    TextButton(
                        onClick = onClearHistory,
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear History")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoParkSettingsSheet(
    settings: ParkingSettings,
    pairedDevices: List<PairedBluetoothDevice>,
    hasBluetoothPerm: Boolean,
    hasBackgroundLocPerm: Boolean,
    onDismiss: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onUpdateSettings: (ParkingSettings) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Auto-Park Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Save automatically when parked", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Pins GPS spot when your car's Bluetooth disconnects",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.autoParkEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoParkEnabled = it)) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-clear when back in car", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Archives the spot once your car Bluetooth reconnects",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.autoClearOnReconnect,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoClearOnReconnect = it)) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Parking confirmation notification", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Quiet reminder with quick tap to add floor or photo",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.notifyOnAutoPark,
                    onCheckedChange = { onUpdateSettings(settings.copy(notifyOnAutoPark = it)) },
                )
            }

            if (!hasBackgroundLocPerm) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Best accuracy in the background",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Set Location permission to \"Allow all the time\" so Android lets Bluewink capture GPS even when the app is closed.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FilledTonalButton(onClick = onOpenAppSettings) {
                            Text("Open App Location Settings")
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = "Select Your Car's Bluetooth",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )

            if (!hasBluetoothPerm) {
                OutlinedButton(
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Allow Bluetooth Access to Pick Car")
                }
            } else {
                // "Any car name (Automatic)" option
                val isAutoMatchSelected = settings.carBluetoothAddress == null
                BluetoothDeviceRow(
                    title = "Any Car Bluetooth (Automatic)",
                    subtitle = "Matches IONIQ, Hyundai, Kia, Genesis, Android Auto, etc.",
                    selected = isAutoMatchSelected,
                    onClick = {
                        onUpdateSettings(
                            settings.copy(
                                carBluetoothAddress = null,
                                carBluetoothName = null,
                                autoMatchVehicleName = true,
                            ),
                        )
                    },
                )

                pairedDevices.forEach { device ->
                    val isSelected = settings.carBluetoothAddress.equals(device.address, ignoreCase = true)
                    BluetoothDeviceRow(
                        title = device.name,
                        subtitle = device.address,
                        selected = isSelected,
                        onClick = {
                            onUpdateSettings(
                                settings.copy(
                                    carBluetoothAddress = device.address,
                                    carBluetoothName = device.name,
                                ),
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun BluetoothDeviceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        },
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.Bluetooth,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SpotDetailsBottomSheet(
    initialFloor: String,
    initialNote: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var floor by remember { mutableStateOf(initialFloor) }
    var note by remember { mutableStateOf(initialNote) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Garage Level & Note",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                QUICK_FLOOR_OPTIONS.forEach { option ->
                    FilterChip(
                        selected = floor == option,
                        onClick = { floor = if (floor == option) "" else option },
                        label = { Text(option) },
                    )
                }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (e.g. Row B4 near North elevator)") },
                singleLine = false,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { onSave(floor, note) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(100.dp),
            ) {
                Text("Save Spot Details", fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ParkingTimerBottomSheet(
    hasActiveTimer: Boolean,
    onDismiss: () -> Unit,
    onSelectMinutes: (Int?) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Parking Meter Timer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Get an offline reminder before your parking time runs out.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QUICK_TIMER_MINUTES.forEach { mins ->
                    val label = if (mins < 60) "$mins min" else "${mins / 60} hr"
                    FilledTonalButton(onClick = { onSelectMinutes(mins) }) {
                        Text(label, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (hasActiveTimer) {
                OutlinedButton(
                    onClick = { onSelectMinutes(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Clear Active Timer", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ParkingPhotoFullDialog(
    photoPath: String,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = photoPath) {
        value = withContext(Dispatchers.IO) { decodeSampledBitmap(photoPath, maxDimensionPx = 1600) }
    }
    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(24.dp)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                bitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Parking spot photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp)
                            .clip(RoundedCornerShape(16.dp)),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onDelete) {
                        Text("Delete Photo", color = MaterialTheme.colorScheme.error)
                    }
                    Button(onClick = onDismiss) {
                        Text("Close")
                    }
                }
            }
        }
    }
}

private fun openOfflineWalkingDirections(context: Context, spot: ParkedSpot) {
    val label = Uri.encode(
        listOfNotNull(
            spot.deviceName?.takeIf { it.isNotBlank() },
            spot.floorLevel.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "Parked Car" },
    )
    val navUri = Uri.parse("google.navigation:q=${spot.latitude},${spot.longitude}&mode=w")
    val navIntent = Intent(Intent.ACTION_VIEW, navUri)
    val launchedNav = runCatching {
        context.startActivity(navIntent)
        true
    }.getOrDefault(false)

    if (!launchedNav) {
        val geoUri = Uri.parse("geo:${spot.latitude},${spot.longitude}?q=${spot.latitude},${spot.longitude}($label)")
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, geoUri)) }
    }
}

private fun shareParkedSpot(context: Context, spot: ParkedSpot) {
    val mapsLink = "https://maps.google.com/?q=${spot.latitude},${spot.longitude}"
    val details = buildString {
        append("My parked car")
        if (!spot.deviceName.isNullOrBlank()) append(" (${spot.deviceName})")
        if (spot.floorLevel.isNotBlank()) append(" • Level ${spot.floorLevel}")
        if (spot.note.isNotBlank()) append("\nNote: ${spot.note}")
        append("\nLocation: $mapsLink")
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, details)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share Parked Spot")) }
}

private fun openAppSystemSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    runCatching { context.startActivity(intent) }
}

private fun decodeSampledBitmap(path: String, maxDimensionPx: Int): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimensionPx || bounds.outHeight / sampleSize > maxDimensionPx) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(path, opts) ?: return null
        applyExifOrientation(decoded, path)
    }.getOrNull()
}

private fun applyExifOrientation(bitmap: Bitmap, path: String): Bitmap {
    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        else -> return bitmap
    }
    return runCatching {
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) {
            bitmap.recycle()
        }
        rotated
    }.getOrDefault(bitmap)
}

private fun formatElapsedTime(parkedAtMs: Long, nowMs: Long): String {
    val diffMins = ((nowMs - parkedAtMs).coerceAtLeast(0L) / 60_000L).toInt()
    return when {
        diffMins < 1 -> "just now"
        diffMins < 60 -> "${diffMins}m ago"
        diffMins < 24 * 60 -> {
            val h = diffMins / 60
            val m = diffMins % 60
            if (m == 0) "${h}h ago" else "${h}h ${m}m ago"
        }
        else -> formatShortDateTime(parkedAtMs)
    }
}

private fun formatRemainingMinutes(remainingMs: Long): String {
    val mins = ((remainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    return if (mins < 60) {
        "${mins}m"
    } else {
        val h = mins / 60
        val m = mins % 60
        if (m == 0) "${h}h" else "${h}h ${m}m"
    }
}

private fun formatShortDateTime(epochMs: Long): String {
    return runCatching {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMs))
    }.getOrDefault("")
}
