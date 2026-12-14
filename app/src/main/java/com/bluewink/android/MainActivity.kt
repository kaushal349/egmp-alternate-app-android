package com.bluewink.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.bluewink.android.insights.WatchdogNotificationHelper
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.parking.ParkingNotificationHelper
import com.bluewink.android.ui.screens.CommandsScreen
import com.bluewink.android.ui.screens.DriveScreen
import com.bluewink.android.ui.screens.ParkingScreen
import com.bluewink.android.ui.screens.SettingsScreen
import com.bluewink.android.ui.screens.StatusScreen
import com.bluewink.android.ui.theme.BluewinkTheme
import com.bluewink.android.viewmodel.CarViewModel

class MainActivity : ComponentActivity() {
    private val pendingTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleTabIntent(intent)
        }
        enableEdgeToEdge()
        setContent {
            BluewinkApp(
                requestedTab = pendingTab.value,
                onTabRequestHandled = { pendingTab.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTabIntent(intent)
    }

    private fun handleTabIntent(intent: Intent?) {
        val tab = intent?.getStringExtra(ParkingNotificationHelper.EXTRA_OPEN_TAB)
        if (!tab.isNullOrBlank()) {
            pendingTab.value = tab
            intent.removeExtra(ParkingNotificationHelper.EXTRA_OPEN_TAB)
        }
    }
}

private enum class NavTab(val route: String, val label: String, val icon: ImageVector) {
    STATUS("status", "Status", Icons.Rounded.DirectionsCar),
    PARKING("parking", "Parking", Icons.Rounded.LocalParking),
    DRIVE("drive", "Drive", Icons.Rounded.Route),
    COMMANDS("commands", "Controls", Icons.Rounded.Tune),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluewinkApp(
    requestedTab: String? = null,
    onTabRequestHandled: () -> Unit = {},
    viewModel: CarViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val state by viewModel.uiState.collectAsState()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: NavTab.STATUS.route
    val currentTab = NavTab.entries.firstOrNull { it.route == currentRoute } ?: NavTab.STATUS
    var requestedDriveSection by remember { mutableStateOf<Int?>(null) }

    fun navigateTo(tab: NavTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(requestedTab) {
        when (requestedTab) {
            ParkingNotificationHelper.TAB_PARKING -> {
                viewModel.reloadParkingFromStorage()
                navigateTo(NavTab.PARKING)
                onTabRequestHandled()
            }
            WatchdogNotificationHelper.TAB_DRIVE -> {
                viewModel.reloadParkingFromStorage()
                requestedDriveSection = 0
                navigateTo(NavTab.DRIVE)
                onTabRequestHandled()
            }
            WatchdogNotificationHelper.TAB_DRIVE_HEALTH -> {
                viewModel.reloadParkingFromStorage()
                requestedDriveSection = 2
                navigateTo(NavTab.DRIVE)
                onTabRequestHandled()
            }
            WatchdogNotificationHelper.TAB_STATUS -> {
                viewModel.reloadParkingFromStorage()
                navigateTo(NavTab.STATUS)
                onTabRequestHandled()
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onAppForegroundChanged(true)
                Lifecycle.Event.ON_RESUME -> viewModel.reloadParkingFromStorage()
                Lifecycle.Event.ON_STOP -> viewModel.onAppForegroundChanged(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onAppForegroundChanged(false)
        }
    }

    val systemDark = isSystemInDarkTheme()
    val isDark = when (state.config.darkMode) {
        DarkModePreference.SYSTEM -> systemDark
        DarkModePreference.LIGHT -> false
        DarkModePreference.DARK -> true
    }
    val activity = LocalContext.current as? ComponentActivity
    DisposableEffect(isDark) {
        val lightScrim = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)
        activity?.enableEdgeToEdge(
            statusBarStyle = if (isDark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, lightScrim)
            },
            navigationBarStyle = if (isDark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, lightScrim)
            },
        )
        onDispose {}
    }

    BluewinkTheme(
        appTheme = state.config.theme,
        darkMode = state.config.darkMode,
    ) {
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = if (currentTab == NavTab.STATUS) "Bluewink" else currentTab.label,
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
        bottomBar = {
            FloatingPillBottomBar(
                currentRoute = currentRoute,
                hasActiveParkedSpot = state.activeParkedSpot != null,
                onSelectTab = { navigateTo(it) },
            )
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = NavTab.STATUS.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(NavTab.STATUS.route) {
                StatusScreen(
                    state = state,
                    onRefresh = { viewModel.refreshStatus(forceWake = true, includeLocation = true, fromPullToRefresh = true) },
                    onWakeVehicle = { viewModel.refreshStatus(forceWake = true, includeLocation = true) },
                    onOpenSettings = { navigateTo(NavTab.SETTINGS) },
                    onOpenParking = { navigateTo(NavTab.PARKING) },
                    onTryDemo = { viewModel.startDemoMode() },
                )
            }
            composable(NavTab.PARKING.route) {
                ParkingScreen(
                    state = state,
                    onSaveSpotNow = { viewModel.saveCurrentLocationAsParkedSpot() },
                    onSaveBluelinkSpot = { viewModel.saveBluelinkLocationAsParkedSpot() },
                    onUpdateDetails = { floor, note -> viewModel.updateParkedSpotDetails(floor, note) },
                    onAttachPhoto = { viewModel.attachParkingPhoto(it) },
                    onSetTimer = { viewModel.setParkingTimer(it) },
                    onMarkReturned = { viewModel.markReturnedToCar() },
                    onRestoreHistorySpot = { viewModel.restoreSpotFromHistory(it) },
                    onClearHistory = { viewModel.clearParkingHistory() },
                    onUpdateSettings = { viewModel.updateParkingSettings(it) },
                    onClearMessage = { viewModel.clearParkingMessage() },
                )
            }
            composable(NavTab.DRIVE.route) {
                DriveScreen(
                    state = state,
                    requestedSectionIndex = requestedDriveSection,
                    onSectionRequestHandled = { requestedDriveSection = null },
                    onUpdateWatchdogSettings = { viewModel.updateWatchdogSettings(it) },
                    onMarkMaintenanceDone = { id, odo -> viewModel.markMaintenanceCompleted(id, odo) },
                    onAddManualTrip = { dist, startSoc, endSoc -> viewModel.addManualTrip(dist, startSoc, endSoc) },
                    onClearTrips = { viewModel.clearTripHistory() },
                    onUpdateOriginQuery = { viewModel.updatePlannerOriginQuery(it) },
                    onSelectOrigin = { viewModel.selectPlannerOrigin(it) },
                    onUpdateDestinationQuery = { viewModel.updatePlannerDestinationQuery(it) },
                    onSelectDestination = { viewModel.selectPlannerDestination(it) },
                    onSwapEndpoints = { viewModel.swapPlannerEndpoints() },
                    onClearOriginSuggestions = { viewModel.clearOriginSuggestions() },
                    onClearDestinationSuggestions = { viewModel.clearDestinationSuggestions() },
                    onUseCurrentLocationOrigin = { viewModel.useCurrentLocationAsOrigin() },
                    onUpdatePlannerParams = { soc, spd, wth, tier, net, buf, chg, offlineMi ->
                        viewModel.updatePlannerParams(soc, spd, wth, tier, net, buf, chg, offlineMi)
                    },
                    onPlanAbrpRoute = { viewModel.planAbrpRoute() },
                    onClearRoutePlan = { viewModel.clearRoutePlan() },
                )
            }
            composable(NavTab.COMMANDS.route) {
                CommandsScreen(
                    state = state,
                    onOpenSettings = { navigateTo(NavTab.SETTINGS) },
                    onLock = { viewModel.sendLock() },
                    onUnlock = { viewModel.sendUnlock() },
                    onStartCharge = { viewModel.sendStartCharge() },
                    onStopCharge = { viewModel.sendStopCharge() },
                    onUpdateClimate = { viewModel.updateClimateSettings(it) },
                    onStartClimate = { viewModel.sendClimateOn(it) },
                    onStopClimate = { viewModel.sendClimateOff() },
                    onSetChargeLimit = { viewModel.sendSetChargeLimit(it) },
                    onFlashLights = { viewModel.sendFlashLights() },
                    onHornAndLights = { viewModel.sendHornAndLights() },
                    onClearFeedback = { viewModel.clearCommandFeedback() },
                )
            }
            composable(NavTab.SETTINGS.route) {
                SettingsScreen(
                    state = state,
                    onConnect = { viewModel.connect(it, forceFreshLogin = true) },
                    onStartDemo = { viewModel.startDemoMode() },
                    onSelectCar = { viewModel.selectCar(it) },
                    onSwitchVehicle = { viewModel.switchVehicle() },
                    onUpdatePreferences = { t, d -> viewModel.updatePreferences(t, d) },
                    onUpdateTheme = { theme, mode -> viewModel.updateTheme(theme, mode) },
                    onUpdateLicensePlate = { viewModel.updateLicensePlate(it) },
                    onExportBackup = { pass -> viewModel.buildEncryptedBackup(pass) },
                    onRestoreBackup = { raw, pass -> viewModel.restoreFromEncryptedBackup(raw, pass) },
                    onResetAll = { viewModel.disconnectAndReset() },
                )
            }
        }
    }
    }
}

@Composable
private fun FloatingPillBottomBar(
    currentRoute: String,
    hasActiveParkedSpot: Boolean,
    onSelectTab: (NavTab) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(100.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavTab.entries.forEach { tab ->
                    val selected = currentRoute == tab.route
                    val showParkedDot = tab == NavTab.PARKING && hasActiveParkedSpot && !selected
                    Surface(
                        modifier = Modifier
                            .then(if (selected) Modifier.weight(1f, fill = false) else Modifier)
                            .animateContentSize()
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(100.dp))
                            .clickable { onSelectTab(tab) },
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (selected) 13.dp else 10.dp,
                                vertical = 10.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Box {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(21.dp),
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                if (showParkedDot) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 3.dp, y = (-2).dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF00C896)),
                                    )
                                }
                            }
                            if (selected) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
