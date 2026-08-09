package com.dud.embydownloader.ui.navigation

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.dud.embydownloader.R
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.ui.episode.EpisodeListScreen
import com.dud.embydownloader.ui.home.HomeScreen
import com.dud.embydownloader.ui.login.LoginScreen
import com.dud.embydownloader.ui.settings.SettingsScreen
import com.dud.embydownloader.ui.transfer.TransferScreen
import com.dud.embydownloader.util.JsonNav
import com.google.gson.Gson

private const val EXIT_CONFIRM_INTERVAL_MS = 2000L

@Composable
fun AppNavHost(navController: NavHostController) {
    val gson = remember { Gson() }
    val start = if (AppSession.isLoggedIn) Routes.HOME else Routes.LOGIN
    val context = LocalContext.current
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    val isAtRoot = currentRoute == Routes.LOGIN || currentRoute == Routes.HOME
    var lastBackPressedAt by remember { mutableLongStateOf(0L) }

    BackHandler(enabled = isAtRoot) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressedAt < EXIT_CONFIRM_INTERVAL_MS) {
            (context as? Activity)?.finish()
        } else {
            lastBackPressedAt = now
            Toast.makeText(context, R.string.press_again_to_exit, Toast.LENGTH_SHORT).show()
        }
    }

    NavHost(navController = navController, startDestination = start) {
        composable(Routes.LOGIN) {
            LoginScreen(
                onLoggedIn = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                onOpenItem = { item ->
                    val encoded = JsonNav.encode(gson.toJson(item.forNavigation()))
                    navController.navigate(Routes.episode(encoded))
                },
                onOpenTransfer = { navController.navigate(Routes.TRANSFER) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }
        composable(
            route = Routes.EPISODE,
            arguments = listOf(navArgument("itemJson") { type = NavType.StringType })
        ) { entry ->
            val encoded = entry.arguments?.getString("itemJson").orEmpty()
            val parent = runCatching {
                gson.fromJson(JsonNav.decode(encoded), BaseItemDto::class.java)
            }.getOrNull()
            if (parent == null) {
                navController.popBackStack()
            } else {
                EpisodeListScreen(
                    parent = parent,
                    onBack = { navController.popBackStack() },
                    onOpenTransfer = { navController.navigate(Routes.TRANSFER) }
                )
            }
        }
        composable(Routes.TRANSFER) {
            TransferScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onLoggedOut = {
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }
    }
}
