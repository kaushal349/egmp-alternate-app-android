package com.bluewink.android.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bluewink.android.insights.AbrpRoutePlan
import com.bluewink.android.insights.ChargerNetworkFilter
import com.bluewink.android.insights.ChargerSpeedTier
import com.bluewink.android.insights.CruisingSpeed
import com.bluewink.android.insights.EvInsightsCalculator
import com.bluewink.android.insights.EvJourneyPlanner
import com.bluewink.android.insights.MaintenanceUrgency
import com.bluewink.android.insights.PlaceSuggestion
import com.bluewink.android.insights.RealChargingStop
import com.bluewink.android.insights.TwelveVoltHealthStatus
import com.bluewink.android.insights.WeatherCondition
import com.bluewink.android.ui.components.RoutePlannerMapCard
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.HvacClimateMode
import com.bluewink.android.model.MaintenanceItem
import com.bluewink.android.model.TempUnit
import com.bluewink.android.model.TripRecord
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import com.bluewink.android.parking.BluetoothParkingHelper
import com.bluewink.android.viewmodel.CarUiState
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

private enum class DriveSection(val label: String) {
    PLANNER("Planner"),
    TRIPS("Trips"),
    HEALTH("Health"),
}

private val TRIP_DISTANCE_PRESETS_MI = listOf(120, 220, 350, 500)
private val CHARGE_TARGET_OPTIONS = listOf(70, 80, 90, 100)

@Composable
fun DriveScreen(
    state: CarUiState,
    requestedSectionIndex: Int? = null,
    onSectionRequestHandled: () -> Unit = {},
    onUpdateWatchdogSettings: (WatchdogSettings) -> Unit,
    onMarkMaintenanceDone: (String, Int) -> Unit,
    onAddManualTrip: (Double, Double?, Double?) -> Unit,
    onClearTrips: () -> Unit,
    onUpdateOriginQuery: (String) -> Unit = {},
    onSelectOrigin: (PlaceSuggestion) -> Unit = {},
    onUpdateDestinationQuery: (String) -> Unit = {},
    onSelectDestination: (PlaceSuggestion) -> Unit = {},
    onSwapEndpoints: () -> Unit = {},
    onClearOriginSuggestions: () -> Unit = {},
    onClearDestinationSuggestions: () -> Unit = {},
    onUseCurrentLocationOrigin: () -> Unit = {},
    onUpdatePlannerParams: (
        startSocOverride: Float?,
        speed: CruisingSpeed,
        weather: WeatherCondition,
        chargerTier: ChargerSpeedTier,
        networkFilter: ChargerNetworkFilter,
        arrivalBuffer: Int,
        chargeToPercent: Int,
        offlineTripMiles: Double,
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onPlanAbrpRoute: () -> Unit = {},
    onClearRoutePlan: () -> Unit = {},
) {
    var selectedSectionIndex by rememberSaveable { mutableIntStateOf(0) }
    val selectedSection = DriveSection.entries.getOrElse(selectedSectionIndex) { DriveSection.PLANNER }

    LaunchedEffect(requestedSectionIndex) {
        if (requestedSectionIndex != null && requestedSectionIndex in DriveSection.entries.indices) {
            selectedSectionIndex = requestedSectionIndex
            onSectionRequestHandled()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Sleek Pill Segmented Switcher
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(100.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ) {
            Row(
                modifier = Modifier.padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DriveSection.entries.forEach { section ->
                    val isSelected = selectedSection == section
                    val icon = when (section) {
                        DriveSection.PLANNER -> Icons.Rounded.Route
                        DriveSection.TRIPS -> Icons.Rounded.Timeline
                        DriveSection.HEALTH -> Icons.Rounded.HealthAndSafety
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(100.dp))
                            .clickable { selectedSectionIndex = section.ordinal },
                        shape = RoundedCornerShape(100.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = section.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        when (selectedSection) {
            DriveSection.PLANNER -> JourneyPlannerSection(
                state = state,
                onUpdateOriginQuery = onUpdateOriginQuery,
                onSelectOrigin = onSelectOrigin,
                onUpdateDestinationQuery = onUpdateDestinationQuery,
                onSelectDestination = onSelectDestination,
                onSwapEndpoints = onSwapEndpoints,
                onClearOriginSuggestions = onClearOriginSuggestions,
                onClearDestinationSuggestions = onClearDestinationSuggestions,
                onUseCurrentLocationOrigin = onUseCurrentLocationOrigin,
                onUpdatePlannerParams = onUpdatePlannerParams,
                onPlanAbrpRoute = onPlanAbrpRoute,
                onClearRoutePlan = onClearRoutePlan,
            )
            DriveSection.TRIPS -> TripsSection(
                state = state,
                onUpdateWatchdogSettings = onUpdateWatchdogSettings,
                onAddManualTrip = onAddManualTrip,
                onClearTrips = onClearTrips,
            )
            DriveSection.HEALTH -> HealthAndWatchdogsSection(
                state = state,
                onUpdateWatchdogSettings = onUpdateWatchdogSettings,
                onMarkMaintenanceDone = onMarkMaintenanceDone,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

// ============================================================================
// 1. ABRP-STYLE FREE EV ROUTE PLANNER + REAL-WORLD RANGE & OFFLINE FALLBACK
// ============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneyPlannerSection(
    state: CarUiState,
    onUpdateOriginQuery: (String) -> Unit,
    onSelectOrigin: (PlaceSuggestion) -> Unit,
    onUpdateDestinationQuery: (String) -> Unit,
    onSelectDestination: (PlaceSuggestion) -> Unit,
    onSwapEndpoints: () -> Unit,
    onClearOriginSuggestions: () -> Unit,
    onClearDestinationSuggestions: () -> Unit,
    onUseCurrentLocationOrigin: () -> Unit,
    onUpdatePlannerParams: (
        startSocOverride: Float?,
        speed: CruisingSpeed,
        weather: WeatherCondition,
        chargerTier: ChargerSpeedTier,
        networkFilter: ChargerNetworkFilter,
        arrivalBuffer: Int,
        chargeToPercent: Int,
        offlineTripMiles: Double,
    ) -> Unit,
    onPlanAbrpRoute: () -> Unit,
    onClearRoutePlan: () -> Unit,
) {
    val context = LocalContext.current
    val p = state.planner
    val liveSoc = state.status?.soc?.takeIf { it > 0.0 }?.roundToInt()?.coerceIn(5, 100)
    val distanceUnit = state.config.distanceUnit
    val tempUnit = state.config.tempUnit
    val batteryKwh = state.watchdogSettings.batteryCapacityKwh

    val startSoc = p.startSocOverride ?: (liveSoc ?: 80).toFloat()
    val hasEditedSoc = p.startSocOverride != null
    val speed = p.speed
    val weather = p.weather
    val chargerTier = p.chargerTier
    val networkFilter = p.networkFilter
    val arrivalBuffer = p.arrivalBuffer
    val chargeToPercent = p.chargeToPercent
    val originQuery = p.originQuery
    val destinationQuery = p.destinationQuery

    var showOfflineDistanceMode by rememberSaveable { mutableStateOf(false) }
    var tripDistanceInput by remember(distanceUnit) {
        val displayVal = if (distanceUnit == DistanceUnit.KM) {
            (p.offlineTripMiles * 1.60934).roundToInt()
        } else {
            p.offlineTripMiles.roundToInt()
        }
        mutableStateOf(displayVal.toString())
    }

    fun emitParams(
        newSoc: Float? = p.startSocOverride,
        newSpeed: CruisingSpeed = p.speed,
        newWeather: WeatherCondition = p.weather,
        newTier: ChargerSpeedTier = p.chargerTier,
        newNetwork: ChargerNetworkFilter = p.networkFilter,
        newBuffer: Int = p.arrivalBuffer,
        newChargeTo: Int = p.chargeToPercent,
        newOfflineMiles: Double = p.offlineTripMiles,
    ) {
        onUpdatePlannerParams(newSoc, newSpeed, newWeather, newTier, newNetwork, newBuffer, newChargeTo, newOfflineMiles)
    }

    val rangeEstimate = remember(startSoc, batteryKwh, speed, weather, arrivalBuffer) {
        EvJourneyPlanner.estimateRealWorldRange(
            currentSocPercent = startSoc.toDouble(),
            batteryCapacityKwh = batteryKwh,
            speed = speed,
            weather = weather,
            arrivalBufferPercent = arrivalBuffer,
        )
    }

    fun formatDist(miles: Int): String {
        return if (distanceUnit == DistanceUnit.KM) {
            "${(miles * 1.60934).roundToInt()} km"
        } else {
            "$miles mi"
        }
    }

    fun formatDetour(miles: Double): String {
        val value = if (distanceUnit == DistanceUnit.KM) miles * 1.60934 else miles
        val unit = if (distanceUnit == DistanceUnit.KM) "km" else "mi"
        return String.format(Locale.US, "%.1f %s off route", value, unit)
    }

    // 1. ABRP-Style Route Search Card (Primary Experience)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Route, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(
                            text = "EV Route Planner",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Real highways & DC fast chargers • 100% Free",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (state.routePlan != null) {
                    TextButton(onClick = onClearRoutePlan) {
                        Text("Clear")
                    }
                }
            }

            // Origin Field + 1-Tap GPS
            OutlinedTextField(
                value = originQuery,
                onValueChange = { text -> onUpdateOriginQuery(text) },
                label = { Text("From (Start)") },
                placeholder = { Text("Current GPS Location or city") },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = null,
                        tint = Color(0xFF00B87C),
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.isLocatingOrigin) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            IconButton(onClick = onUseCurrentLocationOrigin) {
                                Icon(
                                    imageVector = Icons.Rounded.MyLocation,
                                    contentDescription = "Use current GPS",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (originQuery.isNotBlank()) {
                            IconButton(onClick = {
                                onUpdateOriginQuery("")
                                onClearOriginSuggestions()
                            }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear origin", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            // Origin Autocomplete Dropdown
            if (state.originSuggestions.isNotEmpty()) {
                PlaceSuggestionsCard(
                    suggestions = state.originSuggestions,
                    onSelect = { place -> onSelectOrigin(place) },
                )
            }

            // Destination Field + Swap button
            OutlinedTextField(
                value = destinationQuery,
                onValueChange = { text -> onUpdateDestinationQuery(text) },
                label = { Text("To (Destination)") },
                placeholder = { Text("Search city, national park, or address…") },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onSwapEndpoints) {
                            Icon(Icons.Rounded.SwapVert, contentDescription = "Swap start & destination", modifier = Modifier.size(18.dp))
                        }
                        if (destinationQuery.isNotBlank()) {
                            IconButton(onClick = {
                                onUpdateDestinationQuery("")
                                onClearDestinationSuggestions()
                            }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear destination", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            // Destination Autocomplete Dropdown
            if (state.destinationSuggestions.isNotEmpty()) {
                PlaceSuggestionsCard(
                    suggestions = state.destinationSuggestions,
                    onSelect = { place -> onSelectDestination(place) },
                )
            }

            // Compact Starting SoC Slider + Preferred Network Filter
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (liveSoc != null && !hasEditedSoc) "Starting battery (live Bluelink)" else "Starting battery",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${startSoc.roundToInt()}% • ${formatDist(rangeEstimate.safeRangeToBufferMiles)} safe",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = startSoc,
                    onValueChange = { emitParams(newSoc = it) },
                    valueRange = 5f..100f,
                )
            }

            Text("Preferred Charger Network", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChargerNetworkFilter.entries.forEach { net ->
                    FilterChip(
                        selected = networkFilter == net,
                        onClick = {
                            val syncedTier = if (net == ChargerNetworkFilter.TESLA) {
                                ChargerSpeedTier.TESLA_400V
                            } else {
                                ChargerSpeedTier.FAST_800V
                            }
                            emitParams(newNetwork = net, newTier = syncedTier)
                        },
                        label = { Text(net.label) },
                    )
                }
            }

            state.routePlanError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            Button(
                onClick = onPlanAbrpRoute,
                enabled = !state.isPlanningRoute && destinationQuery.trim().length >= 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(100.dp),
            ) {
                if (state.isPlanningRoute) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Finding highway route & DC chargers…", fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Plan EV Route & Chargers", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // 2. ABRP Planned Route Results (Interactive Map + Summary + Real Charger Stop Timeline)
    state.routePlan?.let { plan ->
        AbrpRouteResultSection(
            plan = plan,
            darkMode = state.config.darkMode,
            formatDist = ::formatDist,
            formatDetour = ::formatDetour,
            onOpenFullRouteMaps = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(plan.googleMapsMultiStopUrl)))
                }
            },
            onNavigateToStop = { stop ->
                val uri = if (stop.isEstimatedZone) {
                    Uri.parse("geo:${stop.latitude},${stop.longitude}?q=DC+fast+EV+charger")
                } else {
                    val encoded = Uri.encode("${stop.stationName} ${stop.network}".trim())
                    Uri.parse("geo:${stop.latitude},${stop.longitude}?q=${stop.latitude},${stop.longitude}($encoded)")
                }
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            },
        )
    }

    // 3. Driving Conditions & Battery Targets Card (Speed + Weather in selected °C/°F + Buffer/Target)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Driving Conditions & Targets", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val effValue = if (distanceUnit == DistanceUnit.KM) {
                    rangeEstimate.effectiveMiPerKwh * 1.60934
                } else {
                    rangeEstimate.effectiveMiPerKwh
                }
                val effUnit = if (distanceUnit == DistanceUnit.KM) "km/kWh" else "mi/kWh"
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "${String.format(Locale.US, "%.1f", effValue)} $effUnit",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Text("Speed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CruisingSpeed.entries.forEach { option ->
                    val speedText = if (distanceUnit == DistanceUnit.KM) {
                        "${(option.mph * 1.60934).roundToInt()} km/h"
                    } else {
                        option.label
                    }
                    FilterChip(
                        selected = speed == option,
                        onClick = { emitParams(newSpeed = option) },
                        label = { Text(speedText) },
                    )
                }
            }

            Text(
                text = "Weather (${tempUnit.symbol})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WeatherCondition.entries.forEach { option ->
                    FilterChip(
                        selected = weather == option,
                        onClick = { emitParams(newWeather = option) },
                        label = { Text("${option.label} (${option.detailFor(tempUnit)})") },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Arrival Buffer", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(10, 15, 20).forEach { buf ->
                            FilterChip(
                                selected = arrivalBuffer == buf,
                                onClick = { emitParams(newBuffer = buf) },
                                label = { Text("≥$buf%") },
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Charge Stops To", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(80, 90).forEach { target ->
                            FilterChip(
                                selected = chargeToPercent == target,
                                onClick = { emitParams(newChargeTo = target) },
                                label = { Text("$target%") },
                            )
                        }
                    }
                }
            }
        }
    }

    // 4. Compact Real-World Range Summary + Collapsible 100% Offline Distance Estimator
    val plannerGradStart = MaterialTheme.colorScheme.primaryContainer
    val plannerGradEnd = MaterialTheme.colorScheme.secondaryContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(plannerGradStart, plannerGradEnd)))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Current Safe Range",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    )
                    Text(
                        text = formatDist(rangeEstimate.safeRangeToBufferMiles),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = "Leaves $arrivalBuffer% buffer • ${formatDist(rangeEstimate.currentRangeToZeroMiles)} to 0%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                    )
                }
                FilledTonalButton(
                    onClick = { showOfflineDistanceMode = !showOfflineDistanceMode },
                    shape = RoundedCornerShape(100.dp),
                ) {
                    Text(if (showOfflineDistanceMode) "Hide Offline" else "Offline Mode")
                }
            }

            if (showOfflineDistanceMode) {
                HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f))
                val enteredDistance = tripDistanceInput.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                val tripMiles = if (distanceUnit == DistanceUnit.KM) enteredDistance * 0.621371 else enteredDistance
                val offlinePlan = remember(tripMiles, startSoc, arrivalBuffer, chargeToPercent, batteryKwh, speed, weather, chargerTier) {
                    if (tripMiles >= 5.0) {
                        EvJourneyPlanner.planJourney(
                            tripDistanceMiles = tripMiles,
                            currentSocPercent = startSoc.toDouble(),
                            arrivalBufferPercent = arrivalBuffer,
                            chargeToPercent = chargeToPercent,
                            batteryCapacityKwh = batteryKwh,
                            speed = speed,
                            weather = weather,
                            chargerTier = chargerTier,
                        )
                    } else {
                        null
                    }
                }

                Text(
                    text = "Offline Distance Estimator (works with zero cell signal)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                OutlinedTextField(
                    value = tripDistanceInput,
                    onValueChange = { input ->
                        val cleaned = sanitizeDecimalInput(input)
                        tripDistanceInput = cleaned
                        cleaned.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { entered ->
                            val mi = if (distanceUnit == DistanceUnit.KM) entered * 0.621371 else entered
                            emitParams(newOfflineMiles = mi)
                        }
                    },
                    label = { Text("Trip distance (${distanceUnit.label})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TRIP_DISTANCE_PRESETS_MI.forEach { mi ->
                        val displayVal = if (distanceUnit == DistanceUnit.KM) (mi * 1.60934).roundToInt() else mi
                        FilterChip(
                            selected = tripDistanceInput == displayVal.toString(),
                            onClick = {
                                tripDistanceInput = displayVal.toString()
                                emitParams(newOfflineMiles = mi.toDouble())
                            },
                            label = { Text("$displayVal ${distanceUnit.label}") },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChargerSpeedTier.entries.forEach { tier ->
                        FilterChip(
                            selected = chargerTier == tier,
                            onClick = { emitParams(newTier = tier) },
                            label = { Text(tier.shortLabel) },
                        )
                    }
                }
                offlinePlan?.let { plan ->
                    Text(
                        text = if (plan.stops.isEmpty()) {
                            "0 stops needed • Total ${EvJourneyPlanner.formatDuration(plan.totalMinutes)} • Arrive ~${plan.arrivalSocPercent}%"
                        } else {
                            "${plan.stops.size} stop(s) • Charging ${EvJourneyPlanner.formatDuration(plan.estimatedChargeMinutes)} • Total ${EvJourneyPlanner.formatDuration(plan.totalMinutes)} • Arrive ~${plan.arrivalSocPercent}%"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceSuggestionsCard(
    suggestions: List<PlaceSuggestion>,
    onSelect: (PlaceSuggestion) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 2.dp,
    ) {
        Column {
            suggestions.forEachIndexed { index, place ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(place) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = place.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (place.subtitle.isNotBlank()) {
                            Text(
                                text = place.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (index < suggestions.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
    }
}

@Composable
private fun AbrpRouteResultSection(
    plan: AbrpRoutePlan,
    darkMode: com.bluewink.android.model.DarkModePreference,
    formatDist: (Int) -> String,
    formatDetour: (Double) -> String,
    onOpenFullRouteMaps: () -> Unit,
    onNavigateToStop: (RealChargingStop) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Interactive Route + Charger Stop Map
        RoutePlannerMapCard(
            plan = plan,
            darkMode = darkMode,
            onOpenInGoogleMaps = onOpenFullRouteMaps,
        )

        // ABRP Summary Strip
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                PlanStat(value = formatDist(plan.totalDistanceMiles.roundToInt()), label = "Distance")
                PlanStat(value = EvJourneyPlanner.formatDuration(plan.totalMinutes), label = "Total")
                PlanStat(
                    value = if (plan.stops.isEmpty()) "0" else "${plan.stops.size} (${EvJourneyPlanner.formatDuration(plan.chargeMinutes)})",
                    label = if (plan.stops.size == 1) "Stop" else "Stops",
                )
                PlanStat(value = "${plan.arrivalSocPercent}%", label = "Arrive")
            }
        }

        plan.warningMessage?.let { warn ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = warn,
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }

        // ABRP Step-by-Step Vertical Route Timeline
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Start Node
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF00B87C),
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("A", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(plan.origin.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Depart with ${plan.startSocPercent}% battery", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (plan.stops.isEmpty()) {
                    Row(
                        modifier = Modifier.padding(start = 38.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF00B87C))
                        Text(
                            text = "Direct drive • ${formatDist(plan.finalLegMiles)} (${EvJourneyPlanner.formatDuration(plan.finalLegMinutes)}) • No charging stops needed",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    plan.stops.forEach { stop ->
                        if (stop.legDistanceMiles > 0) {
                            Text(
                                text = "↓ Drive ${formatDist(stop.legDistanceMiles)} • ${EvJourneyPlanner.formatDuration(stop.legDriveMinutes)}",
                                modifier = Modifier.padding(start = 38.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFFF8F00),
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "${stop.stopNumber}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    val stopTitle = if (stop.isEstimatedZone && stop.atRouteMile > 0) {
                                        "${stop.stationName} (${formatDist(stop.atRouteMile)})"
                                    } else {
                                        stop.stationName
                                    }
                                    Text(
                                        text = stopTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val metaParts = buildList {
                                        add(stop.network)
                                        add("${stop.powerKw} kW")
                                        stop.stallCount?.let { add("$it stalls") }
                                        if (!stop.isEstimatedZone && stop.detourMiles >= 0.2) {
                                            add(formatDetour(stop.detourMiles))
                                        }
                                    }
                                    Text(
                                        text = metaParts.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "Arrive ${stop.arriveSocPercent}% → Charge to ${stop.departSocPercent}% (+${stop.energyAddedKwh.roundToInt()} kWh • ~${stop.chargeMinutes}m)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { onNavigateToStop(stop) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Navigation,
                                        contentDescription = "Navigate to charger stop",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "↓ Final leg ${formatDist(plan.finalLegMiles)} • ${EvJourneyPlanner.formatDuration(plan.finalLegMinutes)}",
                        modifier = Modifier.padding(start = 38.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Destination Node
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("B", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(plan.destination.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Arrive with ~${plan.arrivalSocPercent}% battery", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                FilledTonalButton(
                    onClick = onOpenFullRouteMaps,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(100.dp),
                ) {
                    Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (plan.stops.isEmpty()) {
                            "Send Route to Google Maps / Android Auto"
                        } else {
                            "Send Multi-Stop Route (${plan.stops.size} Stops) to Maps"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanStat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
        )
    }
}

// ============================================================================
// 2. AUTOMATIC TRIP LOG, EFFICIENCY & GAS SAVINGS
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripsSection(
    state: CarUiState,
    onUpdateWatchdogSettings: (WatchdogSettings) -> Unit,
    onAddManualTrip: (Double, Double?, Double?) -> Unit,
    onClearTrips: () -> Unit,
) {
    val summary = remember(state.tripHistory) { EvInsightsCalculator.summarizeTrips(state.tripHistory) }
    val distanceUnit = state.config.distanceUnit
    var showRatesSheet by remember { mutableStateOf(false) }
    var showManualTripSheet by remember { mutableStateOf(false) }
    var confirmClearTrips by remember { mutableStateOf(false) }

    // Savings & Efficiency Summary Hero
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Savings, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Text(
                        text = "Efficiency & Savings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                IconButton(onClick = { showRatesSheet = true }) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Edit electricity & gas rates",
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val distDisplay = if (distanceUnit == DistanceUnit.KM) {
                    "${(summary.totalMiles * 1.60934).roundToInt()} km"
                } else {
                    "${summary.totalMiles.roundToInt()} mi"
                }
                TripHeroStat(distDisplay, "Logged", MaterialTheme.colorScheme.onTertiaryContainer)
                val avgEffFormatted = summary.averageMiPerKwh?.let {
                    val v = if (distanceUnit == DistanceUnit.KM) it * 1.60934 else it
                    String.format(Locale.US, "%.1f", v)
                } ?: "—"
                val avgEffLabel = if (distanceUnit == DistanceUnit.KM) "Avg km/kWh" else "Avg mi/kWh"
                TripHeroStat(
                    avgEffFormatted,
                    avgEffLabel,
                    MaterialTheme.colorScheme.onTertiaryContainer,
                )
                TripHeroStat(
                    String.format(Locale.US, "$%.0f", summary.totalGasSavingsUsd),
                    "Saved vs Gas",
                    MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }

            Text(
                text = "Rates: ${String.format(Locale.US, "$%.2f/kWh", state.watchdogSettings.electricityRatePerKwh)} EV vs ${String.format(Locale.US, "$%.2f/gal", state.watchdogSettings.gasPricePerGallon)} gas",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    // Automated GPS Path Permission Hint (only shown if "Allow all the time" location is not yet granted)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasBgLocation by remember { mutableStateOf(BluetoothParkingHelper.hasBackgroundLocationPermission(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBgLocation = BluetoothParkingHelper.hasBackgroundLocationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (!hasBgLocation) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Boost Auto-Trip Accuracy",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        text = "Set Location to \"Allow all the time\" so Bluewink records exact road-by-road distance automatically while driving.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    )
                }
                FilledTonalButton(
                    onClick = {
                        val intent = Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        runCatching { context.startActivity(intent) }
                    },
                    shape = RoundedCornerShape(100.dp),
                ) {
                    Text("Enable")
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Recent Drives (${state.tripHistory.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        TextButton(onClick = { showManualTripSheet = true }) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Log Trip")
        }
    }

    if (state.tripHistory.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Timeline,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("No drives logged yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "Bluewink automatically logs each drive when your car's Bluetooth connects and disconnects.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    } else {
        state.tripHistory.take(15).forEach { trip ->
            TripItemCard(trip = trip, distanceUnit = distanceUnit)
        }
        TextButton(
            onClick = { confirmClearTrips = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Clear Trip Log")
        }
    }

    if (confirmClearTrips) {
        AlertDialog(
            onDismissRequest = { confirmClearTrips = false },
            title = { Text("Clear Trip Log?") },
            text = { Text("This permanently deletes your logged drives and savings history on this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearTrips = false
                        onClearTrips()
                    },
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearTrips = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showRatesSheet) {
        EnergyRatesBottomSheet(
            settings = state.watchdogSettings,
            onDismiss = { showRatesSheet = false },
            onSave = { updated ->
                onUpdateWatchdogSettings(updated)
                showRatesSheet = false
            },
        )
    }

    if (showManualTripSheet) {
        ManualTripBottomSheet(
            distanceUnit = distanceUnit,
            onDismiss = { showManualTripSheet = false },
            onSave = { miles, startSoc, endSoc ->
                onAddManualTrip(miles, startSoc, endSoc)
                showManualTripSheet = false
            },
        )
    }
}

@Composable
private fun TripHeroStat(value: String, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = color)
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.8f))
    }
}

@Composable
private fun TripItemCard(trip: TripRecord, distanceUnit: DistanceUnit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val distLabel = if (distanceUnit == DistanceUnit.KM) {
                    String.format(Locale.US, "%.1f km", trip.distanceMiles * 1.60934)
                } else {
                    String.format(Locale.US, "%.1f mi", trip.distanceMiles)
                }
                Text(
                    text = distLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                val socLine = if (trip.startSoc != null && trip.endSoc != null) {
                    "${trip.startSoc.roundToInt()}% → ${trip.endSoc.roundToInt()}% • "
                } else {
                    ""
                }
                val sourceParts = listOfNotNull(
                    trip.distanceSource.takeIf { it.isNotBlank() },
                    trip.efficiencySource?.takeIf { it.isNotBlank() },
                ).joinToString(" • ")
                val sourceTag = if (sourceParts.isNotBlank()) " • $sourceParts" else ""
                Text(
                    text = socLine + formatTripTimestamp(trip.endedAtMs) + sourceTag,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                trip.efficiencyMiPerKwh?.let { eff ->
                    val effVal = if (distanceUnit == DistanceUnit.KM) eff * 1.60934 else eff
                    val effUnit = if (distanceUnit == DistanceUnit.KM) "km/kWh" else "mi/kWh"
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = String.format(Locale.US, "%.1f %s", effVal, effUnit),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                trip.gasSavingsUsd?.let { saved ->
                    Text(
                        text = String.format(Locale.US, "Saved $%.2f", saved),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

// ============================================================================
// 3. 12V / ICCU HEALTH, SMART WATCHDOGS & MAINTENANCE TRACKER
// ============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HealthAndWatchdogsSection(
    state: CarUiState,
    onUpdateWatchdogSettings: (WatchdogSettings) -> Unit,
    onMarkMaintenanceDone: (String, Int) -> Unit,
) {
    val context = LocalContext.current
    val settings = state.watchdogSettings
    val distanceUnit = state.config.distanceUnit

    var hasNotifPerm by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasBtPerm by remember { mutableStateOf(BluetoothParkingHelper.hasBluetoothPermission(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                hasBtPerm = BluetoothParkingHelper.hasBluetoothPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val watchdogPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasNotifPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        hasBtPerm = BluetoothParkingHelper.hasBluetoothPermission(context)
    }
    val anyWatchdogActive = settings.lockWatchdogEnabled ||
        settings.chargeTargetAlertEnabled ||
        settings.twelveVoltAlertEnabled ||
        settings.autoTripLogEnabled
    val missingWatchdogPerms = anyWatchdogActive && (!hasNotifPerm || !hasBtPerm)
    val validCurrent12v = state.status?.twelveSoc?.takeIf { it in 1..100 }
    val currentlyParked = state.status?.engineOn != true
    val twelveVoltAnalysis = remember(state.twelveVoltHistory, validCurrent12v, settings.twelveVoltLowThreshold, currentlyParked) {
        EvInsightsCalculator.analyzeTwelveVoltHealth(
            samples = state.twelveVoltHistory,
            currentPercent = validCurrent12v,
            lowThreshold = settings.twelveVoltLowThreshold,
            currentlyParked = currentlyParked,
        )
    }

    // status.odometer is in config.distanceUnit; car.odometer fallback from Hyundai USA is always miles
    val odometerMiles = when {
        (state.status?.odometer ?: 0) > 0 -> {
            val statusOdo = state.status!!.odometer
            if (distanceUnit == DistanceUnit.KM) (statusOdo * 0.621371).roundToInt() else statusOdo
        }
        (state.car?.odometer ?: 0) > 0 -> state.car!!.odometer
        else -> 0
    }

    // 12V Battery & ICCU Health Card
    val healthContainer = when (twelveVoltAnalysis.status) {
        TwelveVoltHealthStatus.HEALTHY -> MaterialTheme.colorScheme.secondaryContainer
        TwelveVoltHealthStatus.WATCH -> MaterialTheme.colorScheme.tertiaryContainer
        TwelveVoltHealthStatus.ALERT -> MaterialTheme.colorScheme.errorContainer
    }
    val healthContent = when (twelveVoltAnalysis.status) {
        TwelveVoltHealthStatus.HEALTHY -> MaterialTheme.colorScheme.onSecondaryContainer
        TwelveVoltHealthStatus.WATCH -> MaterialTheme.colorScheme.onTertiaryContainer
        TwelveVoltHealthStatus.ALERT -> MaterialTheme.colorScheme.onErrorContainer
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = healthContainer),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = if (twelveVoltAnalysis.status == TwelveVoltHealthStatus.ALERT) {
                            Icons.Rounded.WarningAmber
                        } else {
                            Icons.Rounded.BatteryChargingFull
                        },
                        contentDescription = null,
                        tint = healthContent,
                    )
                    Text(
                        text = "12V & ICCU Health",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = healthContent,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = healthContent.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = twelveVoltAnalysis.latestPercent?.let { "$it% • ${twelveVoltAnalysis.status.label}" }
                            ?: "Waiting for car",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = healthContent,
                    )
                }
            }

            Text(
                text = twelveVoltAnalysis.summary,
                style = MaterialTheme.typography.bodySmall,
                color = healthContent.copy(alpha = 0.9f),
            )

            // 12V Trend Sparkline Chart
            if (state.twelveVoltHistory.size >= 2) {
                TwelveVoltSparkline(
                    samples = state.twelveVoltHistory.takeLast(24),
                    thresholdPercent = settings.twelveVoltLowThreshold,
                    lineColor = healthContent,
                    warningColor = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    // Smart Free Watchdogs Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "Free Smart Watchdogs",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (missingWatchdogPerms) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Allow Notifications & Bluetooth so watchdogs can alert you when you park or finish charging.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        FilledTonalButton(
                            onClick = {
                                val perms = buildList {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        add(Manifest.permission.BLUETOOTH_CONNECT)
                                    }
                                }.toTypedArray()
                                if (perms.isNotEmpty()) watchdogPermLauncher.launch(perms)
                            },
                        ) {
                            Text("Grant Watchdog Permissions", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            WatchdogToggleRow(
                title = "Forgot-to-Lock & Open-Door Alert",
                subtitle = "Checks 2.5 min after parking if doors/trunk/frunk were left open or unlocked",
                checked = settings.lockWatchdogEnabled,
                onCheckedChange = { onUpdateWatchdogSettings(settings.copy(lockWatchdogEnabled = it)) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            WatchdogToggleRow(
                title = "Charge Target & Idle-Fee Guard",
                subtitle = "Alerts when hitting your target % or if charging stops unexpectedly",
                checked = settings.chargeTargetAlertEnabled,
                onCheckedChange = {
                    onUpdateWatchdogSettings(
                        settings.copy(
                            chargeTargetAlertEnabled = it,
                            chargeFaultAlertEnabled = it,
                        ),
                    )
                },
            )
            if (settings.chargeTargetAlertEnabled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CHARGE_TARGET_OPTIONS.forEach { pct ->
                        FilterChip(
                            selected = settings.chargeTargetPercent == pct,
                            onClick = { onUpdateWatchdogSettings(settings.copy(chargeTargetPercent = pct)) },
                            label = { Text("Alert at $pct%") },
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            WatchdogToggleRow(
                title = "12V & ICCU Low-Voltage Alert",
                subtitle = "Warns early if 12V drops to ${settings.twelveVoltLowThreshold}% or falls rapidly while parked",
                checked = settings.twelveVoltAlertEnabled,
                onCheckedChange = { onUpdateWatchdogSettings(settings.copy(twelveVoltAlertEnabled = it)) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            WatchdogToggleRow(
                title = "Auto-Log Drives on Bluetooth",
                subtitle = "Records miles, real mi/kWh, and gas savings automatically",
                checked = settings.autoTripLogEnabled,
                onCheckedChange = { onUpdateWatchdogSettings(settings.copy(autoTripLogEnabled = it)) },
            )
        }
    }

    // Maintenance & Tire Rotation Tracker Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Build, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "IONIQ 5 Maintenance",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (odometerMiles > 0) {
                    val displayOdo = if (distanceUnit == DistanceUnit.KM) {
                        (odometerMiles * 1.60934).roundToInt()
                    } else {
                        odometerMiles
                    }
                    Text(
                        text = "${NumberFormat.getIntegerInstance().format(displayOdo)} ${distanceUnit.label}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            state.maintenanceItems.forEachIndexed { idx, item ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                MaintenanceRow(
                    item = item,
                    currentOdometerMiles = odometerMiles,
                    distanceUnit = distanceUnit,
                    onMarkDone = { onMarkMaintenanceDone(item.id, odometerMiles) },
                )
            }
        }
    }
}

@Composable
private fun TwelveVoltSparkline(
    samples: List<TwelveVoltSample>,
    thresholdPercent: Int,
    lineColor: Color,
    warningColor: Color,
) {
    val minVal = (samples.minOf { it.percent }.coerceAtMost(thresholdPercent) - 5).coerceAtLeast(40)
    val maxVal = 100

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(lineColor.copy(alpha = 0.08f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        val span = (maxVal - minVal).coerceAtLeast(1).toFloat()
        fun yFor(pct: Int): Float = size.height * (1f - ((pct - minVal).coerceIn(0, maxVal - minVal) / span))

        // Threshold dashed line
        val warnY = yFor(thresholdPercent)
        drawLine(
            color = warningColor.copy(alpha = 0.55f),
            start = Offset(0f, warnY),
            end = Offset(size.width, warnY),
            strokeWidth = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
        )

        val stepX = if (samples.size > 1) size.width / (samples.size - 1) else size.width
        val path = Path()
        samples.forEachIndexed { i, sample ->
            val pt = Offset(i * stepX, yFor(sample.percent))
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(
                width = 2.5.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        // Latest reading dot
        val lastPt = Offset((samples.size - 1) * stepX, yFor(samples.last().percent))
        drawCircle(color = lineColor, radius = 4.dp.toPx(), center = lastPt)
    }
}

@Composable
private fun WatchdogToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MaintenanceRow(
    item: MaintenanceItem,
    currentOdometerMiles: Int,
    distanceUnit: DistanceUnit,
    onMarkDone: () -> Unit,
) {
    val eval = remember(item, currentOdometerMiles) {
        EvInsightsCalculator.evaluateMaintenanceItem(item, currentOdometerMiles)
    }
    val fmt = remember { NumberFormat.getIntegerInstance() }
    fun fmtDist(miles: Int): String {
        val converted = if (distanceUnit == DistanceUnit.KM) (miles * 1.60934).roundToInt() else miles
        return "${fmt.format(converted)} ${distanceUnit.label}"
    }
    val statusColor = when (eval.urgency) {
        MaintenanceUrgency.OK -> MaterialTheme.colorScheme.primary
        MaintenanceUrgency.DUE_SOON -> MaterialTheme.colorScheme.tertiary
        MaintenanceUrgency.OVERDUE -> MaterialTheme.colorScheme.error
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                val dueLabel = when {
                    currentOdometerMiles <= 0 -> "Every ${fmtDist(item.intervalMiles)}"
                    eval.milesRemaining <= 0 -> "Overdue by ${fmtDist(-eval.milesRemaining)} (due at ${fmtDist(eval.nextDueOdometer)})"
                    else -> "Due in ${fmtDist(eval.milesRemaining)} (at ${fmtDist(eval.nextDueOdometer)})"
                }
                Text(dueLabel, style = MaterialTheme.typography.bodySmall, color = statusColor, fontWeight = FontWeight.Medium)
            }
            TextButton(
                onClick = onMarkDone,
                enabled = currentOdometerMiles > 0,
            ) {
                Text("Mark Done")
            }
        }
        if (currentOdometerMiles > 0) {
            LinearProgressIndicator(
                progress = { eval.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(100.dp)),
                color = statusColor,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EnergyRatesBottomSheet(
    settings: WatchdogSettings,
    onDismiss: () -> Unit,
    onSave: (WatchdogSettings) -> Unit,
) {
    var elecRate by remember { mutableStateOf(String.format(Locale.US, "%.2f", settings.electricityRatePerKwh)) }
    var gasPrice by remember { mutableStateOf(String.format(Locale.US, "%.2f", settings.gasPricePerGallon)) }
    var packKwh by remember { mutableStateOf(String.format(Locale.US, "%.1f", settings.batteryCapacityKwh)) }
    var hvacMode by remember { mutableStateOf(settings.hvacMode) }
    var fanSpeed by remember { mutableFloatStateOf(settings.hvacFanSpeed.coerceIn(1, 8).toFloat()) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Energy Rates & Climate (HVAC)", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = "Typical A/C / Heating & fan speed used to estimate cabin HVAC draw on short drives (longer drives also blend real Bluelink battery % drop).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Climate Mode", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HvacClimateMode.entries.forEach { mode ->
                    FilterChip(
                        selected = hvacMode == mode,
                        onClick = { hvacMode = mode },
                        label = { Text(mode.label) },
                    )
                }
            }
            if (hvacMode != HvacClimateMode.OFF) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Typical Blower Fan Speed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Level ${fanSpeed.roundToInt()} / 8", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = fanSpeed,
                        onValueChange = { fanSpeed = it },
                        valueRange = 1f..8f,
                        steps = 6,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            OutlinedTextField(
                value = elecRate,
                onValueChange = { elecRate = it },
                label = { Text("Electricity rate ($ / kWh)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = gasPrice,
                onValueChange = { gasPrice = it },
                label = { Text("Local gas price ($ / gallon)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = packKwh,
                onValueChange = { packKwh = it },
                label = { Text("Battery size (kWh gross, IONIQ 5 = 77.4)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    onSave(
                        settings.copy(
                            electricityRatePerKwh = elecRate.toDoubleOrNull()?.coerceIn(0.01, 2.0) ?: settings.electricityRatePerKwh,
                            gasPricePerGallon = gasPrice.toDoubleOrNull()?.coerceIn(1.0, 15.0) ?: settings.gasPricePerGallon,
                            batteryCapacityKwh = packKwh.toDoubleOrNull()?.coerceIn(30.0, 150.0) ?: settings.batteryCapacityKwh,
                            hvacMode = hvacMode,
                            hvacFanSpeed = fanSpeed.roundToInt().coerceIn(1, 8),
                        ),
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(100.dp),
            ) {
                Text("Save Settings", fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualTripBottomSheet(
    distanceUnit: DistanceUnit,
    onDismiss: () -> Unit,
    onSave: (Double, Double?, Double?) -> Unit,
) {
    var distance by remember { mutableStateOf("") }
    var startSoc by remember { mutableStateOf("") }
    var endSoc by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Log a Trip", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = distance,
                onValueChange = { distance = sanitizeDecimalInput(it) },
                label = { Text("Distance (${distanceUnit.label})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = startSoc,
                    onValueChange = { startSoc = it.filter(Char::isDigit) },
                    label = { Text("Start % (opt)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = endSoc,
                    onValueChange = { endSoc = it.filter(Char::isDigit) },
                    label = { Text("End % (opt)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Button(
                onClick = {
                    val raw = distance.toDoubleOrNull() ?: return@Button
                    val miles = if (distanceUnit == DistanceUnit.KM) raw * 0.621371 else raw
                    if (miles > 0.0) {
                        onSave(
                            miles,
                            startSoc.toDoubleOrNull()?.coerceIn(0.0, 100.0),
                            endSoc.toDoubleOrNull()?.coerceIn(0.0, 100.0),
                        )
                    }
                },
                enabled = (distance.toDoubleOrNull() ?: 0.0) > 0.0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(100.dp),
            ) {
                Text("Save Trip", fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun sanitizeDecimalInput(raw: String): String {
    var dotSeen = false
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        when {
            ch.isDigit() -> sb.append(ch)
            ch == '.' && !dotSeen -> {
                dotSeen = true
                sb.append(ch)
            }
        }
    }
    return sb.toString()
}

private fun formatTripTimestamp(epochMs: Long): String {
    return runCatching {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMs))
    }.getOrDefault("")
}
