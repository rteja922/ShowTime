package com.watchtracker.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.watchtracker.app.data.Episode
import com.watchtracker.app.data.Item
import com.watchtracker.app.data.hasAired
import com.watchtracker.app.ui.components.EyeToggle
import com.watchtracker.app.ui.components.HeroBannerImage
import com.watchtracker.app.ui.components.PosterFallback
import com.watchtracker.app.ui.components.SprocketProgressBar
import com.watchtracker.app.ui.components.StatusChip
import com.watchtracker.app.ui.components.resolveHeroBanner
import com.watchtracker.app.ui.theme.*
import kotlin.random.Random

@Composable
fun ItemDetailDialog(vm: AppViewModel) {
    val item by vm.selectedItem.collectAsState()
    val loading by vm.detailLoading.collectAsState()
    val currentItem = item
    if (currentItem == null && !loading) return

    Dialog(
        onDismissRequest = { vm.closeItem() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Background) {
            Box(Modifier.fillMaxSize()) {
                if (currentItem == null) {
                    Box(Modifier.fillMaxSize()) {
                        CircularProgressIndicator(color = AccentPrimary, modifier = Modifier.align(Alignment.Center))
                    }
                } else {
                    ItemDetailContent(vm, currentItem)
                }
                val confettiTrigger by vm.confettiTrigger.collectAsState()
                ConfettiOverlay(trigger = confettiTrigger, onFinished = { vm.clearConfettiTrigger() })
            }
        }
    }
}

@Composable
private fun ItemDetailContent(vm: AppViewModel, item: Item) {
    val tab by vm.detailTab.collectAsState()
    val selectedEpisode by vm.selectedEpisode.collectAsState()
    val activeHeroSeason by vm.activeHeroSeason.collectAsState()

    val activeSeasonBanner = if (item.type == "show" && activeHeroSeason != null) item.seasonBanners[activeHeroSeason] else null
    val activeSeasonEpisodeImage = if (item.type == "show" && activeHeroSeason != null) {
        item.episodes.firstOrNull { it.season == activeHeroSeason && !it.imageUrl.isNullOrBlank() }?.imageUrl
    } else null
    val resolvedBanner = resolveHeroBanner(item.backdropUrl, item.posterUrl, activeSeasonBanner, activeSeasonEpisodeImage)

    Column(Modifier.fillMaxSize()) {
        // Hero Backdrop Banner Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(PanelSurface)
        ) {
            // Backdrop / Banner Image
            HeroBannerImage(
                banner = resolvedBanner,
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize()
            )

            // Top gradient scrim for back/delete buttons
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Background.copy(alpha = 0.6f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // Bottom gradient scrim for title & status legibility
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Background.copy(alpha = 0.75f),
                                Background
                            )
                        )
                    )
            )

            // Top Bar with floating Delete icon (top-left) and Close button (top-right)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { vm.deleteItem() },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(PanelGlass)
                        .border(1.dp, Line, CircleShape)
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = ErrorRed, modifier = Modifier.size(18.dp))
                }

                IconButton(
                    onClick = { vm.closeItem() },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(PanelGlass)
                        .border(1.dp, Line, CircleShape)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
            }

            // Title & Status Badge overlaid at bottom of hero header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (item.type == "show" && !item.airingStatus.isNullOrBlank()) {
                        StatusChip(status = item.airingStatus)
                    }
                    if (item.year != null) {
                        Text(
                            text = item.year.toString(),
                            color = TextTertiary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (item.runtimeMin != null) {
                        val hasPrefix = item.year != null || (item.type == "show" && !item.airingStatus.isNullOrBlank())
                        Text(
                            text = if (hasPrefix) "·  ${item.runtimeMin}m" else "${item.runtimeMin}m",
                            color = TextTertiary,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = item.title,
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 28.sp
                )
            }
        }

        // Tab Selector (Shows only)
        if (item.type == "show") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DetailTabButton("About", tab == "about") { vm.switchDetailTab("about") }
                DetailTabButton("Episodes (${item.episodes.size})", tab == "episodes") { vm.switchDetailTab("episodes") }
            }
        }

        Box(Modifier.weight(1f)) {
            if (item.type == "show" && tab == "episodes") {
                EpisodesTab(vm, item)
            } else {
                AboutTab(vm, item)
            }
        }
    }

    selectedEpisode?.let { ep ->
        EpisodeDetailDialog(vm = vm, ep = ep)
    }

    val pendingWatch by vm.pendingWatchConfirm.collectAsState()
    pendingWatch?.let { pending ->
        MarkPreviousEpisodesDialog(vm = vm, pending = pending)
    }
}

@Composable
private fun DetailTabButton(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(RadiusFull))
            .background(
                if (active) AccentGradient else Brush.linearGradient(listOf(PanelRaised, PanelRaised))
            )
            .border(1.dp, if (active) AccentBright.copy(alpha = 0.5f) else Line, RoundedCornerShape(RadiusFull))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = if (active) Background else TextSecondary,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun AboutTab(vm: AppViewModel, item: Item) {
    var expandedOverview by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Status Segmented Control
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "TRACKING STATUS",
                color = TextTertiary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )

            val statuses = if (item.type == "show") {
                listOf("watching", "plan_to_watch", "completed", "dropped")
            } else {
                listOf("plan_to_watch", "completed", "dropped")
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                statuses.forEach { st ->
                    val isSelected = item.status == st
                    val (statusColor, label) = when (st) {
                        "watching" -> Pair(Watching, "Watching")
                        "plan_to_watch" -> Pair(TextSecondary, "Plan to Watch")
                        "completed" -> Pair(Completed, "Completed")
                        "dropped" -> Pair(Dropped, "Dropped")
                        else -> Pair(TextSecondary, st)
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RadiusFull))
                            .background(if (isSelected) statusColor.copy(alpha = 0.2f) else PanelRaised)
                            .border(
                                width = 1.dp,
                                color = if (isSelected) statusColor else Line,
                                shape = RoundedCornerShape(RadiusFull)
                            )
                            .clickable { vm.setItemStatus(st) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) statusColor else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        // Progress Section
        if (item.type == "show") {
            val watchedCount = item.episodes.count { it.watched }
            val total = item.episodes.size
            val progress = if (total > 0) watchedCount.toFloat() / total.toFloat() else 0f

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RadiusMd))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "WATCH PROGRESS",
                        color = TextTertiary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "$watchedCount / $total episodes (${(progress * 100).toInt()}%)",
                        color = if (progress >= 1f) Completed else AccentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                SprocketProgressBar(progress = progress)
            }
        } else {
            val watched = item.status == "completed"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RadiusMd))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                    .clickable { vm.setMovieWatched(!watched) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    EyeToggle(watched = watched, onToggle = { vm.setMovieWatched(!watched) })
                    Column {
                        Text("Movie Watched", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (watched) "Marked as completed" else "Tap to mark watched", color = TextTertiary, fontSize = 12.sp)
                    }
                }
                StatusChip(status = item.status)
            }
        }

        // Synopsis Overview
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RadiusMd))
                .background(Panel)
                .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                .padding(14.dp)
        ) {
            Text(
                text = "OVERVIEW",
                color = TextTertiary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.overview ?: "No synopsis description available.",
                color = TextPrimary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                maxLines = if (expandedOverview) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis
            )
            if ((item.overview?.length ?: 0) > 180) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (expandedOverview) "Show less" else "Read more…",
                    color = AccentPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { expandedOverview = !expandedOverview }
                )
            }
        }

        // Indian OTT Availability (JustWatch via TMDb) — mirrors PWA's ott-section
        IndianWatchProvidersSection(vm = vm, itemTitle = item.title)

        Spacer(Modifier.height(12.dp))
    }
}

private fun getDirectOttUrl(providerName: String, itemTitle: String): String {
    if (itemTitle.isBlank()) return "#"
    val name = providerName.lowercase()
    val q = java.net.URLEncoder.encode(itemTitle, "UTF-8")

    return when {
        name.contains("netflix") -> "https://www.netflix.com/search?q=$q"
        name.contains("prime video") || name.contains("amazon") -> "https://www.primevideo.com/search/ref=atv_nb_sr?phrase=$q"
        name.contains("hotstar") || name.contains("disney") -> "https://www.hotstar.com/in/search?q=$q"
        name.contains("jiocinema") || name.contains("jio") -> "https://www.jiocinema.com/search/$q"
        name.contains("zee5") || name.contains("zee") -> "https://www.zee5.com/search?q=$q"
        name.contains("sonyliv") || name.contains("sony") -> "https://www.sonyliv.com/search?q=$q"
        name.contains("crunchyroll") -> "https://www.crunchyroll.com/search?q=$q"
        name.contains("apple tv") || name.contains("apple") -> "https://tv.apple.com/in/search?term=$q"
        name.contains("lionsgate") -> "https://www.lionsgateplay.com/search?q=$q"
        name.contains("mx player") -> "https://www.mxplayer.in/search?q=$q"
        name.contains("youtube") || name.contains("google") -> "https://www.youtube.com/results?search_query=$q"
        else -> "https://www.google.com/search?q=" + java.net.URLEncoder.encode("$itemTitle watch on $providerName India", "UTF-8")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IndianWatchProvidersSection(vm: AppViewModel, itemTitle: String) {
    val watchProviders by vm.watchProviders.collectAsState()
    val watchProvidersLink by vm.watchProvidersLink.collectAsState()
    val watchProvidersError by vm.watchProvidersError.collectAsState()
    val watchProvidersLoading by vm.watchProvidersLoading.collectAsState()
    val tmdbKeySet by vm.tmdbKeySet.collectAsState()
    val context = LocalContext.current

    fun openExternalUrl(url: String) {
        if (url == "#") return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    val isLoading = watchProvidersLoading || (tmdbKeySet && watchProviders == null && watchProvidersError == null)
    val fallbackJustWatchUrl = remember(itemTitle) {
        if (itemTitle.isBlank()) null
        else "https://www.justwatch.com/in/search?q=" + java.net.URLEncoder.encode(itemTitle, "UTF-8")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Available in India 🇮🇳",
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (tmdbKeySet && !isLoading && watchProvidersError == null) {
                val link = watchProvidersLink?.takeIf { it.isNotBlank() } ?: fallbackJustWatchUrl
                if (!link.isNullOrBlank()) {
                    Text(
                        text = "Powered by JustWatch ↗",
                        color = AccentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { openExternalUrl(link) }
                    )
                } else {
                    Text(
                        text = "Powered by JustWatch",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        val providers = watchProviders
        val errorMsg = watchProvidersError
        when {
            !tmdbKeySet -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Configure your TMDB API key to view Indian OTT streaming availability.",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Text(
                        text = "Setup TMDB API Key",
                        color = AccentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { vm.openTmdbKeyDialog() }
                    )
                }
            }
            isLoading -> {
                Text(
                    text = "Loading OTT availability...",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Italic
                )
            }
            errorMsg != null -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = errorMsg,
                        color = ErrorRed,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    if (errorMsg.contains("API key", ignoreCase = true)) {
                        Text(
                            text = "Update TMDB API Key",
                            color = AccentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { vm.openTmdbKeyDialog() }
                        )
                    } else {
                        Text(
                            text = "Tap to retry",
                            color = AccentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { vm.retryWatchProviders() }
                        )
                    }
                }
            }
            !providers.isNullOrEmpty() -> {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    providers.forEach { provider ->
                        val directUrl = remember(provider.name, itemTitle) {
                            getDirectOttUrl(provider.name, itemTitle)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(PanelRaised)
                                .border(1.dp, Line, RoundedCornerShape(20.dp))
                                .clickable { openExternalUrl(directUrl) }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            if (!provider.logoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = provider.logoUrl,
                                    contentDescription = provider.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(PanelSurface)
                                )
                            }
                            Text(
                                text = provider.name,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = provider.category.uppercase(),
                                color = TextSecondary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.4.sp
                            )
                        }
                    }
                }
            }
            else -> {
                Text(
                    text = "Not currently streaming on major OTT platforms in India.",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontStyle = FontStyle.Italic
                )
            }
        }
    }
}

@Composable
private fun EpisodesTab(vm: AppViewModel, item: Item) {
    val expandedSeasons by vm.expandedSeasons.collectAsState()
    val refreshStatus by vm.refreshStatus.collectAsState()
    val seasons = remember(item.episodes) { item.episodes.map { it.season }.distinct().sorted() }
    val nextEpisode = remember(item.episodes) { vm.nextEpisodeToTrack(item) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (nextEpisode != null) {
            item {
                NextEpisodeCard(ep = nextEpisode, onClick = { vm.openEpisode(nextEpisode) })
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Button(
                    onClick = { vm.refreshShow() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PanelRaised,
                        contentColor = AccentPrimary
                    ),
                    shape = RoundedCornerShape(RadiusFull),
                    border = BorderStroke(1.dp, Line)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Check for new episodes", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (refreshStatus != null) {
                    Text(refreshStatus ?: "", color = TextTertiary, fontSize = 11.sp)
                }
            }
        }

        items(seasons, key = { it }) { season ->
            val episodesInSeason = item.episodes.filter { it.season == season }
            val watchedCount = episodesInSeason.count { it.watched }
            val expanded = expandedSeasons.contains(season)
            val seasonProgress = if (episodesInSeason.isNotEmpty()) watchedCount.toFloat() / episodesInSeason.size else 0f

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RadiusMd))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.toggleSeason(season) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = if (expanded) AccentPrimary else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Season $season",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "$watchedCount / ${episodesInSeason.size}",
                        color = if (seasonProgress >= 1f) Completed else TextTertiary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (expanded) {
                    // Season Bulk Actions Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmallActionButton("Mark season watched") { vm.setSeasonWatched(season, true) }
                        SmallActionButton("Reset") { vm.setSeasonWatched(season, false) }
                    }
                    Spacer(Modifier.height(4.dp))
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        episodesInSeason.forEach { ep -> EpisodeRow(ep, vm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallActionButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(RadiusFull))
            .background(PanelRaised)
            .border(0.5.dp, Line, RoundedCornerShape(RadiusFull))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(label, color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EpisodeRow(ep: Episode, vm: AppViewModel) {
    val aired = hasAired(ep.airDate)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusSm))
            .clickable { vm.openEpisode(ep) }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EyeToggle(
            watched = ep.watched,
            onToggle = { vm.toggleEpisode(ep.id, !ep.watched) },
            enabled = aired
        )
        Spacer(Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "E${ep.episodeNum} · ${ep.title ?: "Episode ${ep.episodeNum}"}",
                color = if (aired) TextPrimary else TextTertiary,
                fontSize = 13.sp,
                fontWeight = if (ep.watched) FontWeight.Normal else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!aired) {
                Text(
                    text = if (ep.airDate != null) "Airs ${ep.airDate}" else "Unaired",
                    color = Upcoming,
                    fontSize = 11.sp
                )
            } else if (ep.runtimeMin != null) {
                Text(
                    text = "${ep.runtimeMin}m",
                    color = TextTertiary,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun NextEpisodeCard(ep: Episode, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(AccentPrimary)
            )
            Text(
                text = "UP NEXT TO TRACK",
                color = AccentPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
        }

        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = ep.imageUrl,
                contentDescription = ep.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(96.dp)
                    .height(58.dp)
                    .clip(RoundedCornerShape(RadiusSm))
                    .background(PanelRaised)
                    .border(0.5.dp, Line, RoundedCornerShape(RadiusSm))
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "S${ep.season}E${ep.episodeNum}" + (ep.title?.let { " · $it" } ?: ""),
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (ep.airDate != null) {
                    Spacer(Modifier.height(3.dp))
                    Text("Aired ${ep.airDate}", color = TextSecondary, fontSize = 11.sp)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextTertiary)
        }
    }
}

@Composable
private fun MarkPreviousEpisodesDialog(vm: AppViewModel, pending: AppViewModel.PendingWatchConfirm) {
    Dialog(onDismissRequest = { vm.dismissPendingWatch() }) {
        Surface(
            modifier = Modifier.clip(RoundedCornerShape(RadiusLg)),
            color = Panel,
            border = BorderStroke(1.dp, Line)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("Mark previous episodes too?", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                val count = pending.previousUnwatchedIds.size
                Text(
                    text = "There ${if (count == 1) "is 1 episode" else "are $count episodes"} before ${pending.label} " +
                        "that ${if (count == 1) "isn't" else "aren't"} marked watched yet. Mark ${if (count == 1) "it" else "them"} watched too?",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { vm.confirmPendingWatch(includePrevious = false) }) {
                        Text("No, just this one", color = TextSecondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = { vm.confirmPendingWatch(includePrevious = true) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background),
                        shape = RoundedCornerShape(RadiusFull)
                    ) {
                        Text("Yes, mark all", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeDetailDialog(vm: AppViewModel, ep: Episode) {
    Dialog(
        onDismissRequest = { vm.closeEpisode() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(RadiusLg)),
                color = Panel,
                border = BorderStroke(1.dp, Line)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    if (!ep.imageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = ep.imageUrl,
                            contentDescription = ep.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .background(PanelRaised)
                        )
                    }

                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "S${ep.season}E${ep.episodeNum}" + (ep.title?.let { " · $it" } ?: ""),
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (ep.airDate != null) {
                            Spacer(Modifier.height(4.dp))
                            Text("Aired ${ep.airDate}", color = TextSecondary, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = ep.overview ?: "No episode description available.",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                        Spacer(Modifier.height(18.dp))
                        val aired = hasAired(ep.airDate)
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            EyeToggle(
                                watched = ep.watched,
                                onToggle = { vm.toggleSelectedEpisode() },
                                enabled = aired
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (!aired) "Not yet aired" else if (ep.watched) "Tracked" else "Mark as watched",
                                color = if (aired) TextPrimary else TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { vm.closeEpisode() }) {
                                Text("Close", color = TextSecondary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            val confettiTrigger by vm.confettiTrigger.collectAsState()
            ConfettiOverlay(trigger = confettiTrigger, onFinished = { vm.clearConfettiTrigger() })
        }
    }
}

@Composable
private fun ConfettiOverlay(trigger: Long, onFinished: () -> Unit) {
    if (trigger == 0L) return
    var visible by remember(trigger) { mutableStateOf(true) }
    if (!visible) return

    val totalDurationMs = 2200
    val colors = remember { listOf(AccentPrimary, Watching, ErrorRed, TextPrimary, AccentBright, AccentPurple) }
    val particles = remember(trigger) {
        (0 until 50).map { i ->
            val fromLeft = i % 2 == 0
            ConfettiParticle(
                fromLeft = fromLeft,
                originYFrac = 0.5f + Random.nextFloat() * 0.45f,
                apexXFrac = 0.5f + (Random.nextFloat() - 0.5f) * 0.3f,
                apexYFrac = 0.08f + Random.nextFloat() * 0.14f,
                riseFraction = 0.3f + Random.nextFloat() * 0.15f,
                fallDrift = (Random.nextFloat() - 0.5f) * 0.55f,
                delayFraction = Random.nextFloat() * 0.15f,
                size = 5f + Random.nextFloat() * 6f,
                rotationSpeed = (Random.nextFloat() - 0.5f) * 900f,
                color = colors[Random.nextInt(colors.size)]
            )
        }
    }
    val progress = remember(trigger) { Animatable(0f) }
    LaunchedEffect(trigger) {
        progress.animateTo(1f, animationSpec = tween(durationMillis = totalDurationMs, easing = LinearEasing))
        visible = false
        onFinished()
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        particles.forEach { p ->
            if (progress.value < p.delayFraction) return@forEach
            val local = ((progress.value - p.delayFraction) / (1f - p.delayFraction)).coerceIn(0f, 1f)

            val originX = if (p.fromLeft) -0.06f * w else 1.06f * w
            val originY = p.originYFrac * h
            val apexX = p.apexXFrac * w
            val apexY = p.apexYFrac * h

            val x: Float
            val y: Float
            if (local <= p.riseFraction) {
                val t = (local / p.riseFraction).coerceIn(0f, 1f)
                val e = 1f - (1f - t) * (1f - t)
                x = originX + (apexX - originX) * e
                y = originY + (apexY - originY) * e
            } else {
                val t = ((local - p.riseFraction) / (1f - p.riseFraction)).coerceIn(0f, 1f)
                val ein = t * t
                x = apexX + p.fallDrift * w * t
                y = apexY + (h * 1.1f - apexY) * ein
            }

            val alpha = if (local > 0.85f) ((1f - local) / 0.15f).coerceIn(0f, 1f) else 1f
            rotate(degrees = p.rotationSpeed * local, pivot = Offset(x, y)) {
                drawRect(
                    color = p.color.copy(alpha = alpha),
                    topLeft = Offset(x - p.size / 2, y - p.size / 2),
                    size = Size(p.size, p.size)
                )
            }
        }
    }
}

private data class ConfettiParticle(
    val fromLeft: Boolean,
    val originYFrac: Float,
    val apexXFrac: Float,
    val apexYFrac: Float,
    val riseFraction: Float,
    val fallDrift: Float,
    val delayFraction: Float,
    val size: Float,
    val rotationSpeed: Float,
    val color: Color
)
