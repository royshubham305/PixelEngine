package com.pixelengine.ui.navigation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.pixelengine.ui.screens.AnalysisScreen
import com.pixelengine.ui.screens.BatchScreen
import com.pixelengine.ui.screens.CleanScreen
import com.pixelengine.ui.screens.EngineLabScreen
import com.pixelengine.ui.screens.GalleryScreen
import com.pixelengine.ui.screens.HomeScreen
import com.pixelengine.ui.screens.ResultScreen
import com.pixelengine.ui.screens.SettingsScreen
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.SurfaceCard
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.viewmodel.AppViewModel

object Routes {
    const val HOME = "home"
    const val ANALYSIS = "analysis"
    const val RESULT = "result"
    const val LAB = "lab"
    const val BATCH = "batch"
    const val GALLERY = "gallery"
    const val SETTINGS = "settings"
    const val CLEAN = "clean"

    val tabs = listOf(HOME, LAB, BATCH, GALLERY, SETTINGS)
}

private data class TabSpec(val route: String, val label: String, val icon: ImageVector)

private val tabSpecs = listOf(
    TabSpec(Routes.HOME, "Home", Icons.Outlined.Home),
    TabSpec(Routes.LAB, "Lab", Icons.Outlined.Science),
    TabSpec(Routes.BATCH, "Batch", Icons.Outlined.Layers),
    TabSpec(Routes.GALLERY, "Gallery", Icons.Outlined.PhotoLibrary),
    TabSpec(Routes.SETTINGS, "Settings", Icons.Outlined.Settings)
)

@Composable
fun AppNav(vm: AppViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.tabs

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                PeBottomBar(currentRoute = currentRoute, navController = navController)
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
                HomeScreen(
                    vm = vm,
                    onAnalysisRequested = { navController.navigate(Routes.ANALYSIS) },
                    onOpenClean = { navController.navigate(Routes.CLEAN) { launchSingleTop = true } },
                    onOpenLab = { navController.switchTab(Routes.LAB) },
                    onOpenBatch = { navController.switchTab(Routes.BATCH) },
                    onOpenGallery = { navController.switchTab(Routes.GALLERY) }
                )
            }
            composable(Routes.ANALYSIS) {
                AnalysisScreen(
                    vm = vm,
                    onBack = { navController.popBackStack() },
                    onOpenResult = {
                        vm.openResult()
                        navController.navigate(Routes.RESULT)
                    }
                )
            }
            composable(Routes.RESULT) {
                ResultScreen(vm = vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.CLEAN) {
                CleanScreen(vm = vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.LAB) {
                EngineLabScreen(vm = vm)
            }
            composable(Routes.BATCH) {
                BatchScreen(vm = vm, onOpenAnalysis = {
                    navController.navigate(Routes.ANALYSIS) { launchSingleTop = true }
                })
            }
            composable(Routes.GALLERY) {
                GalleryScreen(vm = vm)
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(vm = vm)
            }
        }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun PeBottomBar(currentRoute: String?, navController: NavHostController) {
    NavigationBar(containerColor = SurfaceCard) {
        tabSpecs.forEach { tab ->
            val selected = currentRoute == tab.route
            NavigationBarItem(
                selected = selected,
                onClick = { navController.switchTab(tab.route) },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Accent,
                    selectedTextColor = Accent,
                    indicatorColor = Accent.copy(alpha = 0.14f),
                    unselectedIconColor = TextSecondary,
                    unselectedTextColor = TextSecondary
                )
            )
        }
    }
}
