package com.lighthop.app.ui

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.lighthop.app.ui.guide.ServiceGuideScreen
import com.lighthop.app.ui.home.HomeRoute

private object Routes {
    const val HOME = "home"
    const val GUIDE = "service_guide"
}

@Composable
fun LightHopApp() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeRoute(onOpenGuide = { navController.navigate(Routes.GUIDE) })
        }
        composable(Routes.GUIDE) {
            ServiceGuideScreen(onBack = { navController.popBackStack() })
        }
    }
}
