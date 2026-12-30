package com.watchtracker.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// CineTracker Dark Theme Color Palette
val Background = Color(0xFF0B0B0F)       // --bg-base
val Panel = Color(0xFF14141A)            // --bg-elevated
val PanelRaised = Color(0xFF1B1B23)      // --bg-raised
val PanelSurface = Color(0xFF22222D)     // --bg-surface
val PanelGlass = Color(0xC7101016)       // --bg-glass (rgba(16,16,22,0.78))

val TextPrimary = Color(0xFFF8FAFC)      // --text-primary
val TextSecondary = Color(0xFF94A3B8)    // --text-secondary
val TextTertiary = Color(0xFF64748B)     // --text-tertiary

// Backward-compatibility aliases
val Cream = TextPrimary
val Muted = TextSecondary

// Accent Colors
val AccentPrimary = Color(0xFFF59E0B)    // --accent-primary (Amber/Gold)
val AccentBright = Color(0xFFFBBF24)     // --accent-bright
val AccentSecondary = Color(0xFFEA580C)  // --accent-secondary (Flame orange)
val AccentPurple = Color(0xFF8B5CF6)     // --accent-purple
val Marigold = AccentPrimary             // Alias for existing code

// Status Colors
val Watching = Color(0xFF06B6D4)         // --watching (Cyan)
val Completed = Color(0xFF10B981)        // --completed (Green)
val Dropped = Color(0xFFF43F5E)          // --dropped (Rose)
val Upcoming = Color(0xFF3B82F6)         // --upcoming (Blue)
val PlanToWatch = Color(0xFF94A3B8)      // --plan_to_watch (Muted)

val Line = Color(0xFF262633)             // Subtle card and divider outline
val ErrorRed = Color(0xFFF43F5E)         // Error / destructive action

// CineTracker Gradients
val AccentGradient = Brush.linearGradient(
    colors = listOf(AccentPrimary, AccentSecondary)
)
val AccentGradientSubtle = Brush.linearGradient(
    colors = listOf(Color(0x2EF59E0B), Color(0x0FEA580C))
)
val AccentGradientBright = Brush.linearGradient(
    colors = listOf(AccentBright, Color(0xFFF97316))
)
val CardGradient = Brush.verticalGradient(
    colors = listOf(Color(0xFF191922), Color(0xFF14141A))
)

// Border Radii
val RadiusXs = 6.dp
val RadiusSm = 10.dp
val RadiusMd = 14.dp
val RadiusLg = 18.dp
val RadiusXl = 22.dp
val RadiusFull = 9999.dp

private val WatchTrackerColorScheme = darkColorScheme(
    primary = AccentPrimary,
    onPrimary = Background,
    primaryContainer = PanelRaised,
    onPrimaryContainer = AccentBright,
    background = Background,
    onBackground = TextPrimary,
    surface = Panel,
    onSurface = TextPrimary,
    surfaceVariant = PanelRaised,
    onSurfaceVariant = TextSecondary,
    outline = Line,
    error = ErrorRed
)

@Composable
fun WatchTrackerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WatchTrackerColorScheme,
        content = content
    )
}
