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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.NotInterested
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.watchtracker.app.data.EpisodeDraft
import com.watchtracker.app.data.MovieDetails
import com.watchtracker.app.data.SeriesDetails
import com.watchtracker.app.ui.components.HeroBannerImage
import com.watchtracker.app.ui.components.PosterFallback
import com.watchtracker.app.ui.components.resolveHeroBanner
import com.watchtracker.app.ui.theme.*

@Composable
fun PreviewDialog(vm: AppViewModel) {
    val ui by vm.previewResult.collectAsState()
    val loading by vm.previewLoading.collectAsState()
    val series by vm.previewSeries.collectAsState()
    val movie by vm.previewMovie.collectAsState()
    val error by vm.previewError.collectAsState()
    val episode by vm.previewEpisode.collectAsState()
    val currentUi = ui ?: return
    val isShow = currentUi.result.type == "show"
    val currentSeries = series
    val currentMovie = movie

    Dialog(
        onDismissRequest = { vm.closePreview() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Background) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AccentPrimary)
                }
                error != null -> PreviewErrorState(message = error ?: "Something went wrong", vm = vm)
                isShow && currentSeries != null -> PreviewContent(vm, title = currentSeries.title, isShow = true, series = currentSeries, movie = null)
                !isShow && currentMovie != null -> PreviewContent(vm, title = currentMovie.title, isShow = false, series = null, movie = currentMovie)
            }
        }
    }

    episode?.let { ep ->
        PreviewEpisodeDialog(vm = vm, ep = ep)
    }
}

@Composable
private fun PreviewErrorState(message: String, vm: AppViewModel) {
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(message, color = ErrorRed, fontSize = 14.sp)
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { vm.closePreview() },
                colors = ButtonDefaults.buttonColors(containerColor = PanelRaised, contentColor = TextPrimary),
                shape = RoundedCornerShape(RadiusFull),
                border = BorderStroke(1.dp, Line)
            ) { Text("Close") }
        }
    }
}

@Composable
private fun PreviewContent(
    vm: AppViewModel,
    title: String,
    isShow: Boolean,
    series: SeriesDetails?,
    movie: MovieDetails?
) {
    val tab by vm.previewTab.collectAsState()
    val addingToLibrary by vm.addingToLibrary.collectAsState()
    val fromDiscover by vm.previewFromDiscover.collectAsState()
    val activeHeroSeason by vm.previewActiveHeroSeason.collectAsState()
    val backdropUrl = series?.backdropUrl ?: movie?.backdropUrl
    val posterUrl = series?.posterUrl ?: movie?.posterUrl
    val seasonBannersByNum = remember(series?.seasonBanners) {
        series?.seasonBanners?.associateBy { it.season } ?: emptyMap()
    }
    val activeSeasonBanner = if (isShow && activeHeroSeason != null) seasonBannersByNum[activeHeroSeason] else null
    val activeSeasonEpisodeImage = if (isShow && activeHeroSeason != null) {
        series?.episodes?.firstOrNull { it.season == activeHeroSeason && !it.imageUrl.isNullOrBlank() }?.imageUrl
    } else null
    val resolvedBanner = resolveHeroBanner(backdropUrl, posterUrl, activeSeasonBanner, activeSeasonEpisodeImage)

    Column(Modifier.fillMaxSize()) {
        // Hero Backdrop Banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(PanelSurface)
        ) {
            HeroBannerImage(
                banner = resolvedBanner,
                contentDescription = title,
                modifier = Modifier.fillMaxSize()
            )

            // Top gradient scrim for close button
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

            // Bottom gradient scrim for title & badge legibility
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

            IconButton(
                onClick = { vm.closePreview() },
                modifier = Modifier
                    .padding(16.dp)
                    .align(Alignment.TopEnd)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(PanelGlass)
                    .border(1.dp, Line, CircleShape)
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextPrimary, modifier = Modifier.size(18.dp))
            }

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
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RadiusFull))
                            .background(if (isShow) Upcoming.copy(alpha = 0.2f) else AccentPurple.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isShow) "TV SERIES PREVIEW" else "FEATURE FILM PREVIEW",
                            color = if (isShow) Upcoming else AccentPurple,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 28.sp
                )
            }
        }

        if (isShow) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DetailTabButtonPreview("About", tab == "about") { vm.switchPreviewTab("about") }
                DetailTabButtonPreview("Episodes (${series?.episodes?.size ?: 0})", tab == "episodes") { vm.switchPreviewTab("episodes") }
            }
        }

        Box(Modifier.weight(1f)) {
            if (isShow && tab == "episodes" && series != null) {
                PreviewEpisodesTab(vm, series)
            } else {
                PreviewAboutTab(isShow = isShow, series = series, movie = movie)
            }
        }

        // Persistent bottom action bar
        Surface(
            color = Panel.copy(alpha = 0.95f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                HorizontalDivider(color = Line, thickness = 0.5.dp)
                if (fromDiscover) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { vm.dismissPreviewItem() },
                            enabled = !addingToLibrary,
                            modifier = Modifier.height(48.dp),
                            shape = RoundedCornerShape(RadiusFull),
                            border = BorderStroke(1.dp, Line)
                        ) {
                            Icon(
                                Icons.Filled.NotInterested,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Not interested", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = { vm.addPreviewToLibrary() },
                            enabled = !addingToLibrary,
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(RadiusFull),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = Background)
                            Spacer(Modifier.width(8.dp))
                            Text(if (addingToLibrary) "Adding…" else "Add to Library", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Button(
                            onClick = { vm.addPreviewToLibrary() },
                            enabled = !addingToLibrary,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(RadiusFull),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = Background)
                            Spacer(Modifier.width(8.dp))
                            Text(if (addingToLibrary) "Adding to Library…" else "Add to Library", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailTabButtonPreview(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(RadiusFull))
            .background(if (active) AccentGradient else Brush.linearGradient(listOf(PanelRaised, PanelRaised)))
            .border(1.dp, if (active) AccentBright.copy(alpha = 0.5f) else Line, RoundedCornerShape(RadiusFull))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp)
    ) {
        Text(label, color = if (active) Background else TextSecondary, fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun PreviewAboutTab(isShow: Boolean, series: SeriesDetails?, movie: MovieDetails?) {
    val posterUrl = series?.posterUrl ?: movie?.posterUrl
    val year = series?.year ?: movie?.year
    val overview = series?.overview ?: movie?.overview
    val runtimeMin = movie?.runtimeMin
    val episodeCount = series?.episodes?.size
    val genres = series?.genres ?: movie?.genres ?: emptyList()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Quick Metadata Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RadiusMd))
                .background(Panel)
                .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(120.dp)
                    .clip(RoundedCornerShape(RadiusSm))
                    .background(PanelRaised)
                    .border(0.5.dp, Line, RoundedCornerShape(RadiusSm))
            ) {
                if (!posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = posterUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    PosterFallback(title = "", type = if (isShow) "show" else "movie")
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val metaBits = buildList {
                    year?.let { add(it.toString()) }
                    if (isShow) series?.airingStatus?.let { add(it) }
                    runtimeMin?.let { add("${it}m") }
                    if (isShow) episodeCount?.let { add("$it eps") }
                }
                if (metaBits.isNotEmpty()) {
                    Text(metaBits.joinToString(" · "), color = AccentPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (genres.isNotEmpty()) {
                    Text(
                        text = genres.joinToString(" · "),
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
        }

        // Full Synopsis Overview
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
                text = overview ?: "No description available.",
                color = TextPrimary,
                fontSize = 13.sp,
                lineHeight = 20.sp
            )
        }
    }
}

@Composable
private fun PreviewEpisodesTab(vm: AppViewModel, series: SeriesDetails) {
    val expandedSeasons by vm.previewExpandedSeasons.collectAsState()
    val seasons = remember(series.episodes) { series.episodes.map { it.season }.distinct().sorted() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(seasons, key = { it }) { season ->
            val episodesInSeason = series.episodes.filter { it.season == season }
            val expanded = expandedSeasons.contains(season)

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
                        .clickable { vm.togglePreviewSeason(season) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = if (expanded) AccentPrimary else TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Season $season", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("${episodesInSeason.size} episodes", color = TextTertiary, fontSize = 12.sp)
                }

                if (expanded) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        episodesInSeason.forEach { ep -> PreviewEpisodeRow(ep, vm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewEpisodeRow(ep: EpisodeDraft, vm: AppViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusSm))
            .clickable { vm.openPreviewEpisode(ep) }
            .padding(vertical = 8.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "E${ep.episodeNum} · ${ep.title ?: ""}",
            color = TextPrimary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        if (ep.runtimeMin != null) {
            Text("${ep.runtimeMin}m", color = TextTertiary, fontSize = 11.sp)
        }
    }
}

@Composable
private fun PreviewEpisodeDialog(vm: AppViewModel, ep: EpisodeDraft) {
    Dialog(onDismissRequest = { vm.closePreviewEpisode() }) {
        Surface(
            modifier = Modifier.clip(RoundedCornerShape(RadiusLg)),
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
                            .height(180.dp)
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
                        text = ep.overview ?: "No description available.",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { vm.closePreviewEpisode() }) {
                            Text("Close", color = TextSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
