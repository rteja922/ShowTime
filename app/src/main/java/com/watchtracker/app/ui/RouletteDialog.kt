package com.watchtracker.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.watchtracker.app.data.Item
import com.watchtracker.app.ui.components.PosterFallback
import com.watchtracker.app.ui.components.StatusChip
import com.watchtracker.app.ui.theme.*
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Roulette wheel icon used in the Library screen header.
 */
@Composable
fun RouletteWheelIcon(
    modifier: Modifier = Modifier,
    tint: Color = AccentPrimary
) {
    Canvas(modifier = modifier) {
        val diameter = size.minDimension
        val radius = diameter / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val outerRadius = radius - 1.5.dp.toPx()
        if (outerRadius <= 0f) return@Canvas

        // Outer ring
        drawCircle(
            color = tint,
            radius = outerRadius,
            center = center,
            style = Stroke(width = 1.8.dp.toPx())
        )

        // 8 alternating slices
        val slices = 8
        val sweep = 360f / slices
        for (i in 0 until slices) {
            val sliceColor = if (i % 2 == 0) tint else tint.copy(alpha = 0.25f)
            drawArc(
                color = sliceColor,
                startAngle = i * sweep,
                sweepAngle = sweep,
                useCenter = true,
                topLeft = Offset(center.x - outerRadius, center.y - outerRadius),
                size = Size(outerRadius * 2f, outerRadius * 2f)
            )
        }

        // Inner hub
        drawCircle(
            color = PanelRaised,
            radius = outerRadius * 0.38f,
            center = center
        )
        drawCircle(
            color = tint,
            radius = outerRadius * 0.2f,
            center = center
        )
    }
}

/**
 * Roulette Modal Dialog that picks a random item from the supplied candidate pool.
 */
@Composable
fun RouletteDialog(
    type: String, // "show" or "movie"
    candidates: List<Item>,
    onDismiss: () -> Unit,
    onItemSelected: (Long) -> Unit
) {
    val rotation = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    var isSpinning by remember { mutableStateOf(false) }
    var resultItem by remember { mutableStateOf<Item?>(null) }
    var showResultPopup by remember { mutableStateOf(false) }

    fun spin() {
        if (isSpinning || candidates.isEmpty()) return
        coroutineScope.launch {
            isSpinning = true
            showResultPopup = false
            // Pick a random winner from candidates
            val picked = candidates.random()
            resultItem = picked

            // Multi-turn spin with random angle offset
            val extraTurns = 5 + Random.nextInt(3)
            val randomOffset = Random.nextFloat() * 360f
            val targetRotation = rotation.value + (extraTurns * 360f) + randomOffset

            rotation.animateTo(
                targetValue = targetRotation,
                animationSpec = tween(
                    durationMillis = 2600,
                    easing = FastOutSlowInEasing
                )
            )
            isSpinning = false
            showResultPopup = true
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Background.copy(alpha = 0.84f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* Consumes click to prevent dismissing */ },
                shape = RoundedCornerShape(RadiusXl),
                color = Panel,
                border = BorderStroke(1.dp, Line),
                shadowElevation = 12.dp
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Header row with Title & Close button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (type == "show") "Shows Roulette" else "Movies Roulette",
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Close",
                                    tint = TextSecondary
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        // Subtitle prompt
                        Text(
                            text = "Can't decide what to watch next?\nSpin the wheel to pick from your current tracking pool!",
                            color = TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )

                        Spacer(Modifier.height(20.dp))

                        if (candidates.isEmpty()) {
                            // Empty pool warning
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(240.dp)
                                    .clip(RoundedCornerShape(RadiusMd))
                                    .background(PanelRaised)
                                    .border(1.dp, Line, RoundedCornerShape(RadiusMd)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (type == "show") {
                                        "No shows available to pick from."
                                    } else {
                                        "No Plan to Watch movies available to pick from."
                                    },
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(24.dp)
                                )
                            }
                        } else {
                            // Roulette Wheel Container
                            Box(
                                modifier = Modifier.size(240.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                // Pointer at 12 o'clock
                                Canvas(
                                    modifier = Modifier
                                        .size(24.dp, 20.dp)
                                        .align(Alignment.TopCenter)
                                        .offset(y = (-6).dp)
                                ) {
                                    val path = Path().apply {
                                        moveTo(0f, 0f)
                                        lineTo(size.width, 0f)
                                        lineTo(size.width / 2f, size.height)
                                        close()
                                    }
                                    drawPath(path, color = AccentPrimary)
                                }

                                // Spinning Segmented Wheel
                                Canvas(
                                    modifier = Modifier
                                        .size(220.dp)
                                        .graphicsLayer {
                                            rotationZ = rotation.value
                                        }
                                ) {
                                    val diameter = size.minDimension
                                    val radius = diameter / 2f
                                    if (radius <= 0f) return@Canvas
                                    val center = Offset(size.width / 2f, size.height / 2f)
                                    val numSegments = 8
                                    val sweepAngle = 360f / numSegments

                                    for (i in 0 until numSegments) {
                                        val sliceColor = if (i % 2 == 0) PanelRaised else AccentPrimary
                                        drawArc(
                                            color = sliceColor,
                                            startAngle = i * sweepAngle,
                                            sweepAngle = sweepAngle,
                                            useCenter = true,
                                            topLeft = Offset.Zero,
                                            size = Size(diameter, diameter)
                                        )
                                    }

                                    // Spoke dividers
                                    for (i in 0 until numSegments) {
                                        val rad = Math.toRadians((i * sweepAngle).toDouble())
                                        val endX = (center.x + radius * cos(rad)).toFloat()
                                        val endY = (center.y + radius * sin(rad)).toFloat()
                                        drawLine(
                                            color = Line,
                                            start = center,
                                            end = Offset(endX, endY),
                                            strokeWidth = 2.dp.toPx()
                                        )
                                    }

                                    // Outer rim
                                    drawCircle(
                                        color = Line,
                                        radius = radius - 1.dp.toPx(),
                                        center = center,
                                        style = Stroke(width = 3.dp.toPx())
                                    )

                                    // Outer rim decorative pegs
                                    val totalPegs = numSegments * 2
                                    val pegSweep = 360.0 / totalPegs
                                    for (p in 0 until totalPegs) {
                                        val rad = Math.toRadians(p * pegSweep)
                                        val pegRadius = (radius - 5.dp.toPx()).coerceAtLeast(0f)
                                        val pegX = (center.x + pegRadius * cos(rad)).toFloat()
                                        val pegY = (center.y + pegRadius * sin(rad)).toFloat()
                                        drawCircle(
                                            color = TextPrimary.copy(alpha = 0.8f),
                                            radius = 2.5.dp.toPx(),
                                            center = Offset(pegX, pegY)
                                        )
                                    }

                                    // Inner center ring shadow
                                    drawCircle(
                                        color = Background,
                                        radius = radius * 0.36f,
                                        center = center
                                    )
                                }

                                // Center "Spin" button
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(CircleShape)
                                        .background(if (isSpinning) PanelRaised else AccentPrimary)
                                        .border(2.dp, if (isSpinning) Line else AccentBright, CircleShape)
                                        .clickable(enabled = !isSpinning) { spin() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (isSpinning) "..." else "Spin",
                                        color = if (isSpinning) TextSecondary else Background,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                    }

                    // Result Popup Overlay Card
                    val item = resultItem
                    if (showResultPopup && item != null) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(RoundedCornerShape(RadiusXl))
                                .background(Background.copy(alpha = 0.88f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { /* Scrim */ },
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .clickable {
                                        onItemSelected(item.id)
                                        onDismiss()
                                    },
                                shape = RoundedCornerShape(RadiusLg),
                                color = PanelRaised,
                                border = BorderStroke(1.5.dp, AccentPrimary.copy(alpha = 0.85f)),
                                shadowElevation = 12.dp
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp)
                                    ) {
                                    IconButton(
                                        onClick = { showResultPopup = false },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Close suggestion",
                                            tint = TextSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "ROULETTE PICK",
                                            color = AccentPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 1.sp
                                        )

                                        Spacer(Modifier.height(10.dp))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // Poster thumbnail
                                            Box(
                                                modifier = Modifier
                                                    .width(72.dp)
                                                    .height(108.dp)
                                                    .clip(RoundedCornerShape(RadiusSm))
                                                    .background(Panel)
                                                    .border(0.5.dp, Line, RoundedCornerShape(RadiusSm))
                                            ) {
                                                if (!item.posterUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = item.posterUrl,
                                                        contentDescription = item.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    PosterFallback(title = item.title, type = item.type)
                                                }
                                            }

                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = item.title,
                                                    color = TextPrimary,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )

                                                val year = item.year?.toString()
                                                val typeLabel = if (item.type == "show") "TV Show" else "Movie"
                                                val meta = listOfNotNull(typeLabel, year).joinToString(" • ")
                                                Text(
                                                    text = meta,
                                                    color = TextSecondary,
                                                    fontSize = 12.sp
                                                )

                                                StatusChip(status = item.status)
                                            }
                                        }

                                        Spacer(Modifier.height(14.dp))

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(RadiusFull))
                                                .background(AccentGradient)
                                                .padding(vertical = 11.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "Tap to View Details",
                                                color = Background,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
