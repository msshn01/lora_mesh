package com.example.lorameshapp

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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

@Composable
fun Navigation(navController: NavHostController, modifier: Modifier = Modifier, networksVm: NetworksViewModel) {

    NavHost(navController = navController, startDestination = Routes.CHAT, modifier = modifier) {
        composable(Routes.NETWORKS) { NetworksScreen(networksVm) }

        // Sohbet listesi: bir konuşmaya dokununca detaya git
        composable(Routes.CHAT) {
            ChatListScreen(
                networksVm = networksVm,
                onOpenChat = { peerId -> navController.navigate(Routes.chatDetail(peerId)) },
                onNavigateToNetworks = { navController.navigate(Routes.NETWORKS) }
            )
        }

        // Sohbet detayı: adresteki {peerId} kısmını (8 haneli hex kişi kimliği) String olarak oku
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