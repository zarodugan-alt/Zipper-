package com.example.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.ContentsScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SlideshowScreen
import com.example.ui.screens.StorageOverviewScreen
import com.example.ui.screens.VolumeDiagnosticsScreen

@Composable
fun ZipSlideNavHost(startDestination: String) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(Route.Onboarding.path) {
            OnboardingScreen(
                onAuthorized = {
                    navController.navigate(Route.Browser.path) {
                        popUpTo(Route.Onboarding.path) { inclusive = true }
                    }
                }
            )
        }

        composable(Route.Browser.path) {
            BrowserScreen(
                onOpenSlideshow = { path, startIndex ->
                    navController.navigate(Route.Slideshow(path, startIndex).path)
                },
                onOpenContents = { path ->
                    navController.navigate(Route.Contents(path).path)
                },
                onOpenSettings = {
                    navController.navigate(Route.Settings.path)
                },
                onOpenStorage = {
                    navController.navigate(Route.Storage.path)
                },
                onRequireOnboarding = {
                    navController.navigate(Route.Onboarding.path) {
                        popUpTo(Route.Browser.path) { inclusive = true }
                    }
                }
            )
        }

        composable(
            route = Route.PATTERN_SLIDESHOW,
            arguments = listOf(
                navArgument(Route.ARG_ZIP_PATH) { type = NavType.StringType },
                navArgument(Route.ARG_START_INDEX) {
                    type = NavType.IntType
                    defaultValue = -1
                }
            )
        ) {
            SlideshowScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Route.PATTERN_CONTENTS,
            arguments = listOf(
                navArgument(Route.ARG_ZIP_PATH) { type = NavType.StringType }
            )
        ) {
            ContentsScreen(
                onBack = { navController.popBackStack() },
                onOpenSlideshow = { path, startIndex ->
                    navController.navigate(Route.Slideshow(path, startIndex).path)
                }
            )
        }

        composable(Route.Settings.path) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenDiagnostics = { navController.navigate(Route.Diagnostics.path) },
                onOpenStorage = { navController.navigate(Route.Storage.path) }
            )
        }

        composable(Route.Diagnostics.path) {
            VolumeDiagnosticsScreen(
                onBack = { navController.popBackStack() }
            )
        }

        composable(Route.Storage.path) {
            StorageOverviewScreen(
                onBack = { navController.popBackStack() }
            )
        }
    }
}
