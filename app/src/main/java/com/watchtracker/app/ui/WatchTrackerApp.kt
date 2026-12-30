package com.watchtracker.app.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtracker.app.ui.components.AmbientGlow
import com.watchtracker.app.ui.theme.*

@Composable
fun WatchTrackerApp(vm: AppViewModel) {
    val apiKeySet by vm.apiKeySet.collectAsState()

    if (!apiKeySet) {
        ApiKeySetupScreen(onSave = { tvdbKey, tmdbKey -> vm.saveApiKey(tvdbKey, tmdbKey) })
        return
    }

    val bottomTab by vm.bottomTab.collectAsState()
    val detailOpen by vm.detailOpen.collectAsState()
    val selectedItem by vm.selectedItem.collectAsState()
    val previewOpen by vm.previewOpen.collectAsState()
    val rouletteOpen by vm.rouletteOpen.collectAsState()
    val currentType by vm.currentType.collectAsState()
    val libraryItems by vm.libraryItems.collectAsState()
    val tmdbKeyDialogOpen by vm.tmdbKeyDialogOpen.collectAsState()

    Box(modifier = Modifier.fillMaxSize().background(Background)) {
        // Atmospheric CineTracker ambient glow
        AmbientGlow()

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Surface(
                    color = Panel.copy(alpha = 0.88f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(AccentGradient)
                                )
                                Text(
                                    text = "Show Time",
                                    color = TextPrimary,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.3).sp
                                )
                            }

                            if (bottomTab == "shows" || bottomTab == "movies") {
                                IconButton(
                                    onClick = { vm.openRoulette() },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(PanelRaised)
                                        .border(1.dp, Line, CircleShape)
                                ) {
                                    RouletteWheelIcon(modifier = Modifier.size(20.dp), tint = AccentPrimary)
                                }
                            }
                        }
                        HorizontalDivider(color = Line.copy(alpha = 0.6f), thickness = 0.5.dp)
                    }
                }
            },
            bottomBar = {
                Column {
                    HorizontalDivider(color = Line.copy(alpha = 0.6f), thickness = 0.5.dp)
                    NavigationBar(
                        containerColor = Panel.copy(alpha = 0.94f),
                        contentColor = TextPrimary,
                        tonalElevation = 0.dp
                    ) {
                        BottomTab(
                            selected = bottomTab == "shows",
                            onClick = { vm.setBottomTab("shows") },
                            icon = { Icon(Icons.Filled.Tv, contentDescription = "Shows") },
                            label = "Shows"
                        )
                        BottomTab(
                            selected = bottomTab == "movies",
                            onClick = { vm.setBottomTab("movies") },
                            icon = { Icon(Icons.Filled.LocalMovies, contentDescription = "Movies") },
                            label = "Movies"
                        )
                        BottomTab(
                            selected = bottomTab == "search",
                            onClick = { vm.setBottomTab("search") },
                            icon = { Icon(Icons.Filled.Explore, contentDescription = "Discover") },
                            label = "Discover"
                        )
                        BottomTab(
                            selected = bottomTab == "profile",
                            onClick = { vm.setBottomTab("profile") },
                            icon = { Icon(Icons.Filled.Person, contentDescription = "Profile") },
                            label = "Profile"
                        )
                    }
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                AnimatedContent(
                    targetState = bottomTab,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(220)) + slideInVertically(animationSpec = tween(220)) { 20 })
                            .togetherWith(fadeOut(animationSpec = tween(150)))
                    },
                    label = "tabTransition"
                ) { targetTab ->
                    when (targetTab) {
                        "shows", "movies" -> LibraryScreen(vm)
                        "search" -> SearchScreen(vm)
                        "profile" -> ProfileScreen(vm)
                    }
                }
            }
        }

        if (detailOpen || selectedItem != null) {
            ItemDetailDialog(vm)
        }
        if (previewOpen) {
            PreviewDialog(vm)
        }
        if (rouletteOpen) {
            val rouletteCandidates = remember(libraryItems, currentType) {
                if (currentType == "show") {
                    libraryItems.filter { it.type == "show" && it.status in setOf("watching", "plan_to_watch", "up_to_date") }
                } else {
                    libraryItems.filter { it.type == "movie" && it.status == "plan_to_watch" }
                }
            }
            RouletteDialog(
                type = currentType,
                candidates = rouletteCandidates,
                onDismiss = { vm.closeRoulette() },
                onItemSelected = { itemId ->
                    vm.closeRoulette()
                    vm.openItem(
                        itemId,
                        defaultTab = if (currentType == "show") "episodes" else "about"
                    )
                }
            )
        }
        if (tmdbKeyDialogOpen) {
            TmdbApiKeyDialog(vm)
        }
    }
}

@Composable
private fun RowScope.BottomTab(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    label: String
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = icon,
        label = {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = AccentPrimary,
            selectedTextColor = AccentPrimary,
            unselectedIconColor = TextTertiary,
            unselectedTextColor = TextTertiary,
            indicatorColor = AccentPrimary.copy(alpha = 0.16f)
        )
    )
}
