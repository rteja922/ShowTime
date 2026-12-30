package com.watchtracker.app.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.watchtracker.app.ui.theme.AccentPrimary
import com.watchtracker.app.ui.theme.AccentPurple
import com.watchtracker.app.ui.theme.Watching

/**
 * CineTracker Ambient Glow effect:
 * 3 large blurred radial gradients (amber, purple, cyan) with slow breathing animation
 * that create a subtle cinematic atmosphere without distracting from content.
 */
@Composable
fun AmbientGlow(modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "ambientGlow")

    // Slow breathing animation (14s to 20s cycles)
    val pulse1 by infiniteTransition.animateFloat(
        initialValue = 0.04f,
        targetValue = 0.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(16000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse1"
    )

    val pulse2 by infiniteTransition.animateFloat(
        initialValue = 0.03f,
        targetValue = 0.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(19000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse2"
    )

    val pulse3 by infiniteTransition.animateFloat(
        initialValue = 0.03f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(14000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse3"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Top-left Amber glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    AccentPrimary.copy(alpha = pulse1),
                    Color.Transparent
                ),
                center = Offset(w * 0.15f, h * 0.08f),
                radius = w * 0.75f
            ),
            radius = w * 0.75f,
            center = Offset(w * 0.15f, h * 0.08f)
        )

        // Middle-right Purple glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    AccentPurple.copy(alpha = pulse2),
                    Color.Transparent
                ),
                center = Offset(w * 0.95f, h * 0.45f),
                radius = w * 0.7f
            ),
            radius = w * 0.7f,
            center = Offset(w * 0.95f, h * 0.45f)
        )

        // Bottom-left Cyan glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Watching.copy(alpha = pulse3),
                    Color.Transparent
                ),
                center = Offset(w * 0.1f, h * 0.85f),
                radius = w * 0.8f
            ),
            radius = w * 0.8f,
            center = Offset(w * 0.1f, h * 0.85f)
        )
    }
}
