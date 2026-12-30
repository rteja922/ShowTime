package com.watchtracker.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.watchtracker.app.data.SearchResult
import com.watchtracker.app.ui.components.CinematicEmptyState
import com.watchtracker.app.ui.components.PosterFallback
import com.watchtracker.app.ui.components.SkeletonCard
import com.watchtracker.app.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

@Composable
fun SearchScreen(vm: AppViewModel) {
    val query by vm.searchQuery.collectAsState()
    val results by vm.searchResults.collectAsState()
    val error by vm.searchError.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Discover Header Title
            Text(
                text = "Discover",
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            Text(
                text = "Trending, top rated & catalog search",
                color = TextTertiary,
                fontSize = 12.sp
            )

            Spacer(Modifier.height(14.dp))

            // CineTracker Styled Search Bar with Glow Outline
            OutlinedTextField(
                value = query,
                onValueChange = { vm.onSearchQueryChange(it) },
                placeholder = { Text("Search shows or movies…", color = TextTertiary, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = "Search",
                        tint = if (query.isNotBlank()) AccentPrimary else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (query.isNotBlank()) {
                        IconButton(onClick = { vm.onSearchQueryChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear", tint = TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(RadiusFull),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = AccentPrimary,
                    unfocusedBorderColor = Line,
                    focusedContainerColor = PanelRaised,
                    unfocusedContainerColor = Panel,
                    cursorColor = AccentPrimary
                )
            )
        }

        Box(Modifier.fillMaxSize()) {
            when {
                query.isBlank() -> {
                    DiscoverFeed(vm)
                }
                error != null -> {
                    CinematicEmptyState(
                        icon = Icons.Filled.Close,
                        title = "Search Error",
                        message = error ?: "An error occurred while querying the catalog.",
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                results.isEmpty() -> {
                    CinematicEmptyState(
                        icon = Icons.Filled.Search,
                        title = "No Matches Found",
                        message = "We couldn't find anything matching \"$query\". Check your spelling or try another title.",
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)
                    ) {
                        items(results, key = { "${it.result.source}_${it.result.type}_${it.result.tvdbId}" }) { ui ->
                            SearchResultRow(
                                ui = ui,
                                onClick = {
                                    if (ui.existingItemId != null) {
                                        vm.openItem(ui.existingItemId)
                                    } else {
                                        vm.openPreview(ui)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverFeed(vm: AppViewModel) {
    val mode by vm.discoverMode.collectAsState()
    val topRatedYear by vm.topRatedYear.collectAsState()
    val shows by vm.discoverShows.collectAsState()
    val movies by vm.discoverMovies.collectAsState()
    val loading by vm.discoverLoading.collectAsState()
    val refreshing by vm.discoverRefreshing.collectAsState()
    val error by vm.discoverError.collectAsState()
    val quickAddingKeys by vm.quickAddingKeys.collectAsState()

    val canPullToRefresh = !loading && (shows.size < 20 || movies.size < 20)
    val pullToRefreshState = rememberPullToRefreshState()

    LaunchedEffect(Unit) {
        vm.loadDiscover()
    }

    LaunchedEffect(pullToRefreshState.isRefreshing) {
        if (pullToRefreshState.isRefreshing) {
            val started = if (canPullToRefresh) vm.pullRefreshDiscover() else false
            if (!started) {
                pullToRefreshState.endRefresh()
            }
        }
    }

    LaunchedEffect(refreshing) {
        if (!refreshing && pullToRefreshState.isRefreshing) {
            pullToRefreshState.endRefresh()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .then(
                if (canPullToRefresh || pullToRefreshState.isRefreshing) {
                    Modifier.nestedScroll(pullToRefreshState.nestedScrollConnection)
                } else {
                    Modifier
                }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Mode dropdown (Trending / Top Rated) + iPhone-style horizontal Year scroller
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DiscoverModeDropdown(
                    mode = mode,
                    onSelect = { vm.setDiscoverMode(it) }
                )

                if (mode == "top_rated") {
                    HorizontalYearWheelPicker(
                        selectedYear = topRatedYear,
                        onYearSelected = { vm.setTopRatedYear(it) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val err = error
            if (err != null && !loading && shows.isEmpty() && movies.isEmpty()) {
                CinematicEmptyState(
                    icon = Icons.Filled.Explore,
                    title = "Couldn't Load Discover",
                    message = err,
                    ctaLabel = "Retry",
                    onCta = { vm.loadDiscover(forceRefresh = true) }
                )
            } else {
                if (err != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(RadiusSm))
                            .background(Panel)
                            .border(1.dp, ErrorRed.copy(alpha = 0.4f), RoundedCornerShape(RadiusSm))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = err,
                            color = ErrorRed,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Retry",
                            color = AccentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { vm.loadDiscover(forceRefresh = true) }
                        )
                    }
                }

                DiscoverCarouselSection(
                    title = "TV Shows",
                    items = shows,
                    loading = loading,
                    quickAddingKeys = quickAddingKeys,
                    keyFor = { vm.discoverItemKey(it) },
                    onCardClick = { vm.openPreview(SearchResultUi(it, null), fromDiscover = true) },
                    onQuickAdd = { vm.quickAddDiscoverItem(it) }
                )

                DiscoverCarouselSection(
                    title = "Movies",
                    items = movies,
                    loading = loading,
                    quickAddingKeys = quickAddingKeys,
                    keyFor = { vm.discoverItemKey(it) },
                    onCardClick = { vm.openPreview(SearchResultUi(it, null), fromDiscover = true) },
                    onQuickAdd = { vm.quickAddDiscoverItem(it) }
                )
            }
        }

        if (pullToRefreshState.verticalOffset > 0f || pullToRefreshState.isRefreshing) {
            PullToRefreshContainer(
                state = pullToRefreshState,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = PanelRaised,
                contentColor = AccentPrimary
            )
        }
    }
}

@Composable
private fun DiscoverModeDropdown(
    mode: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val label = if (mode == "top_rated") "Top Rated" else "Trending"

    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(RadiusFull))
                .background(PanelRaised)
                .border(1.dp, AccentPrimary.copy(alpha = 0.45f), RoundedCornerShape(RadiusFull))
                .clickable { expanded = true }
                .padding(start = 14.dp, top = 7.dp, end = 10.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = "Switch view",
                tint = AccentPrimary,
                modifier = Modifier.size(18.dp)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(PanelRaised)
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Trending",
                        color = if (mode == "trending") AccentPrimary else TextPrimary,
                        fontWeight = if (mode == "trending") FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp
                    )
                },
                onClick = {
                    expanded = false
                    onSelect("trending")
                }
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Top Rated",
                        color = if (mode == "top_rated") AccentPrimary else TextPrimary,
                        fontWeight = if (mode == "top_rated") FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp
                    )
                },
                onClick = {
                    expanded = false
                    onSelect("top_rated")
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HorizontalYearWheelPicker(
    selectedYear: Int?,
    onYearSelected: (Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentYear = remember { Calendar.getInstance().get(Calendar.YEAR) }
    val years = remember(currentYear) { listOf<Int?>(null) + (currentYear downTo 1970).toList() }
    val initialIndex = remember(years) { years.indexOf(selectedYear).coerceAtLeast(0) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val snapFlingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val coroutineScope = rememberCoroutineScope()
    val currentOnYearSelected by rememberUpdatedState(onYearSelected)

    val centeredIndex by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isEmpty()) {
                initialIndex
            } else {
                val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
                visible.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index ?: initialIndex
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                val idx = centeredIndex.coerceIn(0, years.lastIndex)
                currentOnYearSelected(years[idx])
            }
    }

    LaunchedEffect(selectedYear) {
        val target = years.indexOf(selectedYear)
        if (target >= 0 && !listState.isScrollInProgress && target != centeredIndex) {
            listState.scrollToItem(target)
        }
    }

    BoxWithConstraints(
        modifier = modifier.height(34.dp),
        contentAlignment = Alignment.Center
    ) {
        val itemWidth = 54.dp
        val horizontalPad = ((maxWidth - itemWidth) / 2).coerceAtLeast(0.dp)

        // Centered selection lens (iOS picker highlight)
        Box(
            modifier = Modifier
                .width(itemWidth)
                .height(30.dp)
                .clip(RoundedCornerShape(RadiusFull))
                .background(PanelRaised)
                .border(1.dp, AccentPrimary.copy(alpha = 0.45f), RoundedCornerShape(RadiusFull))
        )

        LazyRow(
            state = listState,
            flingBehavior = snapFlingBehavior,
            contentPadding = PaddingValues(horizontal = horizontalPad),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(years, key = { _, y -> y ?: -1 }) { index, year ->
                val distance = abs(index - centeredIndex)
                val label = year?.toString() ?: "All"
                val isCenter = distance == 0
                val textAlpha = when (distance) {
                    0 -> 1f
                    1 -> 0.65f
                    else -> 0.35f
                }

                Box(
                    modifier = Modifier
                        .width(itemWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(RadiusFull))
                        .clickable {
                            coroutineScope.launch {
                                listState.animateScrollToItem(index)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (isCenter) AccentPrimary else TextSecondary,
                        fontSize = if (isCenter) 13.sp else if (distance == 1) 12.sp else 11.sp,
                        fontWeight = if (isCenter) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.alpha(textAlpha)
                    )
                }
            }
        }

        // Subtle edge fade gradients
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(24.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Background, Color.Transparent)))
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(24.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Color.Transparent, Background)))
        )
    }
}

@Composable
private fun DiscoverCarouselSection(
    title: String,
    items: List<SearchResult>,
    loading: Boolean,
    quickAddingKeys: Set<String>,
    keyFor: (SearchResult) -> String,
    onCardClick: (SearchResult) -> Unit,
    onQuickAdd: (SearchResult) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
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
                text = title.uppercase(),
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            if (!loading && items.isNotEmpty()) {
                Text(
                    text = "·  ${items.size}",
                    color = TextTertiary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // Sized so 3 poster cards fit cleanly across the width with a peek of the 4th card
            val cardWidth = ((maxWidth - 32.dp - 20.dp) / 3.12f).coerceIn(92.dp, 140.dp)

            when {
                loading -> {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(4) {
                            SkeletonCard(modifier = Modifier.width(cardWidth))
                        }
                    }
                }
                items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(RadiusMd))
                            .background(Panel)
                            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                            .padding(vertical = 22.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No ${title.lowercase()} available right now.",
                            color = TextTertiary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                else -> {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(items, key = { keyFor(it) }) { item ->
                            val adding = keyFor(item) in quickAddingKeys
                            DiscoverPosterCard(
                                item = item,
                                isAdding = adding,
                                onClick = { onCardClick(item) },
                                onQuickAdd = { onQuickAdd(item) },
                                modifier = Modifier.width(cardWidth)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverPosterCard(
    item: SearchResult,
    isAdding: Boolean,
    onClick: () -> Unit,
    onQuickAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
        ) {
            if (!item.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.posterUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PanelRaised)
                )
            } else {
                PosterFallback(title = item.title, type = item.type)
            }

            // Bottom gradient scrim for rating legibility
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

            // Top-right quick-add (+) button
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(PanelGlass)
                    .border(1.dp, AccentPrimary.copy(alpha = 0.65f), CircleShape)
                    .clickable(enabled = !isAdding, onClick = onQuickAdd),
                contentAlignment = Alignment.Center
            ) {
                if (isAdding) {
                    CircularProgressIndicator(
                        color = AccentPrimary,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(13.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Add to library",
                        tint = AccentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Bottom-left rating badge
            val rating = item.rating
            if (rating != null && rating > 0.0) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(RadiusFull))
                        .background(PanelGlass)
                        .border(0.5.dp, Line, RoundedCornerShape(RadiusFull))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = AccentBright,
                        modifier = Modifier.size(10.dp)
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f", rating),
                        color = TextPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            Text(
                text = item.title,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun SearchResultRow(ui: SearchResultUi, onClick: () -> Unit) {
    val inLibrary = ui.existingItemId != null
    val isShow = ui.result.type == "show"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Thumbnail poster
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(68.dp)
                .clip(RoundedCornerShape(RadiusXs))
                .background(PanelRaised)
                .border(0.5.dp, Line, RoundedCornerShape(RadiusXs))
        ) {
            if (!ui.result.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ui.result.posterUrl,
                    contentDescription = ui.result.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                PosterFallback(title = ui.result.title, type = ui.result.type)
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = ui.result.title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Type pill tag
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(RadiusFull))
                        .background(if (isShow) Upcoming.copy(alpha = 0.16f) else AccentPurple.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (isShow) "Show" else "Movie",
                        color = if (isShow) Upcoming else AccentPurple,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (ui.result.year != null) {
                    Text(
                        text = ui.result.year.toString(),
                        color = TextTertiary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // Action badge pill
        if (inLibrary) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RadiusFull))
                    .background(Completed.copy(alpha = 0.16f))
                    .border(0.5.dp, Completed.copy(alpha = 0.4f), RoundedCornerShape(RadiusFull))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "In Library",
                    color = Completed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RadiusFull))
                    .background(AccentGradient)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "View",
                    color = Background,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
