package com.watchtracker.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.watchtracker.app.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SearchResultUi(val result: SearchResult, val existingItemId: Long?)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = Prefs(app)
    private val db = AppDatabase.getInstance(app)
    private val tvdb = TvdbClient { prefs.tvdbApiKey }
    private val tmdb = TmdbClient { prefs.tmdbApiKey }
    private val repo = Repository(db, tvdb, tmdb)

    // ---- setup ----
    private val _apiKeySet = MutableStateFlow(!prefs.tvdbApiKey.isNullOrBlank())
    val apiKeySet: StateFlow<Boolean> = _apiKeySet.asStateFlow()

    /** [tmdbKey] is optional - TMDB is only ever a fallback (search, suggestions, adding
     *  something TVDB doesn't have - see Repository.kt), the app works TVDB-only without it. */
    fun saveApiKey(tvdbKey: String, tmdbKey: String? = null) {
        prefs.tvdbApiKey = tvdbKey.trim()
        if (tmdbKey != null) {
            val trimmedTmdb = tmdbKey.trim().ifBlank { null }
            prefs.tmdbApiKey = trimmedTmdb
            _tmdbKeySet.value = trimmedTmdb != null
        }
        _apiKeySet.value = tvdbKey.isNotBlank()
        clearDiscoverCache()
        loadLibrary()
        if (_bottomTab.value == "search") loadDiscover(forceRefresh = true)
    }

    // ---- TMDB key (settable from Profile too, not just first-run setup - see
    // TmdbApiKeyDialog in ProfileScreen.kt, for the case where someone skipped it initially) ----
    private val _tmdbKeyDialogOpen = MutableStateFlow(false)
    val tmdbKeyDialogOpen: StateFlow<Boolean> = _tmdbKeyDialogOpen.asStateFlow()
    private val _tmdbKeySet = MutableStateFlow(!prefs.tmdbApiKey.isNullOrBlank())
    val tmdbKeySet: StateFlow<Boolean> = _tmdbKeySet.asStateFlow()

    fun openTmdbKeyDialog() { _tmdbKeyDialogOpen.value = true }
    fun closeTmdbKeyDialog() { _tmdbKeyDialogOpen.value = false }

    fun saveTmdbKey(key: String) {
        val trimmed = key.trim().ifBlank { null }
        prefs.tmdbApiKey = trimmed
        _tmdbKeySet.value = trimmed != null
        _tmdbKeyDialogOpen.value = false
        clearDiscoverCache()
        if (_bottomTab.value == "search") loadDiscover(forceRefresh = true)
        val current = _selectedItem.value
        if (current != null) {
            if (trimmed != null) {
                fetchWatchProviders(current)
            } else {
                watchProvidersJob?.cancel()
                watchProvidersJob = null
                _watchProviders.value = null
                _watchProvidersLink.value = null
                _watchProvidersError.value = null
                _watchProvidersLoading.value = false
            }
        }
    }

    // ---- TVDB key (settable from Profile too, not just first-run setup) ----
    private val _tvdbKeyDialogOpen = MutableStateFlow(false)
    val tvdbKeyDialogOpen: StateFlow<Boolean> = _tvdbKeyDialogOpen.asStateFlow()

    fun openTvdbKeyDialog() { _tvdbKeyDialogOpen.value = true }
    fun closeTvdbKeyDialog() { _tvdbKeyDialogOpen.value = false }

    /** Unlike TMDB's key, TVDB's is required - it's the primary data source for everything in
     *  this app, unlike TMDB which is only ever a fallback - so a blank value is rejected here
     *  rather than clearing it out (there's no "no TVDB key" mode to fall back into). */
    fun saveTvdbKey(key: String) {
        if (key.isBlank()) return
        prefs.tvdbApiKey = key.trim()
        _apiKeySet.value = true
        _tvdbKeyDialogOpen.value = false
        loadLibrary()
    }

    // ---- bottom nav tab ----
    private val _bottomTab = MutableStateFlow("shows") // shows | movies | search | profile
    val bottomTab: StateFlow<String> = _bottomTab.asStateFlow()
    private val _scrollToTopEvents = MutableSharedFlow<String>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val scrollToTopEvents: SharedFlow<String> = _scrollToTopEvents.asSharedFlow()

    fun setBottomTab(tab: String) {
        if (tab == _bottomTab.value) {
            when (tab) {
                "shows" -> _scrollToTopEvents.tryEmit("show")
                "movies" -> _scrollToTopEvents.tryEmit("movie")
            }
            return
        }
        _bottomTab.value = tab
        when (tab) {
            "shows" -> setType("show")
            "movies" -> setType("movie")
            "search" -> loadDiscover()
            "profile" -> loadStats()
        }
    }

    // ---- library filters ----
    // Status/bucket are no longer a single active filter - the library screen now shows every
    // status as its own banner section (see LibraryScreen.kt), so all statuses for the current
    // type are loaded at once and bucketed client-side.
    private val _currentType = MutableStateFlow("show")
    val currentType: StateFlow<String> = _currentType.asStateFlow()

    fun setType(type: String) {
        _currentType.value = type
        loadLibrary()
    }

    // ---- roulette state ----
    private val _rouletteOpen = MutableStateFlow(false)
    val rouletteOpen: StateFlow<Boolean> = _rouletteOpen.asStateFlow()
    fun openRoulette() { _rouletteOpen.value = true }
    fun closeRoulette() { _rouletteOpen.value = false }

    private val _libraryItems = MutableStateFlow<List<Item>>(emptyList())
    val libraryItems: StateFlow<List<Item>> = _libraryItems.asStateFlow()
    private val _libraryLoading = MutableStateFlow(false)
    val libraryLoading: StateFlow<Boolean> = _libraryLoading.asStateFlow()
    private var loadLibraryJob: Job? = null

    fun loadLibrary() {
        if (!_apiKeySet.value) return
        val requestedType = _currentType.value
        loadLibraryJob?.cancel()
        loadLibraryJob = viewModelScope.launch {
            _libraryLoading.value = true
            try {
                val items = repo.getLibrary(type = requestedType)
                if (_currentType.value == requestedType) {
                    _libraryItems.value = items
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep existing items if reload fails
            } finally {
                if (_currentType.value == requestedType) {
                    _libraryLoading.value = false
                }
            }
        }
    }

    fun watchBucketOf(item: Item) = repo.watchBucketOf(item)
    fun nextEpisodeToTrack(item: Item) = repo.nextEpisodeToTrack(item)

    // ---- episode detail popup ----
    private val _selectedEpisode = MutableStateFlow<Episode?>(null)
    val selectedEpisode: StateFlow<Episode?> = _selectedEpisode.asStateFlow()

    fun openEpisode(ep: Episode) {
        _selectedEpisode.value = ep
        val item = _selectedItem.value
        if (item != null && item.type == "show" && ep.season > 0) {
            val seasons = item.episodes.map { it.season }.filter { it > 0 }.distinct()
            if (seasons.size > 1) {
                _activeHeroSeason.value = ep.season
            }
        }
        if (ep.imageUrl == null || ep.overview == null) {
            viewModelScope.launch {
                val filled = repo.ensureEpisodeMedia(ep)
                // Only apply if the user hasn't since closed the popup or opened a different episode.
                if (_selectedEpisode.value?.id == ep.id) _selectedEpisode.value = filled
                _selectedItem.value = _selectedItem.value?.let { item ->
                    item.copy(episodes = item.episodes.map { if (it.id == filled.id) filled else it })
                }
                translateEpisodeIfNeeded(filled)
            }
        } else {
            translateEpisodeIfNeeded(ep)
        }
    }

    /** Best-effort, non-blocking: same on-device check-and-translate as [openItem], for an
     *  individual episode's title/overview. Launched separately so it never delays showing the
     *  episode popup itself. */
    private fun translateEpisodeIfNeeded(ep: Episode) {
        viewModelScope.launch {
            val translated = repo.ensureEpisodeTranslated(ep)
            if (_selectedEpisode.value?.id == translated.id) {
                _selectedEpisode.value = _selectedEpisode.value?.copy(
                    title = translated.title,
                    overview = translated.overview
                )
            }
            _selectedItem.value = _selectedItem.value?.let { item ->
                item.copy(episodes = item.episodes.map { if (it.id == translated.id) translated else it })
            }
        }
    }
    fun closeEpisode() { _selectedEpisode.value = null; clearConfettiTrigger() }

    /** Toggles the currently-open episode's watched state (same eye icon used elsewhere). */
    fun toggleSelectedEpisode() {
        val ep = _selectedEpisode.value ?: return
        if (!ep.watched) requestMarkWatched(ep) else applyEpisodeWatched(ep.id, false)
    }

    // ---- search ----
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    private val _searchResults = MutableStateFlow<List<SearchResultUi>>(emptyList())
    val searchResults: StateFlow<List<SearchResultUi>> = _searchResults.asStateFlow()
    private val _searchOpen = MutableStateFlow(false)
    val searchOpen: StateFlow<Boolean> = _searchOpen.asStateFlow()
    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()
    private var searchJob: Job? = null

    fun onSearchQueryChange(q: String) {
        _searchQuery.value = q
        searchJob?.cancel()
        if (q.isBlank()) {
            _searchResults.value = emptyList()
            _searchOpen.value = false
            return
        }
        searchJob = viewModelScope.launch {
            delay(400)
            _searchError.value = null
            try {
                val results = repo.search(q)
                val mapped = withContext(Dispatchers.IO) {
                    results.map { r ->
                        SearchResultUi(r, repo.isInLibrary(r.tvdbId, r.type, r.source)?.id)
                    }
                }
                _searchResults.value = mapped
                _searchOpen.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _searchError.value = e.message ?: "Search failed"
                _searchOpen.value = true
            }
        }
    }

    fun closeSearch() { _searchOpen.value = false }

    fun addSearchResult(ui: SearchResultUi, onAdded: (Long) -> Unit) {
        viewModelScope.launch {
            try {
                val id = repo.addItem(ui.result)
                _searchResults.value = _searchResults.value.map {
                    if (it.result == ui.result) it.copy(existingItemId = id) else it
                }
                removeFromDiscoverLists(ui.result, triggerReplenish = true)
                loadLibrary()
                onAdded(id)
            } catch (e: Exception) {
                _searchError.value = e.message ?: "Couldn't add that title"
            }
        }
    }

    // ---- discover (trending & top rated) ----
    private data class DiscoverSectionState(
        val visible: List<SearchResult>,
        val reserve: List<SearchResult>,
        val targetCount: Int,
        val nextPage: Int,
        val source: String,
        val exhausted: Boolean
    )

    private data class DiscoverCachedFeed(
        val shows: DiscoverSectionState,
        val movies: DiscoverSectionState
    )

    private val _discoverMode = MutableStateFlow("trending") // trending | top_rated
    val discoverMode: StateFlow<String> = _discoverMode.asStateFlow()
    private val _topRatedYear = MutableStateFlow<Int?>(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR))
    val topRatedYear: StateFlow<Int?> = _topRatedYear.asStateFlow()
    private val _discoverShows = MutableStateFlow<List<SearchResult>>(emptyList())
    val discoverShows: StateFlow<List<SearchResult>> = _discoverShows.asStateFlow()
    private val _discoverMovies = MutableStateFlow<List<SearchResult>>(emptyList())
    val discoverMovies: StateFlow<List<SearchResult>> = _discoverMovies.asStateFlow()
    private val _discoverLoading = MutableStateFlow(false)
    val discoverLoading: StateFlow<Boolean> = _discoverLoading.asStateFlow()
    private val _discoverRefreshing = MutableStateFlow(false)
    val discoverRefreshing: StateFlow<Boolean> = _discoverRefreshing.asStateFlow()
    private val _discoverError = MutableStateFlow<String?>(null)
    val discoverError: StateFlow<String?> = _discoverError.asStateFlow()
    private val _quickAddingKeys = MutableStateFlow<Set<String>>(emptySet())
    val quickAddingKeys: StateFlow<Set<String>> = _quickAddingKeys.asStateFlow()
    private val discoverCache = mutableMapOf<String, DiscoverCachedFeed>()
    private val discoverReplenishJobs = mutableMapOf<Pair<String, String>, Job>()
    private var discoverJob: Job? = null

    private fun discoverCacheKey(mode: String, year: Int?): String =
        if (mode == "trending") "trending" else "top_rated_${year ?: "all"}"

    fun discoverItemKey(r: SearchResult): String = "${r.source}_${r.type}_${r.tvdbId}"

    private fun clearDiscoverCache() {
        discoverReplenishJobs.values.forEach { it.cancel() }
        discoverReplenishJobs.clear()
        discoverCache.clear()
    }

    private fun matchesDiscoverItem(candidate: SearchResult, target: SearchResult): Boolean {
        if (candidate.tvdbId == target.tvdbId && candidate.type == target.type && candidate.source == target.source) {
            return true
        }
        return candidate.type == target.type &&
            candidate.title.trim().equals(target.title.trim(), ignoreCase = true) &&
            (candidate.year == target.year || candidate.year == null || target.year == null)
    }

    private fun drainReserveToTarget(section: DiscoverSectionState): DiscoverSectionState {
        if (section.visible.size >= section.targetCount || section.reserve.isEmpty()) return section
        val visible = section.visible.toMutableList()
        val remainingReserve = mutableListOf<SearchResult>()
        val idxLimit = section.reserve.size
        var idx = 0
        while (idx < idxLimit && visible.size < section.targetCount) {
            val candidate = section.reserve[idx++]
            val alreadyVisible = visible.any { matchesDiscoverItem(it, candidate) }
            if (!alreadyVisible) {
                visible.add(candidate)
            }
        }
        while (idx < idxLimit) {
            val candidate = section.reserve[idx++]
            if (visible.none { matchesDiscoverItem(it, candidate) }) {
                remainingReserve.add(candidate)
            }
        }
        return section.copy(visible = visible, reserve = remainingReserve)
    }

    private fun removeFromDiscoverLists(target: SearchResult, triggerReplenish: Boolean = true) {
        val activeKey = discoverCacheKey(_discoverMode.value, _topRatedYear.value)
        for (k in discoverCache.keys.toList()) {
            val feed = discoverCache[k] ?: continue
            val updatedShows = drainReserveToTarget(
                feed.shows.copy(
                    visible = feed.shows.visible.filterNot { matchesDiscoverItem(it, target) },
                    reserve = feed.shows.reserve.filterNot { matchesDiscoverItem(it, target) }
                )
            )
            val updatedMovies = drainReserveToTarget(
                feed.movies.copy(
                    visible = feed.movies.visible.filterNot { matchesDiscoverItem(it, target) },
                    reserve = feed.movies.reserve.filterNot { matchesDiscoverItem(it, target) }
                )
            )
            discoverCache[k] = DiscoverCachedFeed(updatedShows, updatedMovies)
        }
        val activeFeed = discoverCache[activeKey]
        if (activeFeed != null) {
            _discoverShows.value = activeFeed.shows.visible
            _discoverMovies.value = activeFeed.movies.visible
        } else {
            _discoverShows.value = _discoverShows.value.filterNot { matchesDiscoverItem(it, target) }
            _discoverMovies.value = _discoverMovies.value.filterNot { matchesDiscoverItem(it, target) }
        }
        if (triggerReplenish) {
            replenishActiveDiscoverIfNeeded(target.type)
        }
    }

    private fun replenishActiveDiscoverIfNeeded(type: String) {
        replenishDiscoverSection(_discoverMode.value, _topRatedYear.value, type)
    }

    private fun replenishDiscoverSection(mode: String, year: Int?, type: String) {
        if (!_apiKeySet.value) return
        val cacheKey = discoverCacheKey(mode, year)
        val initialSection = discoverCache[cacheKey]?.let { if (type == "movie") it.movies else it.shows } ?: return
        if (initialSection.exhausted || initialSection.visible.size >= initialSection.targetCount) return
        val jobKey = cacheKey to type
        if (discoverReplenishJobs[jobKey]?.isActive == true) return

        discoverReplenishJobs[jobKey] = viewModelScope.launch {
            val myJob = coroutineContext[Job]
            try {
                var attempts = 0
                while (attempts < 3) {
                    attempts++
                    val feed = discoverCache[cacheKey] ?: break
                    val currentSection = if (type == "movie") feed.movies else feed.shows
                    if (currentSection.exhausted || currentSection.visible.size >= currentSection.targetCount) break

                    val batch = repo.fetchDiscoverNextPage(
                        type = type,
                        isTopRated = mode == "top_rated",
                        year = year,
                        startPage = currentSection.nextPage,
                        source = currentSection.source,
                        excluded = currentSection.visible + currentSection.reserve
                    )

                    val latestFeed = discoverCache[cacheKey] ?: break
                    val latestSection = if (type == "movie") latestFeed.movies else latestFeed.shows
                    val combinedExisting = latestSection.visible + latestSection.reserve
                    val newItems = batch.items.filter { candidate ->
                        combinedExisting.none { matchesDiscoverItem(it, candidate) }
                    }
                    val updatedSection = drainReserveToTarget(
                        latestSection.copy(
                            reserve = latestSection.reserve + newItems,
                            nextPage = batch.nextPage,
                            source = batch.source,
                            exhausted = batch.exhausted
                        )
                    )
                    val updatedFeed = if (type == "movie") {
                        latestFeed.copy(movies = updatedSection)
                    } else {
                        latestFeed.copy(shows = updatedSection)
                    }
                    discoverCache[cacheKey] = updatedFeed
                    if (_discoverMode.value == mode && _topRatedYear.value == year) {
                        if (type == "movie") {
                            _discoverMovies.value = updatedSection.visible
                        } else {
                            _discoverShows.value = updatedSection.visible
                        }
                    }
                    if (batch.items.isEmpty()) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep loaded Discover cards undisturbed if silent backfill fails
            } finally {
                if (discoverReplenishJobs[jobKey] === myJob) {
                    discoverReplenishJobs.remove(jobKey)
                }
            }
        }
    }

    fun loadDiscover(forceRefresh: Boolean = false) {
        if (!_apiKeySet.value) return
        val mode = _discoverMode.value
        val year = _topRatedYear.value
        val cacheKey = discoverCacheKey(mode, year)

        if (!forceRefresh) {
            discoverCache[cacheKey]?.let { cached ->
                discoverJob?.cancel()
                _discoverRefreshing.value = false
                _discoverShows.value = cached.shows.visible
                _discoverMovies.value = cached.movies.visible
                _discoverError.value = null
                _discoverLoading.value = false
                if (!cached.shows.exhausted && cached.shows.visible.size < cached.shows.targetCount) {
                    replenishDiscoverSection(mode, year, "show")
                }
                if (!cached.movies.exhausted && cached.movies.visible.size < cached.movies.targetCount) {
                    replenishDiscoverSection(mode, year, "movie")
                }
                return
            }
        }

        discoverJob?.cancel()
        discoverReplenishJobs.remove(cacheKey to "show")?.cancel()
        discoverReplenishJobs.remove(cacheKey to "movie")?.cancel()
        _discoverRefreshing.value = false
        _discoverLoading.value = true
        _discoverError.value = null
        discoverJob = viewModelScope.launch {
            try {
                val feed = if (mode == "trending") {
                    repo.getDiscoverTrending()
                } else {
                    repo.getDiscoverTopRated(year)
                }
                val cachedFeed = DiscoverCachedFeed(
                    shows = DiscoverSectionState(
                        visible = feed.shows.visible,
                        reserve = feed.shows.reserve,
                        targetCount = 20,
                        nextPage = feed.shows.nextPage,
                        source = feed.shows.source,
                        exhausted = feed.shows.exhausted
                    ),
                    movies = DiscoverSectionState(
                        visible = feed.movies.visible,
                        reserve = feed.movies.reserve,
                        targetCount = 20,
                        nextPage = feed.movies.nextPage,
                        source = feed.movies.source,
                        exhausted = feed.movies.exhausted
                    )
                )
                discoverCache[cacheKey] = cachedFeed
                if (_discoverMode.value == mode && _topRatedYear.value == year) {
                    _discoverShows.value = cachedFeed.shows.visible
                    _discoverMovies.value = cachedFeed.movies.visible
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_discoverMode.value == mode && _topRatedYear.value == year) {
                    _discoverError.value = e.message ?: "Couldn't load recommendations"
                }
            } finally {
                if (_discoverMode.value == mode && _topRatedYear.value == year) {
                    _discoverLoading.value = false
                }
            }
        }
    }

    fun pullRefreshDiscover(): Boolean {
        if (!_apiKeySet.value || _discoverLoading.value || _discoverRefreshing.value) return false
        if (_discoverShows.value.size >= 20 && _discoverMovies.value.size >= 20) return false
        val mode = _discoverMode.value
        val year = _topRatedYear.value
        val cacheKey = discoverCacheKey(mode, year)

        discoverJob?.cancel()
        discoverReplenishJobs.remove(cacheKey to "show")?.cancel()
        discoverReplenishJobs.remove(cacheKey to "movie")?.cancel()
        _discoverRefreshing.value = true
        _discoverError.value = null
        discoverJob = viewModelScope.launch {
            try {
                val feed = if (mode == "trending") {
                    repo.getDiscoverTrending()
                } else {
                    repo.getDiscoverTopRated(year)
                }
                val cachedFeed = DiscoverCachedFeed(
                    shows = DiscoverSectionState(
                        visible = feed.shows.visible,
                        reserve = feed.shows.reserve,
                        targetCount = 20,
                        nextPage = feed.shows.nextPage,
                        source = feed.shows.source,
                        exhausted = feed.shows.exhausted
                    ),
                    movies = DiscoverSectionState(
                        visible = feed.movies.visible,
                        reserve = feed.movies.reserve,
                        targetCount = 20,
                        nextPage = feed.movies.nextPage,
                        source = feed.movies.source,
                        exhausted = feed.movies.exhausted
                    )
                )
                discoverCache[cacheKey] = cachedFeed
                if (_discoverMode.value == mode && _topRatedYear.value == year) {
                    _discoverShows.value = cachedFeed.shows.visible
                    _discoverMovies.value = cachedFeed.movies.visible
                }
                if (!cachedFeed.shows.exhausted && cachedFeed.shows.visible.size < 20) {
                    replenishDiscoverSection(mode, year, "show")
                }
                if (!cachedFeed.movies.exhausted && cachedFeed.movies.visible.size < 20) {
                    replenishDiscoverSection(mode, year, "movie")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_discoverMode.value == mode && _topRatedYear.value == year) {
                    _discoverError.value = e.message ?: "Couldn't load recommendations"
                }
            } finally {
                _discoverRefreshing.value = false
            }
        }
        return true
    }

    fun setDiscoverMode(mode: String) {
        if (_discoverMode.value == mode) return
        _discoverMode.value = mode
        loadDiscover()
    }

    fun setTopRatedYear(year: Int?) {
        if (_topRatedYear.value == year) return
        _topRatedYear.value = year
        if (_discoverMode.value == "top_rated") loadDiscover()
    }

    fun quickAddDiscoverItem(result: SearchResult) {
        val key = discoverItemKey(result)
        if (key in _quickAddingKeys.value) return
        _quickAddingKeys.value = _quickAddingKeys.value + key
        viewModelScope.launch {
            try {
                val id = repo.addItem(result, status = "plan_to_watch")
                removeFromDiscoverLists(result, triggerReplenish = true)
                _searchResults.value = _searchResults.value.map {
                    if (it.result == result) it.copy(existingItemId = id) else it
                }
                loadLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _discoverError.value = e.message ?: "Couldn't add that title"
            } finally {
                _quickAddingKeys.value = _quickAddingKeys.value - key
            }
        }
    }

    // ---- search result preview (before adding) ----
    private val _previewOpen = MutableStateFlow(false)
    val previewOpen: StateFlow<Boolean> = _previewOpen.asStateFlow()
    private val _previewLoading = MutableStateFlow(false)
    val previewLoading: StateFlow<Boolean> = _previewLoading.asStateFlow()
    private val _previewResult = MutableStateFlow<SearchResultUi?>(null)
    val previewResult: StateFlow<SearchResultUi?> = _previewResult.asStateFlow()
    private val _previewFromDiscover = MutableStateFlow(false)
    val previewFromDiscover: StateFlow<Boolean> = _previewFromDiscover.asStateFlow()
    private val _previewSeries = MutableStateFlow<SeriesDetails?>(null)
    val previewSeries: StateFlow<SeriesDetails?> = _previewSeries.asStateFlow()
    private val _previewMovie = MutableStateFlow<MovieDetails?>(null)
    val previewMovie: StateFlow<MovieDetails?> = _previewMovie.asStateFlow()
    private val _previewTab = MutableStateFlow("about")
    val previewTab: StateFlow<String> = _previewTab.asStateFlow()
    private val _previewExpandedSeasons = MutableStateFlow<Set<Int>>(emptySet())
    val previewExpandedSeasons: StateFlow<Set<Int>> = _previewExpandedSeasons.asStateFlow()
    private val _previewActiveHeroSeason = MutableStateFlow<Int?>(null)
    val previewActiveHeroSeason: StateFlow<Int?> = _previewActiveHeroSeason.asStateFlow()
    private val _previewEpisode = MutableStateFlow<EpisodeDraft?>(null)
    val previewEpisode: StateFlow<EpisodeDraft?> = _previewEpisode.asStateFlow()
    private val _previewError = MutableStateFlow<String?>(null)
    val previewError: StateFlow<String?> = _previewError.asStateFlow()
    private val _addingToLibrary = MutableStateFlow(false)
    val addingToLibrary: StateFlow<Boolean> = _addingToLibrary.asStateFlow()
    private var previewJob: Job? = null

    fun openPreview(ui: SearchResultUi, fromDiscover: Boolean = false) {
        previewJob?.cancel()
        _previewResult.value = ui
        _previewFromDiscover.value = fromDiscover
        _previewOpen.value = true
        _previewTab.value = "about"
        _previewSeries.value = null
        _previewMovie.value = null
        _previewActiveHeroSeason.value = null
        _previewEpisode.value = null
        _previewError.value = null
        previewJob = viewModelScope.launch {
            _previewLoading.value = true
            try {
                if (ui.result.type == "show") {
                    val details = repo.previewSeries(ui.result.tvdbId, ui.result.source)
                    _previewSeries.value = details
                    val seasons = details.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
                    val firstSeason = seasons.firstOrNull()
                    _previewExpandedSeasons.value = firstSeason?.let { setOf(it) } ?: emptySet()
                    _previewActiveHeroSeason.value = if (seasons.size > 1) firstSeason else null
                } else {
                    _previewMovie.value = repo.previewMovie(ui.result.tvdbId, ui.result.source)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _previewError.value = e.message ?: "Couldn't load details"
            } finally {
                _previewLoading.value = false
            }
        }
    }

    fun closePreview() {
        previewJob?.cancel()
        previewJob = null
        _previewOpen.value = false
        _previewFromDiscover.value = false
        _previewLoading.value = false
        _previewResult.value = null
        _previewSeries.value = null
        _previewMovie.value = null
        _previewActiveHeroSeason.value = null
        _previewEpisode.value = null
    }

    fun switchPreviewTab(tab: String) { _previewTab.value = tab }

    fun togglePreviewSeason(season: Int) {
        val next = _previewExpandedSeasons.value.toMutableSet().apply {
            if (contains(season)) remove(season) else add(season)
        }
        _previewExpandedSeasons.value = next
        val series = _previewSeries.value
        if (series != null) {
            val seasons = series.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
            if (seasons.size > 1) {
                if (season in next) {
                    _previewActiveHeroSeason.value = season
                } else if (_previewActiveHeroSeason.value == season) {
                    _previewActiveHeroSeason.value = next.maxOrNull() ?: seasons.firstOrNull()
                }
            }
        }
    }

    fun openPreviewEpisode(ep: EpisodeDraft) {
        _previewEpisode.value = ep
        val series = _previewSeries.value
        if (series != null && ep.season > 0) {
            val seasons = series.episodes.map { it.season }.filter { it > 0 }.distinct()
            if (seasons.size > 1) {
                _previewActiveHeroSeason.value = ep.season
            }
        }
    }
    fun closePreviewEpisode() { _previewEpisode.value = null }

    /** Adds the previewed title to the library, then hands off to the real (interactive) detail screen. */
    fun addPreviewToLibrary() {
        val ui = _previewResult.value ?: return
        viewModelScope.launch {
            _addingToLibrary.value = true
            try {
                val id = repo.addItem(ui.result)
                removeFromDiscoverLists(ui.result, triggerReplenish = true)
                _searchResults.value = _searchResults.value.map {
                    if (it.result == ui.result) it.copy(existingItemId = id) else it
                }
                closePreview()
                loadLibrary()
                openItem(id)
            } catch (e: Exception) {
                _previewError.value = e.message ?: "Couldn't add that title"
            } finally {
                _addingToLibrary.value = false
            }
        }
    }

    fun dismissPreviewItem() {
        val ui = _previewResult.value ?: return
        removeFromDiscoverLists(ui.result, triggerReplenish = false)
        closePreview()
        viewModelScope.launch {
            try {
                repo.dismissSuggestion(ui.result.tvdbId, ui.result.type, ui.result.source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            replenishActiveDiscoverIfNeeded(ui.result.type)
        }
    }

    // ---- item detail ----
    private val _selectedItem = MutableStateFlow<Item?>(null)
    val selectedItem: StateFlow<Item?> = _selectedItem.asStateFlow()
    private val _detailOpen = MutableStateFlow(false)
    val detailOpen: StateFlow<Boolean> = _detailOpen.asStateFlow()
    private val _detailTab = MutableStateFlow("about") // about | episodes
    val detailTab: StateFlow<String> = _detailTab.asStateFlow()
    private val _expandedSeasons = MutableStateFlow<Set<Int>>(emptySet())
    val expandedSeasons: StateFlow<Set<Int>> = _expandedSeasons.asStateFlow()
    private val _activeHeroSeason = MutableStateFlow<Int?>(null)
    val activeHeroSeason: StateFlow<Int?> = _activeHeroSeason.asStateFlow()
    private val _refreshStatus = MutableStateFlow<String?>(null)
    val refreshStatus: StateFlow<String?> = _refreshStatus.asStateFlow()
    private val _detailLoading = MutableStateFlow(false)
    val detailLoading: StateFlow<Boolean> = _detailLoading.asStateFlow()
    // "Available on" (India streaming availability, via TMDB - see Repository.getWatchProviders).
    // null while loading/not-yet-fetched, empty once fetched with nothing found, distinguishing
    // "still checking" from "checked, nothing available" for the UI.
    private val _watchProviders = MutableStateFlow<List<WatchProvider>?>(null)
    val watchProviders: StateFlow<List<WatchProvider>?> = _watchProviders.asStateFlow()
    private val _watchProvidersLink = MutableStateFlow<String?>(null)
    val watchProvidersLink: StateFlow<String?> = _watchProvidersLink.asStateFlow()
    private val _watchProvidersError = MutableStateFlow<String?>(null)
    val watchProvidersError: StateFlow<String?> = _watchProvidersError.asStateFlow()
    private val _watchProvidersLoading = MutableStateFlow(false)
    val watchProvidersLoading: StateFlow<Boolean> = _watchProvidersLoading.asStateFlow()
    private var openItemJob: Job? = null
    private var watchProvidersJob: Job? = null

    private fun fetchWatchProviders(item: Item) {
        watchProvidersJob?.cancel()
        if (!_tmdbKeySet.value) {
            watchProvidersJob = null
            _watchProviders.value = null
            _watchProvidersLink.value = null
            _watchProvidersError.value = null
            _watchProvidersLoading.value = false
            return
        }
        _watchProviders.value = null
        _watchProvidersLink.value = null
        _watchProvidersError.value = null
        _watchProvidersLoading.value = true
        watchProvidersJob = viewModelScope.launch {
            try {
                val result = repo.getWatchProviders(item)
                if (_selectedItem.value?.id == item.id) {
                    _watchProviders.value = result.providers
                    _watchProvidersLink.value = result.justWatchUrl
                    _watchProvidersError.value = result.error
                }
            } finally {
                if (_selectedItem.value?.id == item.id) {
                    _watchProvidersLoading.value = false
                }
            }
        }
    }

    fun retryWatchProviders() {
        _selectedItem.value?.let { fetchWatchProviders(it) }
    }

    /** Opens the item detail screen. [defaultTab] lets callers land on a specific tab - the
     *  Library screen's banners open straight to "episodes" since that's what someone tapping a
     *  Watch Next/Backlog/Up To Date card almost always wants; other entry points (search,
     *  just-added-from-preview) keep the "about" default since there's often nothing tracked yet. */
    fun openItem(id: Long, defaultTab: String = "about") {
        openItemJob?.cancel()
        watchProvidersJob?.cancel()
        watchProvidersJob = null
        _detailOpen.value = true
        _detailLoading.value = true
        _detailTab.value = defaultTab
        _refreshStatus.value = null
        _activeHeroSeason.value = null
        _selectedEpisode.value = null
        _watchProviders.value = null
        _watchProvidersLink.value = null
        _watchProvidersError.value = null
        _watchProvidersLoading.value = false
        openItemJob = viewModelScope.launch {
            val item = try {
                repo.getItem(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                _detailLoading.value = false
            }
            _selectedItem.value = item
            _expandedSeasons.value = defaultExpandedSeasons(item)
            _activeHeroSeason.value = defaultActiveSeason(item)

            if (item != null) {
                // Best-effort, non-blocking: backfill title/poster/overview from TVDB if this
                // item's local record is missing any of them (e.g. added before the app stored
                // this data). Child launch so the dialog above never waits on the network - it
                // just updates in place once the fetch lands. Translation is chained after this
                // so it operates on the freshly-fetched overview rather than a stale null.
                launch {
                    val filled = repo.ensureItemMedia(item)
                    if (_selectedItem.value?.id == filled.id) {
                        _selectedItem.value = _selectedItem.value?.let { cur ->
                            cur.copy(
                                title = filled.title,
                                posterUrl = filled.posterUrl,
                                backdropUrl = filled.backdropUrl,
                                overview = filled.overview,
                                airingStatus = filled.airingStatus,
                                seasonBanners = if (filled.seasonBanners.isNotEmpty()) filled.seasonBanners else cur.seasonBanners
                            )
                        }
                    }

                    if (_tmdbKeySet.value && filled.title != item.title &&
                        _watchProviders.value.isNullOrEmpty() && !_watchProvidersLoading.value
                    ) {
                        fetchWatchProviders(filled)
                    }

                    // Best-effort, non-blocking: check if the title/overview are in English and
                    // translate on-device if not (~30MB model download, so it updates in place
                    // once translation lands rather than blocking anything above).
                    val translated = repo.ensureItemTranslated(filled)
                    if (_selectedItem.value?.id == translated.id) {
                        _selectedItem.value = _selectedItem.value?.copy(
                            title = translated.title,
                            overview = translated.overview
                        )
                    }
                }

                // Also best-effort, non-blocking: silently check TVDB for new episodes every time
                // a show is opened, not just when the "Check for new episodes" button is tapped -
                // so the episode list is never more than one open away from current. Deliberately
                // silent (doesn't touch _refreshStatus, which is reserved for the manual button's
                // explicit "Checking…/Found N/No new episodes" feedback) and doesn't reset
                // _expandedSeasons, so it can't yank the season list closed while someone's
                // mid-browse if it lands after they've already opened Episodes.
                if (item.type == "show") {
                    launch {
                        try {
                            repo.refreshShow(item.id)
                            if (_selectedItem.value?.id == item.id) {
                                repo.getItem(item.id)?.let { refreshed ->
                                    _selectedItem.value = refreshed
                                    if (_activeHeroSeason.value == null) {
                                        _activeHeroSeason.value = defaultActiveSeason(refreshed)
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // best-effort - leave the dialog showing whatever episodes we already had
                        }
                    }
                }

                // Best-effort, non-blocking: "Available on" (see Repository.getWatchProviders) -
                // TMDB-only, so this quietly no-ops without a configured TMDB key.
                if (_tmdbKeySet.value) {
                    fetchWatchProviders(item)
                }
            }
        }
    }

    private fun defaultExpandedSeasons(item: Item?): Set<Int> {
        if (item == null || item.episodes.isEmpty()) return emptySet()
        val seasons = item.episodes.map { it.season }.distinct().sorted()
        val auto = seasons.firstOrNull { s -> item.episodes.any { it.season == s && !it.watched } }
            ?: seasons.lastOrNull()
        return if (auto != null) setOf(auto) else emptySet()
    }

    private fun defaultActiveSeason(item: Item?): Int? {
        if (item == null || item.type != "show" || item.episodes.isEmpty()) return null
        val seasons = item.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
        if (seasons.size <= 1) return null
        return seasons.firstOrNull { s -> item.episodes.any { it.season == s && !it.watched } }
            ?: seasons.lastOrNull()
    }

    fun closeItem() {
        openItemJob?.cancel()
        openItemJob = null
        watchProvidersJob?.cancel()
        watchProvidersJob = null
        _detailOpen.value = false
        _detailLoading.value = false
        _selectedItem.value = null
        _activeHeroSeason.value = null
        _selectedEpisode.value = null
        _watchProviders.value = null
        _watchProvidersLink.value = null
        _watchProvidersError.value = null
        _watchProvidersLoading.value = false
        clearConfettiTrigger()
        loadLibrary()
        if (_bottomTab.value == "profile") loadStats()
    }

    fun switchDetailTab(tab: String) {
        _detailTab.value = tab
        val current = _selectedItem.value ?: return
        if (tab == "about") {
            viewModelScope.launch {
                val latest = repo.getItem(current.id)
                if (_selectedItem.value?.id == current.id && latest != null) {
                    _selectedItem.value = latest
                }
            }
            // Trigger watch provider fetch when switching to About tab, if not already loaded/loading.
            if (_tmdbKeySet.value && _watchProviders.value == null &&
                !_watchProvidersLoading.value && _watchProvidersError.value == null
            ) {
                fetchWatchProviders(current)
            }
        }
    }

    fun toggleSeason(season: Int) {
        val next = _expandedSeasons.value.toMutableSet().apply {
            if (contains(season)) remove(season) else add(season)
        }
        _expandedSeasons.value = next
        val item = _selectedItem.value
        if (item != null && item.type == "show") {
            val seasons = item.episodes.map { it.season }.filter { it > 0 }.distinct()
            if (seasons.size > 1) {
                if (season in next) {
                    _activeHeroSeason.value = season
                } else if (_activeHeroSeason.value == season) {
                    _activeHeroSeason.value = next.maxOrNull() ?: defaultActiveSeason(item)
                }
            }
        }
    }

    fun setItemStatus(status: String) {
        val item = _selectedItem.value ?: return
        // Applied immediately so the UI never waits on a DB round trip for a plain status change.
        _selectedItem.value = item.copy(status = status)
        viewModelScope.launch { repo.setItemStatus(item.id, status) }
    }

    fun setMovieWatched(watched: Boolean) {
        val item = _selectedItem.value ?: return
        _selectedItem.value = item.copy(status = if (watched) "completed" else "plan_to_watch")
        viewModelScope.launch { repo.setMovieWatched(item.id, watched) }
    }

    // ---- "mark previous episodes too?" confirmation ----
    data class PendingWatchConfirm(val episodeId: Long, val previousUnwatchedIds: List<Long>, val label: String)

    private val _pendingWatchConfirm = MutableStateFlow<PendingWatchConfirm?>(null)
    val pendingWatchConfirm: StateFlow<PendingWatchConfirm?> = _pendingWatchConfirm.asStateFlow()

    private fun episodesBefore(item: Item, target: Episode): List<Episode> = item.episodes.filter {
        it.id != target.id && (it.season < target.season || (it.season == target.season && it.episodeNum < target.episodeNum))
    }

    private fun episodeLabel(ep: Episode): String {
        val num = "S${ep.season}E${ep.episodeNum}"
        return if (!ep.title.isNullOrBlank()) "$num · ${ep.title}" else num
    }

    /** Shared entry point for every "mark this episode watched" action (episode row eye icon,
     *  episode detail popup). If there are unwatched episodes earlier in the show, asks whether
     *  to mark those too before writing anything. Un-watching never asks and applies immediately -
     *  the confirmation is only about the "catching up" case. */
    private fun requestMarkWatched(ep: Episode) {
        if (!hasAired(ep.airDate)) return // guard: episode hasn't aired yet, nothing to track
        val item = _selectedItem.value ?: return
        val previous = episodesBefore(item, ep).filter { !it.watched }
        if (previous.isEmpty()) {
            applyEpisodeWatched(ep.id, true)
        } else {
            _pendingWatchConfirm.value = PendingWatchConfirm(ep.id, previous.map { it.id }, episodeLabel(ep))
        }
    }

    /** User's answer to "mark previous episodes as watched too?". Either way the originally
     *  tapped episode gets marked - the only difference is whether the earlier ones come with it. */
    fun confirmPendingWatch(includePrevious: Boolean) {
        val pending = _pendingWatchConfirm.value ?: return
        _pendingWatchConfirm.value = null
        if (includePrevious) {
            applyEpisodesWatched(pending.previousUnwatchedIds + pending.episodeId)
        } else {
            applyEpisodeWatched(pending.episodeId, true)
        }
    }

    /** Dismissing the dialog (back press / tap outside) cancels the whole action - nothing gets
     *  marked, unlike explicitly choosing "No" which still tracks the tapped episode. */
    fun dismissPendingWatch() { _pendingWatchConfirm.value = null }

    private fun applyEpisodeWatched(episodeId: Long, watched: Boolean) {
        val item = _selectedItem.value ?: return
        val updated = item.copy(
            episodes = item.episodes.map { if (it.id == episodeId) it.copy(watched = watched) else it }
        )
        _selectedItem.value = updated
        if (updated.type == "show") {
            _activeHeroSeason.value = defaultActiveSeason(updated)
        }
        if (_selectedEpisode.value?.id == episodeId) {
            _selectedEpisode.value = _selectedEpisode.value?.copy(watched = watched)
        }
        viewModelScope.launch {
            val newStatus = repo.setEpisodeWatched(episodeId, watched)
            if (newStatus != null) _selectedItem.value = _selectedItem.value?.copy(status = newStatus)
            if (watched) celebrateIfCaughtUp(newStatus)
        }
    }

    private fun applyEpisodesWatched(episodeIds: List<Long>) {
        val item = _selectedItem.value ?: return
        val idSet = episodeIds.toSet()
        val updated = item.copy(
            episodes = item.episodes.map { if (it.id in idSet) it.copy(watched = true) else it }
        )
        _selectedItem.value = updated
        if (updated.type == "show") {
            _activeHeroSeason.value = defaultActiveSeason(updated)
        }
        val selected = _selectedEpisode.value
        if (selected != null && selected.id in idSet) {
            _selectedEpisode.value = selected.copy(watched = true)
        }
        viewModelScope.launch {
            val newStatus = repo.setEpisodesWatched(item.id, episodeIds)
            if (newStatus != null) _selectedItem.value = _selectedItem.value?.copy(status = newStatus)
            celebrateIfCaughtUp(newStatus)
        }
    }

    // ---- "final episode tracked" celebration ----
    private val _confettiTrigger = MutableStateFlow(0L)
    val confettiTrigger: StateFlow<Long> = _confettiTrigger.asStateFlow()

    /** Fires the confetti animation whenever marking an episode watched brings a show fully
     *  caught up on everything currently released - "completed" (a finished show, fully watched)
     *  and "up_to_date" (a still-airing show, but you're watched through every episode that's
     *  aired so far) both count, since either way the last trackable episode was just tracked.
     *  Each call sets a new timestamp rather than a plain boolean so the UI's LaunchedEffect
     *  fires again even if the show lands on the same status twice in a row (e.g. tracking the
     *  finale of an already-up-to-date show, then later tracking a newly-aired final episode). */
    private fun celebrateIfCaughtUp(newStatus: String?) {
        if (newStatus == "completed" || newStatus == "up_to_date") {
            _confettiTrigger.value = System.currentTimeMillis()
        }
    }

    /** Resets the trigger back to 0 once a celebration has actually been shown (called from
     *  ConfettiOverlay's LaunchedEffect right after its animation finishes) - without this, the
     *  same non-zero timestamp stays in this StateFlow forever, and since ItemDetailDialog /
     *  EpisodeDetailDialog are freshly composed every time a show is opened (not just re-shown),
     *  a fresh ConfettiOverlay composition would treat that stale leftover value as a brand new
     *  trigger and replay the animation on every show opened afterward, not just the one that
     *  actually earned it. Also called from [closeItem] / [closeEpisode] as a safety net, in
     *  case the dialog is closed mid-animation before the LaunchedEffect path gets to it. */
    fun clearConfettiTrigger() {
        _confettiTrigger.value = 0L
    }

    /** Patches the tapped episode in place instead of re-fetching + re-parsing the whole item
     *  (all its episodes) from the DB, which used to make every single eye-icon tap noticeably
     *  laggy on shows with a large episode count. Only the resulting status - a single string -
     *  comes back from the DB round trip. */
    fun toggleEpisode(episodeId: Long, watched: Boolean) {
        val item = _selectedItem.value ?: return
        val ep = item.episodes.firstOrNull { it.id == episodeId } ?: return
        if (watched) requestMarkWatched(ep) else applyEpisodeWatched(episodeId, false)
    }

    /** "Mark all watched" only ever applies to episodes that have actually aired - future,
     *  scheduled episodes are skipped so they can't be tracked before they exist. "Clear" isn't
     *  restricted since un-watching an unaired episode (already unwatched) is a no-op anyway. */
    fun setSeasonWatched(season: Int, watched: Boolean) {
        val item = _selectedItem.value ?: return
        val idSet = item.episodes
            .filter { it.season == season && (!watched || hasAired(it.airDate)) }
            .map { it.id }
            .toSet()
        val updated = item.copy(
            episodes = item.episodes.map { if (it.id in idSet) it.copy(watched = watched) else it }
        )
        _selectedItem.value = updated
        if (updated.type == "show") {
            _activeHeroSeason.value = defaultActiveSeason(updated)
        }
        viewModelScope.launch {
            val newStatus = if (watched) {
                repo.setEpisodesWatched(item.id, idSet.toList())
            } else {
                repo.setSeasonWatched(item.id, season, false)
            }
            if (newStatus != null) {
                _selectedItem.value = _selectedItem.value?.copy(status = newStatus)
            }
            if (watched) celebrateIfCaughtUp(newStatus)
        }
    }

    fun refreshShow() {
        val item = _selectedItem.value ?: return
        viewModelScope.launch {
            _refreshStatus.value = "Checking TVDB…"
            try {
                val newCount = repo.refreshShow(item.id)
                _refreshStatus.value = if (newCount > 0) "Found $newCount new episode${if (newCount == 1) "" else "s"}."
                                        else "No new episodes yet."
                _selectedItem.value = repo.getItem(item.id)
                _expandedSeasons.value = defaultExpandedSeasons(_selectedItem.value)
                _activeHeroSeason.value = defaultActiveSeason(_selectedItem.value)
            } catch (e: Exception) {
                _refreshStatus.value = "Couldn't refresh: ${e.message}"
            }
        }
    }

    fun deleteItem() {
        val item = _selectedItem.value ?: return
        openItemJob?.cancel()
        openItemJob = null
        watchProvidersJob?.cancel()
        watchProvidersJob = null
        viewModelScope.launch {
            repo.deleteItem(item.id)
            _detailOpen.value = false
            _detailLoading.value = false
            _selectedItem.value = null
            _activeHeroSeason.value = null
            _selectedEpisode.value = null
            _watchProviders.value = null
            _watchProvidersLink.value = null
            _watchProvidersError.value = null
            _watchProvidersLoading.value = false
            clearConfettiTrigger()
            discoverCache.clear()
            loadLibrary()
            if (_bottomTab.value == "profile") loadStats()
        }
    }

    // ---- stats ----
    private val _stats = MutableStateFlow<Stats?>(null)
    val stats: StateFlow<Stats?> = _stats.asStateFlow()
    private val _weeklyEpisodes = MutableStateFlow<List<WeeklyEpisodeCount>?>(null)
    val weeklyEpisodes: StateFlow<List<WeeklyEpisodeCount>?> = _weeklyEpisodes.asStateFlow()
    private val _monthlyEpisodes = MutableStateFlow<List<MonthlyEpisodeCount>?>(null)
    val monthlyEpisodes: StateFlow<List<MonthlyEpisodeCount>?> = _monthlyEpisodes.asStateFlow()
    private val _avgEpisodesPerWeek = MutableStateFlow<Double?>(null)
    val avgEpisodesPerWeek: StateFlow<Double?> = _avgEpisodesPerWeek.asStateFlow()
    private val _remainingEpisodes = MutableStateFlow<Int?>(null)
    val remainingEpisodes: StateFlow<Int?> = _remainingEpisodes.asStateFlow()
    // Movie equivalents of the four above, sourced from items.watched_at/status instead of
    // episodes - see Repository.getWeeklyMovies() etc.
    private val _weeklyMovies = MutableStateFlow<List<WeeklyEpisodeCount>?>(null)
    val weeklyMovies: StateFlow<List<WeeklyEpisodeCount>?> = _weeklyMovies.asStateFlow()
    private val _monthlyMovies = MutableStateFlow<List<MonthlyEpisodeCount>?>(null)
    val monthlyMovies: StateFlow<List<MonthlyEpisodeCount>?> = _monthlyMovies.asStateFlow()
    private val _avgMoviesPerWeek = MutableStateFlow<Double?>(null)
    val avgMoviesPerWeek: StateFlow<Double?> = _avgMoviesPerWeek.asStateFlow()
    private val _remainingMovies = MutableStateFlow<Int?>(null)
    val remainingMovies: StateFlow<Int?> = _remainingMovies.asStateFlow()
    fun loadStats() {
        fun launchStat(block: suspend () -> Unit) {
            viewModelScope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        launchStat { _stats.value = repo.getStats() }
        launchStat { _weeklyEpisodes.value = repo.getWeeklyEpisodes() }
        launchStat { _monthlyEpisodes.value = repo.getMonthlyEpisodes() }
        launchStat { _avgEpisodesPerWeek.value = repo.getAverageEpisodesPerWeek() }
        launchStat { _remainingEpisodes.value = repo.getRemainingEpisodesToWatch() }
        launchStat { _weeklyMovies.value = repo.getWeeklyMovies() }
        launchStat { _monthlyMovies.value = repo.getMonthlyMovies() }
        launchStat { _avgMoviesPerWeek.value = repo.getAverageMoviesPerWeek() }
        launchStat { _remainingMovies.value = repo.getRemainingMoviesToWatch() }
    }

    private val _weeklyEpisodesOpen = MutableStateFlow(false)
    val weeklyEpisodesOpen: StateFlow<Boolean> = _weeklyEpisodesOpen.asStateFlow()
    fun openWeeklyEpisodes() { _weeklyEpisodesOpen.value = true }
    fun closeWeeklyEpisodes() { _weeklyEpisodesOpen.value = false }

    private val _moviesWatchedOpen = MutableStateFlow(false)
    val moviesWatchedOpen: StateFlow<Boolean> = _moviesWatchedOpen.asStateFlow()
    private val _moviesWatchedList = MutableStateFlow<List<Item>?>(null)
    val moviesWatchedList: StateFlow<List<Item>?> = _moviesWatchedList.asStateFlow()

    fun openMoviesWatched() {
        _moviesWatchedOpen.value = true
        viewModelScope.launch { _moviesWatchedList.value = repo.getLibrary(status = "completed", type = "movie") }
    }
    fun closeMoviesWatched() { _moviesWatchedOpen.value = false }

    // ---- shows completed list (opened by tapping the "Shows completed" stat card) ----
    private val _showsCompletedOpen = MutableStateFlow(false)
    val showsCompletedOpen: StateFlow<Boolean> = _showsCompletedOpen.asStateFlow()
    private val _showsCompleted = MutableStateFlow<List<Item>?>(null)
    val showsCompleted: StateFlow<List<Item>?> = _showsCompleted.asStateFlow()

    fun openShowsCompleted() {
        _showsCompletedOpen.value = true
        viewModelScope.launch { _showsCompleted.value = repo.getLibrary(status = "completed", type = "show") }
    }
    fun closeShowsCompleted() { _showsCompletedOpen.value = false }

    // ---- TV Time import ----
    private val _importOpen = MutableStateFlow(false)
    val importOpen: StateFlow<Boolean> = _importOpen.asStateFlow()
    private val _importRunning = MutableStateFlow(false)
    val importRunning: StateFlow<Boolean> = _importRunning.asStateFlow()
    private val _importProgress = MutableStateFlow("")
    val importProgress: StateFlow<String> = _importProgress.asStateFlow()
    private val _importResult = MutableStateFlow<ImportSummary?>(null)
    val importResult: StateFlow<ImportSummary?> = _importResult.asStateFlow()
    private val _importError = MutableStateFlow<String?>(null)
    val importError: StateFlow<String?> = _importError.asStateFlow()

    fun openTvTimeImport() {
        _importOpen.value = true
        _importRunning.value = false
        _importProgress.value = ""
        _importResult.value = null
        _importError.value = null
    }

    fun closeTvTimeImport() {
        _importOpen.value = false
    }

    /** Reads and parses the picked file off the main thread, then hands it to the repository to
     *  match/add shows & movies against TVDB and mark episodes watched. */
    fun importTvTimeFile(uri: Uri) {
        viewModelScope.launch {
            _importRunning.value = true
            _importError.value = null
            _importResult.value = null
            try {
                _importProgress.value = "Reading file…"
                val parsed = withContext(Dispatchers.IO) {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Couldn't open that file")
                    if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) {
                        throw IllegalStateException(
                            "That doesn't look like a .zip file. Request your data export from TV Time's " +
                                "account settings and pick the .zip it sends you."
                        )
                    }
                    TvTimeParser.parseGdprZip(bytes)
                }
                if (parsed.shows.isEmpty() && parsed.movies.isEmpty()) {
                    _importError.value = "No watch history found in that file. Make sure you picked your TV Time GDPR data export .zip."
                    return@launch
                }
                val summary = repo.importTvTimeGdpr(parsed) { msg -> _importProgress.value = msg }
                _importResult.value = summary
                loadLibrary()
                loadStats()
            } catch (e: Exception) {
                _importError.value = e.message ?: "Import failed"
            } finally {
                _importRunning.value = false
            }
        }
    }

    // ---- weekly episode check ----
    // The actual weekly cadence is scheduled once, app-wide, by WatchTrackerApplication via
    // WorkManager (data/EpisodeCheckWorker.kt) - it runs whether or not this ViewModel/screen is
    // alive. This section just lets the Profile screen show when that last ran and trigger the
    // same check on demand, so the user isn't stuck waiting up to 7 days to see it work.
    private val _lastEpisodeCheckAt = MutableStateFlow(prefs.lastEpisodeCheckAt)
    val lastEpisodeCheckAt: StateFlow<Long> = _lastEpisodeCheckAt.asStateFlow()

    private val _episodeCheckRunning = MutableStateFlow(false)
    val episodeCheckRunning: StateFlow<Boolean> = _episodeCheckRunning.asStateFlow()

    /** Refreshes every show in Watch Next, Backlog and Up To Date against TVDB right now,
     *  same set of shows and same per-show call ([Repository.refreshShow]) as the background
     *  worker uses. Best-effort per show - one show's network hiccup doesn't stop the rest. */
    // ---- "Translate descriptions to English" (library-wide sweep - see
    // Repository.translateLibraryToEnglish) ----
    private val _translateLibraryRunning = MutableStateFlow(false)
    val translateLibraryRunning: StateFlow<Boolean> = _translateLibraryRunning.asStateFlow()
    private val _translateLibraryStatus = MutableStateFlow<String?>(null)
    val translateLibraryStatus: StateFlow<String?> = _translateLibraryStatus.asStateFlow()

    fun translateLibraryNow() {
        if (_translateLibraryRunning.value) return
        viewModelScope.launch {
            _translateLibraryRunning.value = true
            _translateLibraryStatus.value = "Checking…"
            try {
                val result = repo.translateLibraryToEnglish { done, total ->
                    _translateLibraryStatus.value = "Checking $done / $total…"
                }
                _translateLibraryStatus.value = buildString {
                    append(
                        if (result.changed == 0) "Nothing needed translating"
                        else "Translated ${result.changed} ${if (result.changed == 1) "item" else "items"} to English"
                    )
                    if (result.stillNotEnglish > 0) {
                        append(" - ${result.stillNotEnglish} couldn't be translated (offline, or no English text exists)")
                    }
                }
                loadLibrary()
            } catch (e: Exception) {
                _translateLibraryStatus.value = "Couldn't finish - check your connection and try again"
            } finally {
                _translateLibraryRunning.value = false
            }
        }
    }

    fun checkForNewEpisodesNow() {
        if (_episodeCheckRunning.value) return
        viewModelScope.launch {
            _episodeCheckRunning.value = true
            try {
                val shows = repo.getLibrary(status = "watching", type = "show") +
                    repo.getLibrary(status = "up_to_date", type = "show")
                for (show in shows) {
                    try {
                        repo.refreshShow(show.id)
                    } catch (e: Exception) {
                        // best-effort - keep checking the rest of the library
                    }
                }
                prefs.lastEpisodeCheckAt = System.currentTimeMillis()
                _lastEpisodeCheckAt.value = prefs.lastEpisodeCheckAt
                if (_currentType.value == "show") loadLibrary()
            } finally {
                _episodeCheckRunning.value = false
            }
        }
    }

    // ---- export (manual, to a picked file) ----
    private val _exportOpen = MutableStateFlow(false)
    val exportOpen: StateFlow<Boolean> = _exportOpen.asStateFlow()
    private val _exportRunning = MutableStateFlow(false)
    val exportRunning: StateFlow<Boolean> = _exportRunning.asStateFlow()
    private val _exportResult = MutableStateFlow<ExportSummary?>(null)
    val exportResult: StateFlow<ExportSummary?> = _exportResult.asStateFlow()
    private val _exportError = MutableStateFlow<String?>(null)
    val exportError: StateFlow<String?> = _exportError.asStateFlow()

    fun openExportDialog() {
        _exportOpen.value = true
        _exportRunning.value = false
        _exportResult.value = null
        _exportError.value = null
    }

    fun closeExportDialog() {
        _exportOpen.value = false
    }

    /** Writes the current library out to the file the user just picked via
     *  ActivityResultContracts.CreateDocument, in the same format TvTimeParser expects to read
     *  back in - so this same file can later be re-imported via "Import from TV Time". */
    fun exportToUri(uri: Uri) {
        viewModelScope.launch {
            _exportRunning.value = true
            _exportError.value = null
            _exportResult.value = null
            try {
                val (bytes, summary) = withContext(Dispatchers.IO) { repo.exportTvTimeGdpr() }
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("Couldn't write to that location")
                }
                _exportResult.value = summary
            } catch (e: Exception) {
                _exportError.value = e.message ?: "Export failed"
            } finally {
                _exportRunning.value = false
            }
        }
    }

    // ---- automatic export (background, into a picked folder) ----
    // The actual cadence is scheduled/rescheduled by AutoExportScheduler (data/AutoExportWorker.kt),
    // both here (whenever the setting changes) and once app-wide at process start from
    // WatchTrackerApplication, so it keeps running even if this ViewModel/screen isn't alive.
    private val _autoExportEnabled = MutableStateFlow(prefs.autoExportEnabled)
    val autoExportEnabled: StateFlow<Boolean> = _autoExportEnabled.asStateFlow()

    private val _autoExportFolderUri = MutableStateFlow(prefs.autoExportFolderUri)
    val autoExportFolderUri: StateFlow<String?> = _autoExportFolderUri.asStateFlow()

    private val _autoExportFolderName = MutableStateFlow<String?>(null)
    val autoExportFolderName: StateFlow<String?> = _autoExportFolderName.asStateFlow()

    init {
        val savedUri = prefs.autoExportFolderUri
        if (!savedUri.isNullOrBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                _autoExportFolderName.value = folderDisplayName(savedUri)
            }
        }
    }

    /** Turns a picked tree Uri into something readable like "Documents/Backups" instead of the
     *  raw content:// Uri, for display on the Profile screen. Falls back to the raw Uri string
     *  if it can't be resolved (e.g. after the app's cached DocumentFile lookup fails). */
    private fun folderDisplayName(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        return try {
            val uri = Uri.parse(uriString)
            androidx.documentfile.provider.DocumentFile.fromTreeUri(getApplication<Application>(), uri)?.name
                ?: uri.lastPathSegment
        } catch (e: Exception) {
            uriString
        }
    }

    private val _lastAutoExportAt = MutableStateFlow(prefs.lastAutoExportAt)
    val lastAutoExportAt: StateFlow<Long> = _lastAutoExportAt.asStateFlow()

    /** Persists read/write access to the picked folder beyond this one Activity session (SAF
     *  grants are otherwise revoked when the app process dies), then turns auto-export on and
     *  (re)schedules the weekly job to use it. */
    fun setAutoExportFolder(uri: Uri) {
        val app = getApplication<Application>()
        try {
            app.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            _exportError.value = "Couldn't get permanent access to that folder"
            return
        }
        val uriStr = uri.toString()
        prefs.autoExportFolderUri = uriStr
        prefs.autoExportEnabled = true
        _autoExportFolderUri.value = uriStr
        _autoExportEnabled.value = true
        AutoExportScheduler.reschedule(app)
        viewModelScope.launch(Dispatchers.IO) {
            _autoExportFolderName.value = folderDisplayName(uriStr)
        }
    }

    /** Only meaningful to turn back on if a folder was already picked - the Profile screen's
     *  toggle is disabled until [setAutoExportFolder] has run at least once. */
    fun setAutoExportEnabled(enabled: Boolean) {
        prefs.autoExportEnabled = enabled
        _autoExportEnabled.value = enabled
        AutoExportScheduler.reschedule(getApplication<Application>())
    }

    companion object {
        fun factory(app: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(app) as T
            }
    }
}
