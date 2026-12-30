package com.watchtracker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.watchtracker.app.ui.components.ItemCard
import com.watchtracker.app.ui.components.SprocketProgressBar
import com.watchtracker.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Profile tab: stats and settings styled according to CineTracker Insights & Analytics spec.
 */
@Composable
fun ProfileScreen(vm: AppViewModel) {
    val stats by vm.stats.collectAsState()
    val importOpen by vm.importOpen.collectAsState()
    val weeklyEpisodesOpen by vm.weeklyEpisodesOpen.collectAsState()
    val moviesWatchedOpen by vm.moviesWatchedOpen.collectAsState()
    val showsCompletedOpen by vm.showsCompletedOpen.collectAsState()

    LaunchedEffect(Unit) { vm.loadStats() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Page Header
        Column {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RadiusFull))
                    .background(AccentGradientSubtle)
                    .border(0.5.dp, AccentPrimary.copy(alpha = 0.35f), RoundedCornerShape(RadiusFull))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "ANALYTICS & WATCH VELOCITY",
                    color = AccentPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
            }
            Spacer(Modifier.height(6.dp))
            Text("Profile & Insights", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            Text("Lifetime viewing metrics and app configuration", color = TextTertiary, fontSize = 12.sp)
        }

        // STATS SECTION
        val s = stats
        if (s == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(RadiusMd))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(RadiusMd)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = AccentPrimary, strokeWidth = 2.5.dp)
            }
        } else {
            val totalMinutes = s.tvMinutes + s.movieMinutes
            val tvShare = if (totalMinutes > 0) s.tvMinutes.toFloat() / totalMinutes.toFloat() else 0.5f

            // Total Time Card (Hero Stat Card)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RadiusMd))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("TOTAL TIME STREAMED", color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(formatWatchTime(totalMinutes), color = AccentPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("⏱️", fontSize = 24.sp)
                }

                if (totalMinutes > 0) {
                    // Split bar visualization
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(tvShare.coerceAtLeast(0.02f))
                                    .fillMaxHeight()
                                    .background(Watching)
                            )
                            Box(
                                modifier = Modifier
                                    .weight((1f - tvShare).coerceAtLeast(0.02f))
                                    .fillMaxHeight()
                                    .background(AccentPurple)
                            )
                        }
                        val tvPct = kotlin.math.round(tvShare * 100f).toInt().coerceIn(0, 100)
                        val moviePct = 100 - tvPct
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Watching))
                                Text("TV Shows: $tvPct%", color = TextTertiary, fontSize = 10.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(AccentPurple))
                                Text("Movies: $moviePct%", color = TextTertiary, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            // Stat Cards Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatCard(
                    emoji = "🎞️",
                    label = "Episodes Watched",
                    value = s.episodesWatched.toString(),
                    modifier = Modifier.weight(1f),
                    onClick = { vm.openWeeklyEpisodes() }
                )
                StatCard(
                    emoji = "🏆",
                    label = "Shows Completed",
                    value = s.showsCompleted.toString(),
                    modifier = Modifier.weight(1f),
                    onClick = { vm.openShowsCompleted() }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatCard(
                    emoji = "🎬",
                    label = "Movies Watched",
                    value = s.moviesWatched.toString(),
                    modifier = Modifier.weight(1f),
                    onClick = { vm.openMoviesWatched() }
                )
                StatCard(
                    emoji = "⌛",
                    label = "TV Watch Time",
                    value = "${s.tvMinutes / 60}h",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // DATA & INTEGRATIONS SECTION
        Text("DATA & BACKUPS", color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)

        ActionRow(
            icon = Icons.Filled.FileDownload,
            title = "Import from TV Time",
            subtitle = "Bring in watch history from a .csv or .zip export",
            onClick = { vm.openTvTimeImport() }
        )

        ActionRow(
            icon = Icons.Filled.FileUpload,
            title = "Export Library Vault",
            subtitle = "Save a complete backup .zip or enable automated weekly backups",
            onClick = { vm.openExportDialog() }
        )

        val lastEpisodeCheckAt by vm.lastEpisodeCheckAt.collectAsState()
        val episodeCheckRunning by vm.episodeCheckRunning.collectAsState()
        ActionRow(
            icon = Icons.Filled.Sync,
            title = "Check for new episodes",
            subtitle = when {
                episodeCheckRunning -> "Checking Watch Next, Backlog & Up To Date shows…"
                lastEpisodeCheckAt == 0L -> "Runs automatically once a week - tap to check now"
                else -> "Last checked ${formatLastChecked(lastEpisodeCheckAt)} - runs automatically weekly"
            },
            onClick = { vm.checkForNewEpisodesNow() },
            isLoading = episodeCheckRunning
        )

        val translateRunning by vm.translateLibraryRunning.collectAsState()
        val translateStatus by vm.translateLibraryStatus.collectAsState()
        ActionRow(
            icon = Icons.Filled.Translate,
            title = "Translate descriptions to English",
            subtitle = translateStatus ?: "Converts non-English show or movie synopses using on-device ML Kit",
            onClick = { vm.translateLibraryNow() },
            isLoading = translateRunning
        )

        // API KEYS SECTION
        Text("API CONFIGURATION", color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)

        ActionRow(
            icon = Icons.Filled.Key,
            title = "TheTVDB API key",
            subtitle = "Primary data source for series and movies. Tap to update",
            onClick = { vm.openTvdbKeyDialog() }
        )

        val tmdbKeySet by vm.tmdbKeySet.collectAsState()
        ActionRow(
            icon = Icons.Filled.Key,
            title = "TMDB API key",
            subtitle = if (tmdbKeySet) "Configured - used as fallback & provides streaming availability" else "Optional - tap to configure for streaming providers",
            onClick = { vm.openTmdbKeyDialog() }
        )

        Spacer(Modifier.height(16.dp))
    }

    val tvdbKeyDialogOpen by vm.tvdbKeyDialogOpen.collectAsState()
    if (tvdbKeyDialogOpen) {
        TvdbApiKeyDialog(vm)
    }

    val exportOpen by vm.exportOpen.collectAsState()
    if (importOpen) {
        TvTimeImportDialog(vm)
    }
    if (exportOpen) {
        ExportDialog(vm)
    }
    if (weeklyEpisodesOpen) {
        WeeklyEpisodesDialog(vm)
    }
    if (moviesWatchedOpen) {
        MoviesWatchedDialog(vm)
    }
    if (showsCompletedOpen) {
        ShowsCompletedDialog(vm)
    }
}

private fun formatLastChecked(epochMillis: Long): String =
    SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(epochMillis))

@Composable
fun ShowsCompletedDialog(vm: AppViewModel) {
    val shows by vm.showsCompleted.collectAsState()

    Dialog(
        onDismissRequest = { vm.closeShowsCompleted() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shows Completed",
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.closeShowsCompleted() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                val s = shows
                when {
                    s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AccentPrimary)
                    }
                    s.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No completed shows yet.", color = TextSecondary, fontSize = 14.sp)
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(s.chunked(3), key = { row -> row.first().id }) { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowItems.forEach { item ->
                                    ItemCard(
                                        item = item,
                                        onClick = { vm.closeShowsCompleted(); vm.openItem(item.id) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatWatchTime(totalMinutes: Int): String {
    val totalHours = totalMinutes / 60
    val hours = totalHours % 24
    val totalDays = totalHours / 24
    val days = totalDays % 30
    val totalMonths = totalDays / 30
    val months = totalMonths % 12
    val years = totalMonths / 12

    fun unit(value: Int, singular: String): String = "$value $singular${if (value == 1) "" else "s"}"

    val parts = mutableListOf<String>()
    if (years > 0) parts.add(unit(years, "Year"))
    parts.add(unit(months, "Month"))
    parts.add(unit(days, "Day"))
    parts.add(unit(hours, "Hour"))
    return parts.joinToString(" ")
}

@Composable
private fun StatCard(
    emoji: String,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(emoji, fontSize = 18.sp)
            if (onClick != null) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextTertiary, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(value, color = AccentPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(label, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    isLoading: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .clickable(enabled = !isLoading, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(AccentGradientSubtle)
                .border(0.5.dp, AccentPrimary.copy(alpha = 0.3f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = AccentPrimary, modifier = Modifier.size(20.dp))
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        }

        Spacer(Modifier.width(8.dp))

        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = AccentPrimary, strokeWidth = 2.dp)
        } else {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextTertiary)
        }
    }
}

@Composable
private fun TvdbApiKeyDialog(vm: AppViewModel) {
    var key by remember { mutableStateOf("") }

    Dialog(onDismissRequest = { vm.closeTvdbKeyDialog() }) {
        Surface(modifier = Modifier.clip(RoundedCornerShape(RadiusLg)), color = Panel, border = BorderStroke(1.dp, Line)) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("TheTVDB API Key", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Required — primary metadata source for series and films. Get a free key at thetvdb.com/api-information.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("TVDB API key") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(RadiusSm),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentPrimary,
                        unfocusedBorderColor = Line,
                        focusedLabelColor = AccentPrimary,
                        unfocusedLabelColor = TextSecondary,
                        focusedContainerColor = PanelRaised,
                        unfocusedContainerColor = PanelRaised
                    )
                )
                Spacer(Modifier.height(18.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.closeTvdbKeyDialog() }) {
                        Text("Cancel", color = TextSecondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = { vm.saveTvdbKey(key) },
                        enabled = key.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background),
                        shape = RoundedCornerShape(RadiusFull)
                    ) {
                        Text("Save", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun TmdbApiKeyDialog(vm: AppViewModel) {
    var key by remember { mutableStateOf("") }

    Dialog(onDismissRequest = { vm.closeTmdbKeyDialog() }) {
        Surface(modifier = Modifier.clip(RoundedCornerShape(RadiusLg)), color = Panel, border = BorderStroke(1.dp, Line)) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("TMDB API Key", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Optional fallback provider and supplies live streaming platform availability. Accepts either a TMDB API Key (v3) or API Read Access Token (v4) from themoviedb.org/settings/api.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("TMDB API key or token") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(RadiusSm),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentPrimary,
                        unfocusedBorderColor = Line,
                        focusedLabelColor = AccentPrimary,
                        unfocusedLabelColor = TextSecondary,
                        focusedContainerColor = PanelRaised,
                        unfocusedContainerColor = PanelRaised
                    )
                )
                Spacer(Modifier.height(18.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.closeTmdbKeyDialog() }) {
                        Text("Cancel", color = TextSecondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = { vm.saveTmdbKey(key) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background),
                        shape = RoundedCornerShape(RadiusFull)
                    ) {
                        Text("Save", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
