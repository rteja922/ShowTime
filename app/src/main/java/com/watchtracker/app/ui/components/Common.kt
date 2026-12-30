package com.watchtracker.app.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.watchtracker.app.data.Item
import com.watchtracker.app.data.SeasonBanner
import com.watchtracker.app.ui.theme.*

/**
 * Status badge pill using CineTracker color tokens.
 */
@Composable
fun StatusChip(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bgColor, textColor, label) = when (status.lowercase()) {
        "watching" -> Triple(Watching.copy(alpha = 0.16f), Watching, "Watching")
        "completed" -> Triple(Completed.copy(alpha = 0.16f), Completed, "Completed")
        "dropped", "canceled", "cancelled" -> Triple(Dropped.copy(alpha = 0.16f), Dropped, if (status.lowercase() in listOf("canceled", "cancelled")) "Canceled" else "Dropped")
        "upcoming", "up_to_date", "in production", "planned", "pilot" -> {
            val lbl = when (status.lowercase()) {
                "up_to_date" -> "Up To Date"
                "upcoming" -> "Upcoming"
                else -> status.replace('_', ' ').split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            }
            Triple(Upcoming.copy(alpha = 0.16f), Upcoming, lbl)
        }
        "continuing", "returning series" -> Triple(Completed.copy(alpha = 0.16f), Completed, "Continuing")
        "ended" -> Triple(TextSecondary.copy(alpha = 0.14f), TextSecondary, "Ended")
        "plan_to_watch" -> Triple(TextSecondary.copy(alpha = 0.14f), TextSecondary, "Plan to Watch")
        else -> Triple(PanelSurface, TextSecondary, status.replace('_', ' ').replaceFirstChar { it.uppercase() })
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(RadiusFull))
            .background(bgColor)
            .border(0.5.dp, textColor.copy(alpha = 0.35f), RoundedCornerShape(RadiusFull))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/**
 * Sprocket Progress Bar (Filmstrip style)
 * Custom Canvas-drawn progress indicator styled like a film strip with perforation holes.
 */
@Composable
fun SprocketProgressBar(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val clamped = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    val isCompleted = clamped >= 0.999f
    val fillColor = if (isCompleted) Completed else AccentPrimary

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(PanelSurface)
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Fill progress
        val fillWidth = w * clamped
        if (fillWidth > 0f) {
            drawRoundRect(
                color = fillColor,
                topLeft = Offset.Zero,
                size = Size(fillWidth, h),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
        }

        // Filmstrip sprocket perforation holes overlay
        val holes = 9
        val step = w / holes
        for (i in 0 until holes) {
            val cx = (i + 0.5f) * step
            // Top and bottom sprocket notches
            drawCircle(
                color = Background.copy(alpha = 0.55f),
                radius = 1.2.dp.toPx(),
                center = Offset(cx, 1.8.dp.toPx())
            )
            drawCircle(
                color = Background.copy(alpha = 0.55f),
                radius = 1.2.dp.toPx(),
                center = Offset(cx, h - 1.8.dp.toPx())
            )
        }
    }
}

/**
 * Filter Chip Row with CineTracker pill design and optional count badge.
 */
@Composable
fun FilterChipRow(
    options: List<String>,
    labelFor: (String) -> String,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    countFor: ((String) -> Int)? = null
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = modifier.horizontalScroll(scrollState),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { opt ->
            val isActive = opt == selected
            val count = countFor?.invoke(opt)

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RadiusFull))
                    .background(
                        if (isActive) AccentGradient else Brush.linearGradient(listOf(PanelRaised, PanelRaised))
                    )
                    .border(
                        width = 1.dp,
                        color = if (isActive) AccentBright.copy(alpha = 0.6f) else Line,
                        shape = RoundedCornerShape(RadiusFull)
                    )
                    .clickable { onSelect(opt) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = labelFor(opt),
                        color = if (isActive) Background else TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                    )
                    if (count != null) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isActive) Background.copy(alpha = 0.2f) else PanelSurface)
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = count.toString(),
                                color = if (isActive) Background else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FilterTabColumn(
    options: List<String>,
    labelFor: (String) -> String,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { opt ->
            val isActive = opt == selected
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RadiusSm))
                    .background(if (isActive) AccentGradient else Brush.linearGradient(listOf(PanelRaised, PanelRaised)))
                    .border(1.dp, if (isActive) AccentBright.copy(alpha = 0.5f) else Line, RoundedCornerShape(RadiusSm))
                    .clickable { onSelect(opt) }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(
                    labelFor(opt),
                    color = if (isActive) Background else TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

/**
 * CineTracker Poster Fallback Card when posterUrl is absent
 */
@Composable
fun PosterFallback(
    title: String,
    type: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(2f / 3f)
            .background(
                Brush.verticalGradient(
                    listOf(PanelSurface, PanelRaised)
                )
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (type == "show") Icons.Filled.Tv else Icons.Filled.LocalMovies,
                contentDescription = null,
                tint = AccentPrimary.copy(alpha = 0.6f),
                modifier = Modifier.size(32.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (type == "show") "TV SERIES" else "FEATURE FILM",
                color = AccentPrimary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                color = TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Enhanced CineTracker Poster Card
 */
@Composable
fun ItemCard(
    item: Item,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showYearAndStatus: Boolean = false
) {
    val barProgress: Float? = when {
        item.type == "show" -> {
            val (watched, total) = if (item.episodes.isNotEmpty()) {
                item.episodes.count { it.watched } to item.episodes.size
            } else {
                item.watchedEpisodes to item.totalEpisodes
            }
            when {
                total > 0 -> (watched.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                item.status == "completed" -> 1f
                else -> null
            }
        }
        item.type == "movie" && item.status == "completed" -> 1f
        else -> null
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .clickable(onClick = onClick)
    ) {
        // Poster Image or Fallback
        val cardPosterUrl = item.activeSeasonPosterUrl ?: item.posterUrl
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            if (!cardPosterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = cardPosterUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PanelRaised)
                )
            } else {
                PosterFallback(title = item.title, type = item.type)
            }

            // Subtle gradient overlay at the bottom of the poster
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Panel.copy(alpha = 0.85f))
                        )
                    )
            )

            // Flush Watch Progress bar along the bottom edge of the image banner
            if (barProgress != null) {
                val clamped = if (barProgress.isNaN()) 0f else barProgress.coerceIn(0f, 1f)
                val fillColor = if (clamped >= 0.999f) Completed else AccentPrimary
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .align(Alignment.BottomCenter)
                        .background(PanelSurface.copy(alpha = 0.80f))
                ) {
                    if (clamped > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(clamped)
                                .background(fillColor)
                        )
                    }
                }
            }
        }

        // Details below poster
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Title
            Text(
                item.title,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp
            )

            // Year and Status Pill Row
            if (showYearAndStatus) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (item.year != null) {
                        Text(
                            item.year.toString(),
                            color = TextTertiary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Normal
                        )
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }

                    StatusChip(status = item.status)
                }
            }
        }
    }
}

/**
 * Shimmer / Skeleton Loading Card
 */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val translateAnim by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerTranslate"
    )

    val shimmerBrush = Brush.linearGradient(
        colors = listOf(
            PanelRaised,
            PanelSurface,
            PanelRaised
        ),
        start = Offset(translateAnim, translateAnim),
        end = Offset(translateAnim + 250f, translateAnim + 250f)
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(shimmerBrush)
        )
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(shimmerBrush)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .height(9.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(shimmerBrush)
            )
        }
    }
}

/**
 * Skeleton Grid for loading states
 */
@Composable
fun SkeletonGrid(
    columns: Int = 3,
    count: Int = 9,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val rows = (count + columns - 1) / columns
        for (r in 0 until rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (c in 0 until columns) {
                    SkeletonCard(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Cinematic Empty State
 */
@Composable
fun CinematicEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    ctaLabel: String? = null,
    onCta: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(AccentGradientSubtle)
                .border(1.dp, AccentPrimary.copy(alpha = 0.3f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = AccentPrimary,
                modifier = Modifier.size(34.dp)
            )
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = title,
            color = TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = message,
            color = TextSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center
        )

        if (!ctaLabel.isNullOrBlank() && onCta != null) {
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onCta,
                shape = RoundedCornerShape(RadiusFull),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentPrimary,
                    contentColor = Background
                )
            ) {
                Text(ctaLabel, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

/**
 * Eye Toggle for marking episodes/movies watched
 */
@Composable
fun EyeToggle(
    watched: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    IconButton(onClick = onToggle, enabled = enabled, modifier = modifier.size(34.dp)) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(if (watched) Watching.copy(alpha = 0.16f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (watched) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                contentDescription = when {
                    !enabled -> "Not yet aired"
                    watched -> "Mark unwatched"
                    else -> "Mark watched"
                },
                tint = when {
                    !enabled -> TextSecondary.copy(alpha = 0.35f)
                    watched -> Watching
                    else -> TextSecondary
                },
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

data class ResolvedHeroBanner(
    val imageUrl: String?,
    val isLandscape: Boolean,
    val ambientBackgroundUrl: String? = null
)

fun resolveHeroBanner(
    seriesBackdropUrl: String?,
    seriesPosterUrl: String?,
    seasonBanner: SeasonBanner?,
    seasonEpisodeImageUrl: String? = null
): ResolvedHeroBanner {
    val seasonBackdrop = seasonBanner?.backdropUrl?.takeIf { it.isNotBlank() }
    if (seasonBackdrop != null) {
        return ResolvedHeroBanner(imageUrl = seasonBackdrop, isLandscape = true)
    }
    val episodeStill = seasonEpisodeImageUrl?.takeIf { it.isNotBlank() }
    if (episodeStill != null) {
        return ResolvedHeroBanner(imageUrl = episodeStill, isLandscape = true)
    }
    val fallbackBackdrop = seriesBackdropUrl?.takeIf { it.isNotBlank() }
    if (fallbackBackdrop != null) {
        return ResolvedHeroBanner(imageUrl = fallbackBackdrop, isLandscape = true)
    }
    val seasonPoster = seasonBanner?.posterUrl?.takeIf { it.isNotBlank() }
    if (seasonPoster != null) {
        return ResolvedHeroBanner(
            imageUrl = seasonPoster,
            isLandscape = false,
            ambientBackgroundUrl = seasonPoster
        )
    }
    val fallbackPoster = seriesPosterUrl?.takeIf { it.isNotBlank() }
    return ResolvedHeroBanner(
        imageUrl = fallbackPoster,
        isLandscape = false,
        ambientBackgroundUrl = fallbackPoster
    )
}

@Composable
fun HeroBannerImage(
    banner: ResolvedHeroBanner,
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    Crossfade(
        targetState = banner,
        animationSpec = tween(durationMillis = 320),
        label = "heroBannerCrossfade",
        modifier = modifier
    ) { target ->
        Box(modifier = Modifier.fillMaxSize()) {
            val url = target.imageUrl
            if (!url.isNullOrBlank()) {
                AsyncImage(
                    model = target.ambientBackgroundUrl ?: url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.30f)
                )
                AsyncImage(
                    model = url,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(PanelSurface, Background)))
                )
            }
        }
    }
}
