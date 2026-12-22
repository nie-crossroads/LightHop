package com.lighthop.app.ui

import android.net.Uri
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lighthop.app.ui.apps.AppDetailRoute
import com.lighthop.app.ui.apps.AppsRoute
import com.lighthop.app.ui.guide.ServiceGuideRoute
import com.lighthop.app.ui.history.HistoryRoute
import com.lighthop.app.ui.home.HomeRoute
import com.lighthop.app.ui.settings.PrivacyRoute
import com.lighthop.app.ui.settings.SettingsRoute
import com.lighthop.app.ui.settings.SupportRoute
import com.lighthop.app.ui.stats.StatsRoute
import com.lighthop.app.ui.theme.LightHopPalette

private object Routes {
    const val HOME = "home"
    const val APPS = "apps"
    const val STATS = "stats"
    const val GUIDE = "guide"
    const val SETTINGS = "settings"
    const val PRIVACY = "privacy"
    const val SUPPORT = "support"
    const val HISTORY = "history"
    const val DETAIL = "detail/{pkg}"

    fun detail(pkg: String): String = "detail/${Uri.encode(pkg)}"

}

private data class BottomItem(val route: String, val label: String, val icon: ImageVector)

private val BOTTOM_ITEMS = listOf(
    BottomItem(Routes.HOME, "首页", Icons.Filled.Home),
    BottomItem(Routes.APPS, "应用", Icons.Filled.Apps),
    BottomItem(Routes.STATS, "统计", Icons.Filled.BarChart)
)

@Composable
fun LightHopApp() {
    val vm: AppViewModel = viewModel()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isTab = BOTTOM_ITEMS.any { it.route == currentRoute }
    val snackbarHostState = remember { SnackbarHostState() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refreshPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun openTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = LightHopPalette.Background,
        contentColor = LightHopPalette.Text,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = LightHopPalette.Raised,
                    contentColor = LightHopPalette.Text
                )
            }
        },
        bottomBar = {
            if (isTab) {
                LightHopBottomBar(
                    currentRoute = currentRoute,
                    onSelect = { route -> openTab(route) }
                )
            }
        }
    ) { inner ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
        ) {
            composable(Routes.HOME) {
                HomeRoute(
                    vm = vm,
                    onOpenGuide = { navController.navigate(Routes.GUIDE) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenApps = { openTab(Routes.APPS) },
                    onOpenStats = { openTab(Routes.STATS) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenDetail = { pkg -> navController.navigate(Routes.detail(pkg)) }
                )
            }
            composable(Routes.APPS) {
                AppsRoute(
                    vm = vm,
                    onOpenDetail = { pkg -> navController.navigate(Routes.detail(pkg)) }
                )
            }
            composable(Routes.STATS) {
                StatsRoute(
                    vm = vm,
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenDetail = { pkg -> navController.navigate(Routes.detail(pkg)) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                )
            }
            composable(Routes.GUIDE) {
                ServiceGuideRoute(vm = vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                SettingsRoute(
                    vm = vm,
                    onBack = { navController.popBackStack() },
                    onOpenGuide = { navController.navigate(Routes.GUIDE) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenPrivacy = { navController.navigate(Routes.PRIVACY) },
                    onOpenSupport = { navController.navigate(Routes.SUPPORT) },
                    onOpenApps = { openTab(Routes.APPS) }
                )
            }
            composable(Routes.PRIVACY) {
                PrivacyRoute(onBack = { navController.popBackStack() })
            }
            composable(Routes.SUPPORT) {
                SupportRoute(onBack = { navController.popBackStack() })
            }
            composable(Routes.HISTORY) {
                HistoryRoute(
                    vm = vm,
                    onOpenDetail = { pkg -> navController.navigate(Routes.detail(pkg)) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                route = Routes.DETAIL,
                arguments = listOf(navArgument("pkg") { type = NavType.StringType })
            ) { entry ->
                val pkg = entry.arguments?.getString("pkg").orEmpty()
                AppDetailRoute(
                    vm = vm,
                    packageName = pkg,
                    onBack = { navController.popBackStack() },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                )
            }
        }
    }
}

@Composable
private fun LightHopBottomBar(currentRoute: String?, onSelect: (String) -> Unit) {
    Column {
        HorizontalDivider(color = LightHopPalette.Rule, thickness = 0.6.dp)
        NavigationBar(
            containerColor = LightHopPalette.Background,
            tonalElevation = 0.dp
        ) {
            BOTTOM_ITEMS.forEach { item ->
                val selected = currentRoute == item.route
                val tint = if (selected) LightHopPalette.Primary else LightHopPalette.Muted
                Column(
                    modifier = Modifier.weight(1f).heightIn(min = 80.dp)
                        .selectable(
                            selected = selected,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab
                        ) { onSelect(item.route) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
                ) {
                    Icon(imageVector = item.icon, contentDescription = null, tint = tint)
                    Text(text = item.label, fontSize = 12.sp, color = tint)
                }
            }
        }
    }
}
