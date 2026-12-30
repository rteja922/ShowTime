package com.watchtracker.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtracker.app.data.Item
import com.watchtracker.app.ui.components.CinematicEmptyState
import com.watchtracker.app.ui.components.ItemCard
import com.watchtracker.app.ui.components.SkeletonGrid
import com.watchtracker.app.ui.theme.*

private const val GRID_COLUMNS = 3

/** One banner shelf: "WATCH NEXT", "BACKLOG", "UP TO DATE", etc. - with its matching items. */
private data class LibrarySection(val key: String, val label: String, val items: List<Item>)

// Fixed display order for sectioned view
private val SHOW_SECTION_ORDER = listOf(
    "next_episode" to "Watch Next",
    "backlog" to "Backlog",
    "plan_to_watch" to "Plan to Watch",
    "up_to_date" to "Up To Date"
)
private val MOVIE_SECTION_ORDER = listOf(
    "plan_to_watch" to "Plan to Watch"
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: AppViewModel) {
    val type by vm.currentType.collectAsState()
    val items by vm.libraryItems.collectAsState()
    val loading by vm.libraryLoading.collectAsState()

    LaunchedEffect(type) { vm.loadLibrary() }

    val sections = remember(items, type) {
        buildSections(items, type, vm)
    }

    val listState = remember(type) { LazyListState() }

    LaunchedEffect(type, listState) {
        vm.scrollToTopEvents.collect { targetType ->
            if (targetType == type && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
                listState.animateScrollToItem(0)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            loading -> {
                SkeletonGrid(columns = GRID_COLUMNS, count = 9)
            }
            sections.isEmpty() -> {
                CinematicEmptyState(
                    icon = if (type == "show") Icons.Filled.Tv else Icons.Filled.LocalMovies,
                    title = "No ${if (type == "show") "shows" else "movies"} in library",
                    message = "Search for a title to add it to your tracking library.",
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    sections.forEach { section ->
                        stickyHeader(key = "header_${section.key}") {
                            SectionHeaderPill(label = section.label, count = section.items.size)
                        }
                        items(
                            section.items.chunked(GRID_COLUMNS),
                            key = { row -> "${section.key}_${row.first().id}" }
                        ) { rowItems ->
                            SectionRow(rowItems = rowItems, vm = vm)
                        }
                        item(key = "spacer_${section.key}") {
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Groups the flat item list into ordered, non-empty banner sections for the given type. */
private fun buildSections(
    items: List<Item>,
    type: String,
    vm: AppViewModel
): List<LibrarySection> {
    val typedItems = items.filter { it.type == type }
    val order = if (type == "show") SHOW_SECTION_ORDER else MOVIE_SECTION_ORDER
    return order.mapNotNull { (key, label) ->
        val matched = when (key) {
            "next_episode" -> typedItems.filter { it.status == "watching" && vm.watchBucketOf(it) == "next_episode" }
            "backlog" -> {
                val backlogItems = typedItems.filter { it.status == "watching" && vm.watchBucketOf(it) == "backlog" }
                backlogItems.sortedByDescending { it.latestUnwatchedAirDate?.let { d -> "$d 23:59:59" } ?: it.lastWatchedAt ?: it.addedAt }
            }
            else -> typedItems.filter { it.status == key }
        }

        if (matched.isEmpty()) null else LibrarySection(key, label, matched)
    }
}

/** Sticky Header Pill with CineTracker styling */
@Composable
private fun SectionHeaderPill(label: String, count: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Background)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(RadiusFull))
                .background(PanelRaised)
                .border(1.dp, Line, RoundedCornerShape(RadiusFull))
                .padding(horizontal = 16.dp, vertical = 7.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(AccentPrimary)
                )
                Text(
                    text = label.uppercase(),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = "·  $count",
                    color = TextTertiary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun SectionRow(rowItems: List<Item>, vm: AppViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        rowItems.forEach { item ->
            ItemCard(
                item = item,
                onClick = { vm.openItem(item.id, defaultTab = if (item.type == "show") "episodes" else "about") },
                modifier = Modifier.weight(1f),
                showYearAndStatus = false
            )
        }
        // Pad out an incomplete last row so cards keep the same width as full rows.
        repeat(GRID_COLUMNS - rowItems.size) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}
