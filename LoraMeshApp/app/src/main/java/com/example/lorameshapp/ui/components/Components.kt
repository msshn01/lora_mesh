package com.example.lorameshapp.ui.components

import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Share
import com.example.lorameshapp.navigation.Routes

data class BottomItem(val route: String, val title: String, val icon: ImageVector)

// Sıra = ekrandaki sıra: sol, orta, sağ
val bottomItems = listOf(
    BottomItem(Routes.NETWORKS, "Ağlar", Icons.Default.Share),
    BottomItem(Routes.CHAT, "Sohbet", Icons.Default.Email),
    BottomItem(Routes.LOG, "Log", Icons.AutoMirrored.Filled.List)
)

@Composable
fun BottomBar(navController: NavController) {
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

    NavigationBar {
        bottomItems.forEach { item ->
            NavigationBarItem(
                selected = currentRoute == item.route,
                onClick = {
                    navController.navigate(item.route) {
                        popUpTo(navController.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                icon = { Icon(item.icon, contentDescription = item.title) },
                label = { Text(item.title) }
            )
        }
    }
}