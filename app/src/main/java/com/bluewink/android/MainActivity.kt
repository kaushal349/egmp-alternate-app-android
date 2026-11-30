package com.bluewink.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.ui.screens.CommandsScreen
import com.bluewink.android.ui.screens.SettingsScreen
import com.bluewink.android.ui.screens.StatusScreen
import com.bluewink.android.ui.theme.BluewinkTheme
import com.bluewink.android.viewmodel.CarViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BluewinkApp()
        }
    }
}

private enum class NavTab(val route: String, val label: String, val icon: ImageVector) {
    STATUS("status", "Status", Icons.Rounded.DirectionsCar),
    COMMANDS("commands", "Commands", Icons.Rounded.Tune),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluewinkApp(viewModel: CarViewModel = viewModel()) {
    val navController = rememberNavController()
    val state by viewModel.uiState.collectAsState()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: NavTab.STATUS.route
    val currentTab = NavTab.entries.firstOrNull { it.route == currentRoute } ?: NavTab.STATUS

    fun navigateTo(tab: NavTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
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
        activity?.enableEdgeToEdge(
            statusBarStyle = if (isDark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            },
            navigationBarStyle = if (isDark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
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
            NavigationBar {
                NavTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = { navigateTo(tab) },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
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
                    onRefresh = { viewModel.refreshStatus(forceWake = false) },
                    onWakeVehicle = { viewModel.refreshStatus(forceWake = true, includeLocation = true) },
                    onOpenSettings = { navigateTo(NavTab.SETTINGS) },
                    onTryDemo = { viewModel.startDemoMode() },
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
                    onResetAll = { viewModel.disconnectAndReset() },
                )
            }
        }
    }
    }
}
