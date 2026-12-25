package com.example.lorameshapp

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.lorameshapp.navigation.Routes
import com.example.lorameshapp.screens.ChatDetailScreen
import com.example.lorameshapp.screens.ChatListScreen
import com.example.lorameshapp.screens.LogScreen
import com.example.lorameshapp.screens.NetworksScreen

// Hareket dili (Material): sekmeler arası "fade through", sohbete girip çıkarken yatay
// "shared axis". Hepsi aynı süre ailesinde; sistemde animasyonlar kapalıysa Compose kendisi kısaltır.
private const val AXIS_MS = 340
private const val FADE_MS = 210

private val topLevel = setOf(Routes.CHAT, Routes.NETWORKS, Routes.LOG)

private fun fadeThroughIn(): EnterTransition =
    fadeIn(tween(FADE_MS, delayMillis = 90, easing = LinearOutSlowInEasing)) +
        scaleIn(tween(FADE_MS, delayMillis = 90, easing = LinearOutSlowInEasing), initialScale = 0.96f)

private fun fadeThroughOut(): ExitTransition = fadeOut(tween(90, easing = FastOutSlowInEasing))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.bothTopLevel(): Boolean =
    initialState.destination.route in topLevel && targetState.destination.route in topLevel

@Composable
fun Navigation(navController: NavHostController, modifier: Modifier = Modifier, networksVm: NetworksViewModel) {

    NavHost(
        navController = navController,
        startDestination = Routes.CHAT,
        modifier = modifier,
        enterTransition = {
            if (bothTopLevel()) fadeThroughIn()
            else slideInHorizontally(tween(AXIS_MS, easing = FastOutSlowInEasing)) { it / 5 } + fadeIn(tween(AXIS_MS))
        },
        exitTransition = {
            if (bothTopLevel()) fadeThroughOut()
            else slideOutHorizontally(tween(AXIS_MS, easing = FastOutSlowInEasing)) { -it / 10 } + fadeOut(tween(AXIS_MS / 2))
        },
        popEnterTransition = {
            if (bothTopLevel()) fadeThroughIn()
            else slideInHorizontally(tween(AXIS_MS, easing = FastOutSlowInEasing)) { -it / 10 } + fadeIn(tween(AXIS_MS))
        },
        popExitTransition = {
            if (bothTopLevel()) fadeThroughOut()
            else slideOutHorizontally(tween(AXIS_MS, easing = FastOutSlowInEasing)) { it / 5 } + fadeOut(tween(AXIS_MS / 2))
        }
    ) {
        composable(Routes.NETWORKS) { NetworksScreen(networksVm) }

        composable(Routes.CHAT) {
            ChatListScreen(
                networksVm = networksVm,
                onOpenChat = { peerId -> navController.navigate(Routes.chatDetail(peerId)) { launchSingleTop = true } },
                onNavigateToNetworks = {
                    navController.navigate(Routes.NETWORKS) {
                        popUpTo(Routes.CHAT) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }

        // Sohbet detayı: adresteki {peerId} kısmı (8 haneli hex kişi kimliği)
        composable(
            route = Routes.CHAT_DETAIL,
            arguments = listOf(navArgument("peerId") { type = NavType.StringType })
        ) { entry ->
            val peerId = entry.arguments?.getString("peerId") ?: return@composable
            ChatDetailScreen(
                peerUserId = peerId,
                networksVm = networksVm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.LOG) { LogScreen(networksVm) }
    }
}
