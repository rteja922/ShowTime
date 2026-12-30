package com.watchtracker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.watchtracker.app.data.MonthlyEpisodeCount
import com.watchtracker.app.data.WeeklyEpisodeCount
import com.watchtracker.app.ui.components.ItemCard
import com.watchtracker.app.ui.theme.*

/** Full-screen breakdown of episodes watched per week, opened by tapping the "Episodes
 *  watched" stat card on the Profile tab. */
@Composable
fun WeeklyEpisodesDialog(vm: AppViewModel) {
    val weekly by vm.weeklyEpisodes.collectAsState()
    val monthly by vm.monthlyEpisodes.collectAsState()
    val avgPerWeek by vm.avgEpisodesPerWeek.collectAsState()
    val remaining by vm.remainingEpisodes.collectAsState()

    Dialog(
        onDismissRequest = { vm.closeWeeklyEpisodes() },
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
                        "Episodes Watched", color = TextPrimary, fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.closeWeeklyEpisodes() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val w = weekly
                    when {
                        w == null -> Text("Loading…", color = TextSecondary, fontSize = 13.sp)
                        w.all { it.count == 0 } -> Text(
                            "No episodes watched in the last 12 weeks yet.",
                            color = TextSecondary, fontSize = 13.sp
                        )
                        else -> {
                            val total = w.sumOf { it.count }
                            Text(
                                "$total episodes over the last 12 weeks",
                                color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Medium
                            )
                            WeeklyEpisodesChart(w)
                        }
                    }

                    val m = monthly
                    when {
                        m == null -> {}
                        m.all { it.count == 0 } -> {}
                        else -> {
                            val total = m.sumOf { it.count }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "$total episodes over the last 12 months",
                                color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Medium
                            )
                            MonthlyEpisodesChart(m)
                        }
                    }

                    val avg = avgPerWeek
                    if (avg != null) {
                        AverageEpisodesPerWeekCard(avg)
                    }

                    val rem = remaining
                    if (avg != null && rem != null) {
                        CatchUpEstimateCard(
                            remaining = rem,
                            avgPerWeek = avg,
                            watchedThisWeek = weekly?.lastOrNull()?.count ?: 0
                        )
                    }
                }
            }
        }
    }
}

/** Full-screen "Movies Watched" view, opened by tapping the "Movies watched" stat card on the
 *  Profile tab. Two tabs: List (the actual completed movies, in the same poster-grid layout as
 *  the Movies tab) and Stats (all the charts/estimates that used to be the dialog's only
 *  content). */
@Composable
fun MoviesWatchedDialog(vm: AppViewModel) {
    var tab by remember { mutableStateOf("list") }

    Dialog(
        onDismissRequest = { vm.closeMoviesWatched() },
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
                        "Movies Watched", color = TextPrimary, fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.closeMoviesWatched() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatsDialogTabButton("List", tab == "list") { tab = "list" }
                    StatsDialogTabButton("Stats", tab == "stats") { tab = "stats" }
                }

                Box(Modifier.weight(1f)) {
                    if (tab == "list") MoviesWatchedListTab(vm) else MoviesWatchedStatsTab(vm)
                }
            }
        }
    }
}

@Composable
private fun MoviesWatchedListTab(vm: AppViewModel) {
    val movies by vm.moviesWatchedList.collectAsState()

    Box(Modifier.fillMaxSize()) {
        val m = movies
        when {
            m == null -> Text(
                "Loading…", color = TextSecondary, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.Center)
            )
            m.isEmpty() -> Text(
                "No movies watched yet.", color = TextSecondary, fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center)
            )
            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(m.chunked(MOVIES_WATCHED_GRID_COLUMNS), key = { row -> row.first().id }) { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { item ->
                            ItemCard(
                                item = item,
                                onClick = { vm.closeMoviesWatched(); vm.openItem(item.id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(MOVIES_WATCHED_GRID_COLUMNS - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private const val MOVIES_WATCHED_GRID_COLUMNS = 3

@Composable
private fun MoviesWatchedStatsTab(vm: AppViewModel) {
    val weekly by vm.weeklyMovies.collectAsState()
    val monthly by vm.monthlyMovies.collectAsState()
    val avgPerWeek by vm.avgMoviesPerWeek.collectAsState()
    val remaining by vm.remainingMovies.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val w = weekly
        when {
            w == null -> Text("Loading…", color = TextSecondary, fontSize = 13.sp)
            w.all { it.count == 0 } -> Text(
                "No movies watched in the last 12 weeks yet.",
                color = TextSecondary, fontSize = 13.sp
            )
            else -> {
                val total = w.sumOf { it.count }
                Text(
                    "$total movies over the last 12 weeks",
                    color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Medium
                )
                WeeklyEpisodesChart(w, unitLabel = "Movies")
            }
        }

        val m = monthly
        when {
            m == null -> {}
            m.all { it.count == 0 } -> {}
            else -> {
                val total = m.sumOf { it.count }
                Spacer(Modifier.height(4.dp))
                Text(
                    "$total movies over the last 12 months",
                    color = TextTertiary, fontSize = 13.sp, fontWeight = FontWeight.Medium
                )
                MonthlyEpisodesChart(m, unitLabel = "Movies")
            }
        }

        val avg = avgPerWeek
        if (avg != null) {
            AverageEpisodesPerWeekCard(avg, unitLabel = "movies", weeks = 24)
        }

        val rem = remaining
        if (avg != null && rem != null) {
            CatchUpEstimateCard(
                remaining = rem,
                avgPerWeek = avg,
                watchedThisWeek = weekly?.lastOrNull()?.count ?: 0,
                unitLabel = "movies",
                caughtUpSubtext = "No unwatched movies in your plan to watch list."
            )
        }
    }
}

@Composable
private fun StatsDialogTabButton(label: String, active: Boolean, onClick: () -> Unit) {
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
internal fun WeeklyEpisodesChart(weekly: List<WeeklyEpisodeCount>, unitLabel: String = "Episodes") {
    val maxCount = (weekly.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    val barAreaHeight = 180.dp
    val weekStartFormat = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US) }

    fun weekNumberLabel(weekStart: String): String = try {
        val date = weekStartFormat.parse(weekStart)
        if (date == null) {
            ""
        } else {
            val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            cal.firstDayOfWeek = java.util.Calendar.MONDAY
            cal.minimalDaysInFirstWeek = 4
            cal.time = date
            "W${cal.get(java.util.Calendar.WEEK_OF_YEAR)}"
        }
    } catch (e: Exception) {
        ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .padding(16.dp)
    ) {
        Text("$unitLabel watched per week", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(barAreaHeight),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    unitLabel,
                    color = TextTertiary,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .wrapContentWidth(unbounded = true)
                        .rotate(-90f)
                )
            }
            Spacer(Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(barAreaHeight),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    weekly.forEach { w ->
                        val fraction = (w.count.toFloat() / maxCount.toFloat()).coerceIn(0f, 1f)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            if (w.count > 0) {
                                Text(w.count.toString(), color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .fillMaxWidth(0.6f)
                                    .fillMaxHeight(fraction.coerceAtLeast(0.02f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(AccentGradient)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    weekly.forEach { w ->
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(weekNumberLabel(w.weekStart), color = TextTertiary, fontSize = 8.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Per Week",
                    color = TextTertiary,
                    fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
internal fun MonthlyEpisodesChart(monthly: List<MonthlyEpisodeCount>, unitLabel: String = "Episodes") {
    val maxCount = (monthly.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    val barAreaHeight = 180.dp
    val monthStartFormat = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US) }
    val monthNameFormat = remember { java.text.SimpleDateFormat("MMM", java.util.Locale.US) }

    fun monthInitial(monthStart: String): String = try {
        val date = monthStartFormat.parse(monthStart)
        if (date == null) "" else monthNameFormat.format(date).take(1)
    } catch (e: Exception) {
        ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .padding(16.dp)
    ) {
        Text("$unitLabel watched per month", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(barAreaHeight),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    unitLabel,
                    color = TextTertiary,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .wrapContentWidth(unbounded = true)
                        .rotate(-90f)
                )
            }
            Spacer(Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(barAreaHeight),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    monthly.forEach { mo ->
                        val fraction = (mo.count.toFloat() / maxCount.toFloat()).coerceIn(0f, 1f)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            if (mo.count > 0) {
                                Text(mo.count.toString(), color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .fillMaxWidth(0.6f)
                                    .fillMaxHeight(fraction.coerceAtLeast(0.02f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(AccentGradient)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    monthly.forEach { mo ->
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(monthInitial(mo.monthStart), color = TextTertiary, fontSize = 9.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Per Month",
                    color = TextTertiary,
                    fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
internal fun AverageEpisodesPerWeekCard(
    avgPerWeek: Double,
    unitLabel: String = "episodes",
    weeks: Int = 12
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .padding(16.dp)
    ) {
        Text(
            String.format(java.util.Locale.US, "%.1f", avgPerWeek),
            color = AccentPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold
        )
        Text("Average $unitLabel viewed per week", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text("Based on all $unitLabel watched in the last $weeks weeks", color = TextTertiary, fontSize = 11.sp)
    }
}

@Composable
internal fun CatchUpEstimateCard(
    remaining: Int,
    avgPerWeek: Double,
    watchedThisWeek: Int = 0,
    unitLabel: String = "episodes",
    caughtUpSubtext: String = "No unwatched episodes in your tracked shows."
) {
    val dateFormat = remember { java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US) }

    val (headline, subtext) = when {
        remaining <= 0 -> "You're all caught up!" to caughtUpSubtext
        avgPerWeek <= 0.0 -> "Not enough data" to "Watch a few $unitLabel to get a catch-up estimate."
        else -> {
            val targetCal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            when {
                remaining < avgPerWeek -> {
                    val daysNeeded = kotlin.math.ceil((remaining / avgPerWeek) * 7).toInt().coerceAtLeast(1)
                    targetCal.add(java.util.Calendar.DAY_OF_MONTH, daysNeeded)
                }
                watchedThisWeek <= avgPerWeek -> {
                    while (targetCal.get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.MONDAY) {
                        targetCal.add(java.util.Calendar.DAY_OF_MONTH, -1)
                    }
                    val remainingAtWeekStart = remaining + watchedThisWeek
                    val daysFromWeekStart = kotlin.math.ceil((remainingAtWeekStart / avgPerWeek) * 7).toInt()
                    targetCal.add(java.util.Calendar.DAY_OF_MONTH, daysFromWeekStart)
                }
                else -> {
                    while (targetCal.get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.MONDAY) {
                        targetCal.add(java.util.Calendar.DAY_OF_MONTH, -1)
                    }
                    targetCal.add(java.util.Calendar.DAY_OF_MONTH, 7)
                    val daysFromEndOfWeek = kotlin.math.ceil((remaining / avgPerWeek) * 7).toInt()
                    targetCal.add(java.util.Calendar.DAY_OF_MONTH, daysFromEndOfWeek)
                }
            }
            val remainingLabel = if (remaining == 1 && unitLabel.endsWith("s")) unitLabel.dropLast(1) else unitLabel
            dateFormat.format(targetCal.time) to "$remaining $remainingLabel left, at ${String.format(java.util.Locale.US, "%.1f", avgPerWeek)}/week"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .padding(16.dp)
    ) {
        Text(headline, color = AccentPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Estimated date of catch up", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(subtext, color = TextTertiary, fontSize = 11.sp)
    }
}
