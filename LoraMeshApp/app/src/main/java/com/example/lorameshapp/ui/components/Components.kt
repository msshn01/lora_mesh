package com.example.lorameshapp.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.example.lorameshapp.navigation.Routes

data class BottomItem(val route: String, val title: String, val icon: ImageVector, val selectedIcon: ImageVector)

// Ana iş önce: Sohbetler, sonra kartlar (Ağ), en son ham kayıt
val bottomItems = listOf(
    BottomItem(Routes.CHAT, "Sohbetler", Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble),
    BottomItem(Routes.NETWORKS, "Ağ", Icons.Outlined.CellTower, Icons.Filled.CellTower),
    BottomItem(Routes.LOG, "Kayıt", Icons.AutoMirrored.Outlined.ReceiptLong, Icons.AutoMirrored.Outlined.ReceiptLong)
)

@Composable
fun BottomBar(navController: NavController, currentRoute: String?, unreadTotal: Int, networkAlert: Boolean) {
    NavigationBar {
        bottomItems.forEach { item ->
            val selected = currentRoute == item.route
            NavigationBarItem(
                selected = selected,
                onClick = {
                    if (!selected) navController.navigate(item.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = {
                    BadgedBox(badge = {
                        when {
                            item.route == Routes.CHAT && unreadTotal > 0 -> Badge { Text(if (unreadTotal > 99) "99+" else "$unreadTotal") }
                            item.route == Routes.NETWORKS && networkAlert -> Badge()
                        }
                    }) {
                        Icon(if (selected) item.selectedIcon else item.icon, contentDescription = null)
                    }
                },
                label = { Text(item.title) }
            )
        }
    }
}
