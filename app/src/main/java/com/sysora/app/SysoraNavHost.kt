package com.sysora.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.LocalSnackbar
import com.sysora.app.core.design.Navigator
import com.sysora.app.features.applications.AppDetailScreen
import com.sysora.app.features.applications.AppsScreen
import com.sysora.app.features.battery.BatteryScreen
import com.sysora.app.features.cpu.CpuScreen
import com.sysora.app.features.dashboard.DashboardScreen
import com.sysora.app.features.diagnostics.DiagnosticsScreen
import com.sysora.app.features.gpu.GpuScreen
import com.sysora.app.features.kernel.KernelScreen
import com.sysora.app.features.memory.MemoryScreen
import com.sysora.app.features.network.NetworkScreen
import com.sysora.app.features.performance.PerformanceScreen
import com.sysora.app.features.profiles.CompareScreen
import com.sysora.app.features.profiles.ProfileEditorScreen
import com.sysora.app.features.profiles.ProfilesScreen
import com.sysora.app.features.settings.AboutScreen
import com.sysora.app.features.settings.HistoryScreen
import com.sysora.app.features.settings.LicensesScreen
import com.sysora.app.features.settings.SettingsScreen
import com.sysora.app.features.storage.StorageScreen
import com.sysora.app.features.system.DeviceScreen
import com.sysora.app.features.system.SystemScreen

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    DASHBOARD("dashboard", "Dashboard", Icons.Rounded.Dashboard),
    PERFORMANCE("performance", "Performance", Icons.Rounded.Speed),
    SYSTEM("system", "System", Icons.Rounded.Smartphone),
    APPS("apps", "Apps", Icons.Rounded.Apps),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
}

/** Which tab a secondary destination belongs to, for the selected state of the navigation bar. */
private fun tabOf(route: String?): Tab {
    val r = route?.substringBefore('/') ?: return Tab.DASHBOARD
    Tab.entries.firstOrNull { it.route == r }?.let { return it }
    return when (r) {
        "cpu", "gpu", "memory", "profiles", "profile", "compare", "diagnostics" -> Tab.PERFORMANCE
        "kernel", "battery", "storage", "network", "device" -> Tab.SYSTEM
        "app" -> Tab.APPS
        else -> Tab.SETTINGS
    }
}

@Composable
fun SysoraNavHost() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = tabOf(entry?.destination?.route)
    val snackbar = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    val navigator = remember(nav) {
        Navigator(go = { nav.navigate(it) { launchSingleTop = true } }, back = { nav.popBackStack() })
    }

    CompositionLocalProvider(LocalNavigator provides navigator, LocalSnackbar provides snackbar) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                Tab.entries.forEach { tab ->
                    item(
                        selected = tab == current,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            // Tapping the tab you're on returns to its top-level screen.
                            if (tab == current) nav.popBackStack(tab.route, inclusive = false)
                            else nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            },
        ) {
            Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0)) { _ ->
                NavHost(nav, startDestination = Tab.DASHBOARD.route, modifier = Modifier) {
                    composable("dashboard") { DashboardScreen() }
                    composable("performance") { PerformanceScreen() }
                    composable("system") { SystemScreen() }
                    composable("apps") { AppsScreen() }
                    composable("settings") { SettingsScreen() }
                    composable("cpu") { CpuScreen() }
                    composable("gpu") { GpuScreen() }
                    composable("memory") { MemoryScreen() }
                    composable("storage") { StorageScreen() }
                    composable("network") { NetworkScreen() }
                    composable("kernel") { KernelScreen() }
                    composable("battery") { BatteryScreen() }
                    composable("diagnostics") { DiagnosticsScreen() }
                    composable("device") { DeviceScreen() }
                    composable("profiles") { ProfilesScreen() }
                    composable("profile/{id}") { ProfileEditorScreen(it.arguments?.getString("id")?.toLongOrNull()) }
                    composable("compare") { CompareScreen() }
                    composable("history") { HistoryScreen() }
                    composable("licenses") { LicensesScreen() }
                    composable("about") { AboutScreen() }
                    composable("app/{pkg}") { AppDetailScreen(it.arguments?.getString("pkg").orEmpty()) }
                }
            }
        }
    }
}
