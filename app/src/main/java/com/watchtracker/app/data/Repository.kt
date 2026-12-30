package com.watchtracker.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

private val FINISHED_AIRING_STATUSES = setOf("ended", "cancelled", "canceled")
private val CONTINUING_AIRING_STATUSES = setOf(
    "continuing", "returning series", "in production", "upcoming", "planned", "pilot"
)
// plan_to_watch is included so that tracking the first episode of a show moves it out of
// "Plan to Watch" and into "watching" (from where it lands in Watch Next / Backlog / Up To
// Date / Completed based on air + tracking activity). "dropped" is deliberately excluded -
// a show the user dropped should never be moved automatically by episode-tracking activity.
private val AUTO_TRANSITIONABLE_STATUSES = setOf("watching", "up_to_date", "completed", "plan_to_watch")
const val WATCH_BUCKET_DAYS = 30

// How many shows/movies importTvTimeGdpr matches against TVDB at once. Import time is dominated
// by network round trips (2+ per show), not local work, so this is what actually determines
// import speed. Kept modest to stay well clear of any per-key rate limit on TVDB's API rather
// than maximize raw throughput.
private const val IMPORT_CONCURRENCY = 6

class Repository(private val db: AppDatabase, private val tvdb: TvdbClient, private val tmdb: TmdbClient) {

    companion object {
        /** Below this many TVDB hits, a search is treated as "came up short" and gets topped up
         *  with TMDB results too (deduplicated by matching titles - see [search]) - not just a
         *  literal zero-results fallback, since TVDB returning one loosely-related hit for an
         *  obscure or newer title shouldn't stop TMDB from being checked as well. */
        private const val SEARCH_FALLBACK_THRESHOLD = 3
    }

    // ---------- search & add ----------

    /** Searches TVDB first (the primary source); if it comes back with too few hits (see
     *  [SEARCH_FALLBACK_THRESHOLD]) - including a TVDB call failing outright, e.g. no key set -
     *  TMDB is queried too and merged in, skipping anything that's clearly the same title TVDB
     *  already returned (case-insensitive title+year match) so the list doesn't show duplicates
     *  from both sources. If TMDB has no key configured, this is a no-op extra check, not an
     *  error - same best-effort contract as every other TMDB fallback in this app. */
    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val tvdbResults = try {
            tvdb.search(query)
        } catch (e: Exception) {
            emptyList()
        }
        if (tvdbResults.size >= SEARCH_FALLBACK_THRESHOLD || !tmdb.hasApiKey()) return@withContext tvdbResults

        val tmdbResults = tmdb.search(query)
        val seen = tvdbResults.map { (it.title.trim().lowercase()) to it.year }.toSet()
        val newFromTmdb = tmdbResults.filterNot { (it.title.trim().lowercase() to it.year) in seen }
        (tvdbResults + newFromTmdb).distinctBy { Triple(it.tvdbId, it.type, it.source) }
    }

    /** Adds a search result to the local library, fetching full details first - from TVDB or
     *  TMDB depending on [SearchResult.source], whichever this result actually came from. */
    suspend fun addItem(result: SearchResult, status: String = "plan_to_watch"): Long =
        withContext(Dispatchers.IO) {
            if (result.source == "tmdb") {
                addItemFromTmdb(result, status)
            } else if (result.type == "show") {
                val details = tvdb.getSeriesExtended(result.tvdbId)
                val overview = betterEnglishOverview(details.overview, "show", details.tvdbId, "tvdb", details.title, details.year)
                    ?: details.overview
                val itemId = db.insertOrUpdateItem(
                    tvdbId = details.tvdbId, type = "show", title = details.title,
                    posterUrl = details.posterUrl, backdropUrl = details.backdropUrl, status = status, runtimeMin = null,
                    airingStatus = details.airingStatus, overview = overview, year = details.year,
                    genresCsv = details.genres.joinToString(",").ifBlank { null }, source = "tvdb"
                )
                db.upsertEpisodes(itemId, details.episodes)
                val seasonBanners = enrichSeasonBannersIfNeeded(details, "tvdb")
                db.upsertSeasonBanners(itemId, seasonBanners)
                itemId
            } else {
                val details = tvdb.getMovieExtended(result.tvdbId)
                val overview = betterEnglishOverview(details.overview, "movie", details.tvdbId, "tvdb", details.title, details.year)
                    ?: details.overview
                db.insertOrUpdateItem(
                    tvdbId = details.tvdbId, type = "movie", title = details.title,
                    posterUrl = details.posterUrl, backdropUrl = details.backdropUrl, status = status, runtimeMin = details.runtimeMin,
                    airingStatus = null, overview = overview, year = details.year,
                    genresCsv = details.genres.joinToString(",").ifBlank { null }, source = "tvdb"
                )
            }
        }

    private suspend fun addItemFromTmdb(result: SearchResult, status: String): Long {
        return if (result.type == "show") {
            val details = tmdb.getSeriesExtended(result.tvdbId)
            val itemId = db.insertOrUpdateItem(
                tvdbId = details.tvdbId, type = "show", title = details.title,
                posterUrl = details.posterUrl, backdropUrl = details.backdropUrl, status = status, runtimeMin = null,
                airingStatus = details.airingStatus, overview = details.overview, year = details.year,
                genresCsv = details.genres.joinToString(",").ifBlank { null }, source = "tmdb"
            )
            db.upsertEpisodes(itemId, details.episodes)
            db.upsertSeasonBanners(itemId, details.seasonBanners)
            itemId
        } else {
            val details = tmdb.getMovieExtended(result.tvdbId)
            db.insertOrUpdateItem(
                tvdbId = details.tvdbId, type = "movie", title = details.title,
                posterUrl = details.posterUrl, backdropUrl = details.backdropUrl, status = status, runtimeMin = details.runtimeMin,
                airingStatus = null, overview = details.overview, year = details.year,
                genresCsv = details.genres.joinToString(",").ifBlank { null }, source = "tmdb"
            )
        }
    }

    fun isInLibrary(tvdbId: Long, type: String, source: String = "tvdb"): Item? = db.getItemByTvdb(tvdbId, type, source)

    // ---------- Discover (Trending & Top Rated) ----------

    data class DiscoverSectionResult(
        val visible: List<SearchResult>,
        val reserve: List<SearchResult>,
        val nextPage: Int,
        val source: String, // "tmdb" | "tvdb"
        val exhausted: Boolean = false
    )

    data class DiscoverFeedResult(
        val shows: DiscoverSectionResult,
        val movies: DiscoverSectionResult
    )

    data class DiscoverPageBatch(
        val items: List<SearchResult>,
        val nextPage: Int,
        val source: String,
        val exhausted: Boolean
    )

    suspend fun dismissSuggestion(tvdbId: Long, type: String, source: String) = withContext(Dispatchers.IO) {
        db.dismissSuggestion(tvdbId, type, source)
    }

    private fun filterDiscoverItems(
        raw: List<SearchResult>,
        type: String,
        libraryItems: List<Item>,
        dismissed: Set<Pair<Long, String>>,
        excluded: List<SearchResult> = emptyList()
    ): List<SearchResult> {
        val libByIdSource = libraryItems.filter { it.type == type }.map { it.tvdbId to it.source }.toSet()
        val libByTitleYear = libraryItems
            .filter { it.type == type }
            .map { it.title.trim().lowercase(Locale.US) to it.year }
            .toSet()
        val excludedByIdSource = excluded.filter { it.type == type }.map { it.tvdbId to it.source }.toSet()
        val excludedByTitleYear = excluded
            .filter { it.type == type }
            .map { it.title.trim().lowercase(Locale.US) to it.year }
            .toSet()
        val excludedTitlesNoYear = excluded
            .filter { it.type == type && it.year == null }
            .map { it.title.trim().lowercase(Locale.US) }
            .toSet()

        return raw.filterNot { r ->
            if ((r.tvdbId to r.source) in dismissed) return@filterNot true
            if ((r.tvdbId to r.source) in libByIdSource) return@filterNot true
            if ((r.tvdbId to r.source) in excludedByIdSource) return@filterNot true
            val normTitle = r.title.trim().lowercase(Locale.US)
            if ((normTitle to r.year) in libByTitleYear) return@filterNot true
            if (r.year == null && (normTitle to null) in libByTitleYear) return@filterNot true
            if ((normTitle to r.year) in excludedByTitleYear) return@filterNot true
            if (normTitle in excludedTitlesNoYear) return@filterNot true
            if (r.year == null && excluded.any { it.type == type && it.title.trim().equals(normTitle, ignoreCase = true) }) {
                return@filterNot true
            }
            false
        }.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    }

    private suspend fun fetchDiscoverType(
        type: String,
        isTopRated: Boolean,
        year: Int?,
        libraryItems: List<Item>,
        dismissed: Set<Pair<Long, String>>
    ): DiscoverSectionResult {
        if (tmdb.hasApiKey()) {
            try {
                val combined = mutableListOf<SearchResult>()
                var filtered = emptyList<SearchResult>()
                var page = 1
                var lastRawEmpty = false
                while (page <= 3) {
                    val rawPage = try {
                        if (isTopRated) tmdb.getTopRated(type, year, page = page) else tmdb.getTrending(type, page = page)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (page == 1) throw e
                        break
                    }
                    if (rawPage.isEmpty()) {
                        lastRawEmpty = true
                        page++
                        break
                    }
                    combined.addAll(rawPage)
                    val distinctRaw = combined.distinctBy { Triple(it.tvdbId, it.type, it.source) }
                    filtered = filterDiscoverItems(distinctRaw, type, libraryItems, dismissed)
                    page++
                    if (filtered.size >= 20) break
                }
                return DiscoverSectionResult(
                    visible = filtered.take(20),
                    reserve = filtered.drop(20),
                    nextPage = page,
                    source = "tmdb",
                    exhausted = lastRawEmpty
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to TVDB below
            }
        }
        val combinedTvdb = mutableListOf<SearchResult>()
        var filteredTvdb = emptyList<SearchResult>()
        var tvdbPage = 0
        var lastTvdbEmpty = false
        while (tvdbPage <= 2) {
            val rawPage = try {
                tvdb.getPopularByFilter(type, year, page = tvdbPage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tvdbPage == 0) throw e
                break
            }
            if (rawPage.isEmpty()) {
                lastTvdbEmpty = true
                tvdbPage++
                break
            }
            combinedTvdb.addAll(rawPage)
            val distinctRaw = combinedTvdb.distinctBy { Triple(it.tvdbId, it.type, it.source) }
            filteredTvdb = filterDiscoverItems(distinctRaw, type, libraryItems, dismissed)
            tvdbPage++
            if (filteredTvdb.size >= 20) break
        }
        return DiscoverSectionResult(
            visible = filteredTvdb.take(20),
            reserve = filteredTvdb.drop(20),
            nextPage = tvdbPage,
            source = "tvdb",
            exhausted = lastTvdbEmpty
        )
    }

    suspend fun getDiscoverTrending(): DiscoverFeedResult = withContext(Dispatchers.IO) {
        val libraryItems = db.getItems(status = null, type = null)
        val dismissedShows = db.getDismissedIds("show")
        val dismissedMovies = db.getDismissedIds("movie")
        coroutineScope {
            val showsDeferred = async { fetchDiscoverType("show", isTopRated = false, year = null, libraryItems, dismissedShows) }
            val moviesDeferred = async { fetchDiscoverType("movie", isTopRated = false, year = null, libraryItems, dismissedMovies) }
            DiscoverFeedResult(showsDeferred.await(), moviesDeferred.await())
        }
    }

    suspend fun getDiscoverTopRated(year: Int?): DiscoverFeedResult = withContext(Dispatchers.IO) {
        val libraryItems = db.getItems(status = null, type = null)
        val dismissedShows = db.getDismissedIds("show")
        val dismissedMovies = db.getDismissedIds("movie")
        coroutineScope {
            val showsDeferred = async { fetchDiscoverType("show", isTopRated = true, year = year, libraryItems, dismissedShows) }
            val moviesDeferred = async { fetchDiscoverType("movie", isTopRated = true, year = year, libraryItems, dismissedMovies) }
            DiscoverFeedResult(showsDeferred.await(), moviesDeferred.await())
        }
    }

    suspend fun fetchDiscoverNextPage(
        type: String,
        isTopRated: Boolean,
        year: Int?,
        startPage: Int,
        source: String,
        excluded: List<SearchResult>
    ): DiscoverPageBatch = withContext(Dispatchers.IO) {
        val libraryItems = db.getItems(status = null, type = null)
        val dismissed = db.getDismissedIds(type)
        var page = startPage
        repeat(5) {
            val raw = if (source == "tmdb") {
                if (isTopRated) tmdb.getTopRated(type, year, page = page) else tmdb.getTrending(type, page = page)
            } else {
                tvdb.getPopularByFilter(type, year, page = page)
            }
            if (raw.isEmpty()) {
                return@withContext DiscoverPageBatch(
                    items = emptyList(),
                    nextPage = page,
                    source = source,
                    exhausted = true
                )
            }
            val filtered = filterDiscoverItems(raw, type, libraryItems, dismissed, excluded)
            page++
            if (filtered.isNotEmpty()) {
                return@withContext DiscoverPageBatch(
                    items = filtered,
                    nextPage = page,
                    source = source,
                    exhausted = (source == "tmdb" && page > 500) || (source == "tvdb" && page > 20)
                )
            }
        }
        DiscoverPageBatch(
            items = emptyList(),
            nextPage = page,
            source = source,
            exhausted = (source == "tmdb" && page > 500) || (source == "tvdb" && page > 20)
        )
    }

    /** "Available on" for an item's detail screen: which streaming services it's on in India,
     *  via TMDB's watch-providers data (JustWatch-sourced) - see TmdbClient.getWatchProviders.
     *  TMDB-only (no TVDB equivalent), so this returns an empty list outright if no TMDB key is
     *  configured, same best-effort contract as the rest of this suggestions/enrichment family.
     *
     *  Resolving *which* TMDB title this is depends on [Item.source]:
     *  - TMDB-sourced items already carry their own TMDB id as [Item.tvdbId].
     *  - TVDB-sourced shows are resolved via TMDB's TVDB-id cross-reference (exact, no
     *    guessing - see [TmdbClient.findTvByTvdbId]).
     *  - TVDB-sourced movies have no such cross-reference on TMDB's side, so they fall back to
     *    a title search, preferring a result within a year of the recorded release year (same
     *    matching heuristic already used for TV Time movie import - see [importOneMovie]).
     *    This is a best-guess, not a guaranteed-correct match, for that one case. */
    suspend fun getWatchProviders(item: Item): WatchProvidersResult = withContext(Dispatchers.IO) {
        if (!tmdb.hasApiKey()) return@withContext WatchProvidersResult()
        try {
            val tmdbId = resolveTmdbId(item.type, item.tvdbId, item.source, item.title, item.year)
                ?: return@withContext WatchProvidersResult()
            tmdb.getWatchProviders(tmdbId, item.type)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TmdbAuthException) {
            WatchProvidersResult(error = "Invalid TMDB API key or Read Access Token. Tap to update.")
        } catch (e: java.io.IOException) {
            WatchProvidersResult(error = "Couldn't reach TMDB. Check your internet connection and tap to retry.")
        } catch (e: Exception) {
            WatchProvidersResult(error = "Couldn't load streaming availability. Tap to retry.")
        }
    }

    /** Finds the TMDB id for a title that may have come from either source.
     *  Uses TMDB's `/find` by TVDB id, TVDB's own `remoteIds` (TMDB/IMDB cross-references),
     *  and finally dedicated `/search/tv` or `/search/movie` title+year search. */
    private suspend fun resolveTmdbId(type: String, id: Long, source: String, title: String, year: Int?): Long? {
        if (source == "tmdb") return id
        return if (type == "show") {
            tmdb.findTvByTvdbId(id)?.let { return it }
            val remoteIds = tvdb.getRemoteIds(id, "show")
            if (remoteIds.tmdbId != null) return remoteIds.tmdbId
            if (remoteIds.imdbId != null) {
                tmdb.findByImdbId(remoteIds.imdbId, "show")?.let { return it }
            }
            searchTmdbByTitle(type = "show", title = title, year = year)
        } else {
            val remoteIds = tvdb.getRemoteIds(id, "movie")
            if (remoteIds.tmdbId != null) return remoteIds.tmdbId
            if (remoteIds.imdbId != null) {
                tmdb.findByImdbId(remoteIds.imdbId, "movie")?.let { return it }
            }
            tmdb.findMovieByTvdbId(id)?.let { return it }
            searchTmdbByTitle(type = "movie", title = title, year = year)
        }
    }

    private suspend fun searchTmdbByTitle(type: String, title: String, year: Int?): Long? {
        val trimmed = title.trim()
        if (trimmed.isBlank()) return null
        val stripped = trimmed.replace(Regex("""\s*\([^)]*\)\s*$"""), "").trim()
        val queries = buildList {
            add(trimmed)
            if (stripped.isNotBlank() && !stripped.equals(trimmed, ignoreCase = true)) add(stripped)
        }

        for (q in queries) {
            val withYear = if (year != null) {
                if (type == "show") tmdb.searchTv(q, year) else tmdb.searchMovie(q, year)
            } else {
                emptyList()
            }
            val candidates = withYear.ifEmpty {
                if (type == "show") tmdb.searchTv(q, null) else tmdb.searchMovie(q, null)
            }
            if (candidates.isEmpty()) continue

            val yearMatches = if (year != null) {
                candidates.filter { it.year != null && kotlin.math.abs(it.year - year) <= 1 }
            } else {
                emptyList()
            }
            val best = yearMatches.firstOrNull { it.title.equals(q, ignoreCase = true) }
                ?: yearMatches.firstOrNull()
                ?: candidates.firstOrNull { it.title.equals(q, ignoreCase = true) }
                ?: candidates.firstOrNull()
            if (best != null) return best.tvdbId
        }
        return null
    }

    /** TMDB's human-written English synopsis for a TVDB-sourced title, or null. TMDB-sourced
     *  items are skipped - TmdbClient already asked TMDB for English (and for the original
     *  language to translate, if there wasn't one) when it fetched them. Preferred over machine
     *  translation wherever it exists, and the only route for languages with no on-device model. */
    private suspend fun englishOverviewFromTmdb(type: String, id: Long, source: String, title: String, year: Int?): String? {
        if (source == "tmdb" || !tmdb.hasApiKey()) return null
        return try {
            val tmdbId = resolveTmdbId(type, id, source, title, year) ?: return null
            tmdb.getEnglishOverview(tmdbId, type)?.takeIf { AutoTranslator.isEnglishDescription(it) }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * One pass over the whole library converting any show/movie title or description that isn't
     * English. Everything else in this file translates lazily, when an item is *opened* - which
     * would leave anything you never reopen in its original language - so this is the "do it
     * all now" version. Each item goes through [ensureItemTranslated] (TMDB's English text
     * first, then on-device / online translation), failures are skipped per item, and
     * [onProgress] reports (done, total) as it goes.
     */
    suspend fun translateLibraryToEnglish(onProgress: (done: Int, total: Int) -> Unit): LibraryTranslationResult =
        withContext(Dispatchers.IO) {
            val items = db.getItems(status = null, type = null)
            var changed = 0
            var stillNotEnglish = 0
            for ((index, item) in items.withIndex()) {
                try {
                    val updated = ensureItemTranslated(item)
                    if (updated.title != item.title || updated.overview != item.overview) changed++
                    val overview = updated.overview
                    if (!overview.isNullOrBlank() && !AutoTranslator.isEnglishDescription(overview)) stillNotEnglish++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // best-effort - one item failing shouldn't stop the rest of the library
                }
                onProgress(index + 1, items.size)
            }
            LibraryTranslationResult(changed = changed, stillNotEnglish = stillNotEnglish)
        }

    /** If [current] isn't English, TMDB's English synopsis for the same title - else null. */
    private suspend fun betterEnglishOverview(current: String?, type: String, id: Long, source: String, title: String, year: Int?): String? {
        if (current.isNullOrBlank() || AutoTranslator.isEnglishDescription(current)) return null
        return englishOverviewFromTmdb(type, id, source, title, year)
    }

    /** For multi-season TVDB shows where one or more seasons lack season artwork on TVDB,
     *  supplements missing seasons with TMDB's high-res season posters when a TMDB key is
     *  configured. Never overwrites existing TVDB season backdrops or posters. */
    private suspend fun enrichSeasonBannersIfNeeded(details: SeriesDetails, source: String): List<SeasonBanner> {
        val distinctSeasons = (details.episodes.map { it.season } + details.seasonBanners.map { it.season })
            .filter { it > 0 }
            .distinct()
            .sorted()
        if (distinctSeasons.isEmpty() || source == "tmdb" || !tmdb.hasApiKey()) {
            return details.seasonBanners
        }
        val bySeason = details.seasonBanners.associateBy { it.season }.toMutableMap()
        val missingSeasons = distinctSeasons.filter { s -> bySeason[s]?.hasArtwork != true }
        if (missingSeasons.isEmpty()) return details.seasonBanners

        try {
            val tmdbId = resolveTmdbId("show", details.tvdbId, "tvdb", details.title, details.year)
                ?: return details.seasonBanners
            val tmdbPosters = tmdb.getSeasonPosters(tmdbId)
            for (s in missingSeasons) {
                val poster = tmdbPosters[s] ?: continue
                bySeason[s] = SeasonBanner(season = s, backdropUrl = null, posterUrl = poster)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // best-effort fallback
        }
        return bySeason.values.sortedBy { it.season }
    }

    /** Fetches full show/movie details for the "preview before adding" screen - from TVDB or
     *  TMDB depending on [source] - does not touch the local library at all. */
    suspend fun previewSeries(tvdbId: Long, source: String = "tvdb"): SeriesDetails = withContext(Dispatchers.IO) {
        val raw = if (source == "tmdb") tmdb.getSeriesExtended(tvdbId) else tvdb.getSeriesExtended(tvdbId)
        val enrichedBanners = enrichSeasonBannersIfNeeded(raw, source)
        val withBanners = if (enrichedBanners !== raw.seasonBanners) raw.copy(seasonBanners = enrichedBanners) else raw
        betterEnglishOverview(withBanners.overview, "show", tvdbId, source, withBanners.title, withBanners.year)
            ?.let { withBanners.copy(overview = it) } ?: withBanners
    }
    suspend fun previewMovie(tvdbId: Long, source: String = "tvdb"): MovieDetails = withContext(Dispatchers.IO) {
        val d = if (source == "tmdb") tmdb.getMovieExtended(tvdbId) else tvdb.getMovieExtended(tvdbId)
        betterEnglishOverview(d.overview, "movie", tvdbId, source, d.title, d.year)?.let { d.copy(overview = it) } ?: d
    }

    // ---------- reading ----------

    /** Mirrors GET /api/items - sweeps stale up_to_date shows first, same as the server did on read. */
    suspend fun getLibrary(status: String? = null, type: String? = null): List<Item> =
        withContext(Dispatchers.IO) {
            recomputeStaleUpToDateShows()
            val withBuckets = attachWatchingBucketData(db.getItems(status, type))
            attachTrackedSeasonPosters(withBuckets)
        }

    /** Attaches each show's currently tracked season poster (from season_artworks) so library cards
     *  under the Shows tab reflect the season being watched. */
    private fun attachTrackedSeasonPosters(items: List<Item>): List<Item> {
        if (items.none { it.type == "show" }) return items
        val postersByItemId = db.getTrackedSeasonPosters()
        if (postersByItemId.isEmpty()) return items
        return items.map { item ->
            val seasonPoster = postersByItemId[item.id] ?: return@map item
            item.copy(activeSeasonPosterUrl = seasonPoster)
        }
    }

    /** Fills in [Item.forcedWatchBucket] / [Item.latestUnwatchedAirDate] for every "watching"
     *  show in [items] via a single extra query (skipped entirely if there are none) - see
     *  [watchBucketOf] and LibraryScreen's Backlog sort for how they're used. */
    private fun attachWatchingBucketData(items: List<Item>): List<Item> {
        if (items.none { it.status == "watching" }) return items
        val bucketByItemId = db.getWatchingShowsBucketData(todayDateString()).associateBy { it.itemId }
        return items.map { item ->
            val bucket = bucketByItemId[item.id] ?: return@map item
            item.copy(forcedWatchBucket = bucket.forcedBucket, latestUnwatchedAirDate = bucket.latestUnwatchedAirDate)
        }
    }

    suspend fun getItem(id: Long): Item? = withContext(Dispatchers.IO) {
        recomputeShowStatus(id)
        val item = db.getItem(id) ?: return@withContext null
        if (item.type == "show") {
            item.copy(
                episodes = db.getEpisodes(id),
                seasonBanners = db.getSeasonBanners(id)
            )
        } else {
            item
        }
    }

    /** Backfills image/overview for a single episode from TVDB, for episodes tracked before the
     *  app started storing that data (or whose banner never got saved). No-op if already present
     *  or if the episode has no known TVDB id. */
    suspend fun ensureEpisodeMedia(episode: Episode): Episode = withContext(Dispatchers.IO) {
        if (episode.imageUrl != null && episode.overview != null) return@withContext episode
        val tvdbEpisodeId = episode.tvdbEpisodeId ?: return@withContext episode
        try {
            val media = tvdb.getEpisodeBase(tvdbEpisodeId)
            db.updateEpisodeMedia(episode.id, media.imageUrl, media.overview)
            episode.copy(imageUrl = media.imageUrl ?: episode.imageUrl, overview = media.overview ?: episode.overview)
        } catch (e: Exception) {
            episode // best-effort - leave the dialog showing whatever we already had
        }
    }

    /** Backfills title/poster/overview for a single item, for items whose local record is
     *  missing them (added before the app stored this data, a row that only ever got a bare
     *  title, etc) - from TVDB or TMDB depending on [Item.source]. No-op if everything's already
     *  present. Mirrors [ensureEpisodeMedia] below. */
    suspend fun ensureItemMedia(item: Item): Item = withContext(Dispatchers.IO) {
        val needsAiringStatus = item.type == "show" && item.airingStatus.isNullOrBlank()
        val needsSeasonBanners = item.type == "show" && item.seasonBanners.isEmpty() && item.episodes.any { it.season > 0 }
        if (item.title.isNotBlank() && item.overview != null && item.posterUrl != null && item.backdropUrl != null && !needsAiringStatus && !needsSeasonBanners) return@withContext item
        try {
            val media = if (item.type == "show") {
                val details = if (item.source == "tmdb") tmdb.getSeriesExtended(item.tvdbId) else tvdb.getSeriesExtended(item.tvdbId)
                val seasonBanners = enrichSeasonBannersIfNeeded(details, item.source)
                db.upsertSeasonBanners(item.id, seasonBanners)
                val bannerMap = db.getSeasonBanners(item.id)
                ExtendedMedia(details.title, details.posterUrl, details.backdropUrl, details.overview, details.airingStatus, bannerMap)
            } else {
                val details = if (item.source == "tmdb") tmdb.getMovieExtended(item.tvdbId) else tvdb.getMovieExtended(item.tvdbId)
                ExtendedMedia(details.title, details.posterUrl, details.backdropUrl, details.overview, null)
            }
            val newTitle = media.title.takeIf { it.isNotBlank() }
            db.updateItemMedia(item.id, newTitle, media.posterUrl, media.backdropUrl, media.overview)
            if (media.airingStatus != null && item.airingStatus == null) {
                db.updateItemMeta(item.id, media.airingStatus, media.overview ?: item.overview, item.year)
            }
            item.copy(
                title = newTitle ?: item.title,
                posterUrl = media.posterUrl ?: item.posterUrl,
                backdropUrl = media.backdropUrl ?: item.backdropUrl,
                overview = media.overview ?: item.overview,
                airingStatus = media.airingStatus ?: item.airingStatus,
                seasonBanners = if (media.seasonBanners.isNotEmpty()) media.seasonBanners else item.seasonBanners
            )
        } catch (e: Exception) {
            item // best-effort - leave the dialog showing whatever we already had
        }
    }

    private data class ExtendedMedia(
        val title: String,
        val posterUrl: String?,
        val backdropUrl: String?,
        val overview: String?,
        val airingStatus: String? = null,
        val seasonBanners: Map<Int, SeasonBanner> = emptyMap()
    )

    suspend fun getStats(): Stats = withContext(Dispatchers.IO) { db.getStats() }

    /** Episodes watched per week, oldest first, for the last [weeks] weeks (default 12). */
    suspend fun getWeeklyEpisodes(weeks: Int = 12): List<WeeklyEpisodeCount> =
        withContext(Dispatchers.IO) { db.getEpisodesPerWeek(weeks) }

    /** Episodes watched per month, oldest first, for the last [months] months (default 12). */
    suspend fun getMonthlyEpisodes(months: Int = 12): List<MonthlyEpisodeCount> =
        withContext(Dispatchers.IO) { db.getEpisodesPerMonth(months) }

    /** Average episodes watched per week, based on the last [weeks] weeks (default 12). */
    suspend fun getAverageEpisodesPerWeek(weeks: Int = 12): Double =
        withContext(Dispatchers.IO) { db.getAverageEpisodesPerWeek(weeks) }

    /** Unwatched, already-aired episodes across shows still being actively tracked. */
    suspend fun getRemainingEpisodesToWatch(): Int =
        withContext(Dispatchers.IO) { db.getRemainingEpisodesToWatch(todayDateString()) }

    /** Movies watched per week, oldest first, for the last [weeks] weeks (default 12). */
    suspend fun getWeeklyMovies(weeks: Int = 12): List<WeeklyEpisodeCount> =
        withContext(Dispatchers.IO) { db.getMoviesPerWeek(weeks) }

    /** Movies watched per month, oldest first, for the last [months] months (default 12). */
    suspend fun getMonthlyMovies(months: Int = 12): List<MonthlyEpisodeCount> =
        withContext(Dispatchers.IO) { db.getMoviesPerMonth(months) }

    /** Average movies watched per week, based on the last [weeks] weeks (default 24). */
    suspend fun getAverageMoviesPerWeek(weeks: Int = 24): Double =
        withContext(Dispatchers.IO) { db.getAverageMoviesPerWeek(weeks) }

    /** Movies still on the plan-to-watch list. */
    suspend fun getRemainingMoviesToWatch(): Int =
        withContext(Dispatchers.IO) { db.getRemainingMoviesToWatch() }

    /** Best-effort, on-device: if [item]'s title/overview aren't already in English, translates
     *  them and persists the result, so this is a one-time cost per item rather than paid again
     *  every time it's opened. Items added via search/import are normally translated already
     *  (TvdbClient does it up front); this exists mainly for items added before that existed, or
     *  where the translation was skipped at add-time (e.g. offline). Returns [item] unchanged,
     *  with no DB write, if it's already English or translation fails for any reason. */
    suspend fun ensureItemTranslated(item: Item): Item = withContext(Dispatchers.IO) {
        val title = AutoTranslator.translateToEnglish(item.title)
        var overview = item.overview
        if (!overview.isNullOrBlank() && !AutoTranslator.isEnglishDescription(overview)) {
            // A human-written English synopsis from TMDB beats machine-translating the original,
            // so try that first; on-device / online translation covers whatever it doesn't have.
            overview = englishOverviewFromTmdb(item.type, item.tvdbId, item.source, title ?: item.title, item.year)
                ?: AutoTranslator.translateDescription(overview)
        }
        if (title == item.title && overview == item.overview) return@withContext item
        val newTitle = title ?: item.title
        db.updateItemTranslation(item.id, newTitle, overview)
        item.copy(title = newTitle, overview = overview)
    }

    /** Episode equivalent of [ensureItemTranslated], run when an episode's detail popup opens. */
    suspend fun ensureEpisodeTranslated(episode: Episode): Episode = withContext(Dispatchers.IO) {
        val (title, overview) = AutoTranslator.translatePair(episode.title, episode.overview)
        if (title == episode.title && overview == episode.overview) return@withContext episode
        db.updateEpisodeTranslation(episode.id, title, overview)
        episode.copy(title = title, overview = overview)
    }

    // ---------- mutations ----------

    suspend fun setItemStatus(id: Long, status: String) = withContext(Dispatchers.IO) {
        db.updateItemStatus(id, status)
    }

    suspend fun deleteItem(id: Long) = withContext(Dispatchers.IO) { db.deleteItem(id) }

    suspend fun setMovieWatched(id: Long, watched: Boolean) = withContext(Dispatchers.IO) {
        db.updateItemStatus(id, if (watched) "completed" else "plan_to_watch")
    }

    /** Returns the item's resulting status (post auto-transition), so callers can patch their
     *  in-memory episode list instead of re-fetching and re-parsing the whole item + all its
     *  episodes from the DB on every single toggle. */
    suspend fun setEpisodeWatched(episodeId: Long, watched: Boolean): String? = withContext(Dispatchers.IO) {
        db.setEpisodeWatched(episodeId, watched)
        val ep = db.getEpisode(episodeId) ?: return@withContext null
        recomputeShowStatus(ep.itemId)
    }

    suspend fun setSeasonWatched(itemId: Long, season: Int, watched: Boolean): String? = withContext(Dispatchers.IO) {
        val ids = db.getEpisodeIdsForSeason(itemId, season)
        db.setEpisodesWatchedBatch(ids, watched)
        recomputeShowStatus(itemId)
    }

    /** Marks an arbitrary set of episodes (e.g. "this episode + every earlier unwatched one")
     *  watched in a single batched write, used by the "mark previous episodes too?" confirmation. */
    suspend fun setEpisodesWatched(itemId: Long, episodeIds: List<Long>): String? = withContext(Dispatchers.IO) {
        db.setEpisodesWatchedBatch(episodeIds, true)
        recomputeShowStatus(itemId)
    }

    /** Pulls the latest episode list + airing status - from TVDB or TMDB depending on
     *  [Item.source]. Mirrors POST /api/items/:id/refresh. */
    suspend fun refreshShow(id: Long): Int = withContext(Dispatchers.IO) {
        val item = db.getItem(id) ?: throw TvdbException("Show not found")
        val details = if (item.source == "tmdb") tmdb.getSeriesExtended(item.tvdbId) else tvdb.getSeriesExtended(item.tvdbId)
        // Never let a refresh *downgrade* text that's already been translated. The fresh fetch
        // can come back blank, or still in the original language (translation needs a model
        // download, which fails offline) - and unconditionally writing that would overwrite the
        // English synopsis saved earlier, every single time a show is opened.
        //
        // The stored text is re-read from the database *now*, not taken from the `item`
        // snapshot at the top: opening a show runs this refresh and the on-open translation at
        // the same time, and the translation often finishes while this is still waiting on the
        // network - judging against the stale snapshot would then overwrite it right back.
        val stored = db.getItem(id)?.overview ?: item.overview
        val storedIsEnglish = !stored.isNullOrBlank() && AutoTranslator.isEnglishDescription(stored)
        var fresh = details.overview
        if (!fresh.isNullOrBlank() && !AutoTranslator.isEnglishDescription(fresh) && !storedIsEnglish) {
            fresh = englishOverviewFromTmdb("show", item.tvdbId, item.source, details.title, details.year) ?: fresh
        }
        val keepStoredOverview = storedIsEnglish && (fresh.isNullOrBlank() || !AutoTranslator.isEnglishDescription(fresh))
        db.updateItemMeta(
            item.id, details.airingStatus, if (keepStoredOverview) stored else fresh, details.year,
            genresCsv = details.genres.joinToString(",").ifBlank { null }
        )
        if (details.posterUrl != null || details.backdropUrl != null) {
            db.updateItemMedia(item.id, null, details.posterUrl, details.backdropUrl, null)
        }
        val existingCount = db.countEpisodes(item.id)
        // Same protection for episode titles/synopses - only does language checks for episodes
        // whose text actually changed, so a normal refresh stays cheap.
        val storedEpisodes = db.getEpisodes(item.id).associateBy { it.season to it.episodeNum }
        val safeEpisodes = details.episodes.map { d ->
            val e = storedEpisodes[d.season to d.episodeNum] ?: return@map d
            var t = d.title
            var o = d.overview
            if (t != null && e.title != null && t != e.title &&
                !AutoTranslator.isEnglish(t) && AutoTranslator.isEnglish(e.title)) t = e.title
            if (o != null && e.overview != null && o != e.overview &&
                !AutoTranslator.isEnglishDescription(o) && AutoTranslator.isEnglishDescription(e.overview)) o = e.overview
            if (t == d.title && o == d.overview) d else d.copy(title = t, overview = o)
        }
        db.upsertEpisodes(item.id, safeEpisodes)
        val seasonBanners = enrichSeasonBannersIfNeeded(details, item.source)
        db.upsertSeasonBanners(item.id, seasonBanners)
        val newCount = (details.episodes.size - existingCount).coerceAtLeast(0)
        recomputeShowStatus(item.id)
        newCount
    }

    // ---------- status auto-transition logic (ported from server.js) ----------

    /**
     * Fully caught up (on everything that's actually aired so far) + finished airing -> completed,
     * same but still airing -> up_to_date, otherwise -> watching. Only touches shows currently in
     * an "actively tracking" status, so dropped shows are never silently moved.
     */
    private fun recomputeShowStatus(itemId: Long): String? {
        val item = db.getItem(itemId) ?: return null
        if (item.type != "show" || item.status !in AUTO_TRANSITIONABLE_STATUSES) return item.status

        val episodes = db.getEpisodesForStatus(itemId)
        val released = episodes.filter { (_, airDate) -> hasAired(airDate) }
        if (released.isEmpty()) return item.status

        val watchedCount = released.count { (watched, _) -> watched }
        val allWatched = watchedCount == released.size

        // A plan_to_watch show should only move once the user has actually tracked an episode -
        // simply opening the detail screen or refreshing episode data must not auto-promote it.
        if (item.status == "plan_to_watch" && watchedCount == 0) return item.status

        val airingStatusLower = item.airingStatus?.lowercase().orEmpty()
        val hasFinishedAiring = airingStatusLower in FINISHED_AIRING_STATUSES
        val isContinuing = airingStatusLower in CONTINUING_AIRING_STATUSES

        val newStatus = when {
            allWatched && hasFinishedAiring -> "completed"
            allWatched && isContinuing -> "up_to_date"
            else -> "watching"
        }

        if (newStatus != item.status) db.updateItemStatus(itemId, newStatus)
        return newStatus
    }

    /** Shows can go stale purely from time passing (an "up_to_date" show has a not-yet-aired
     *  episode that airs) - swept on every library read. This used to call [recomputeShowStatus]
     *  once per up_to_date show, i.e. 2 extra queries per show on *every* library load/navigation.
     *  Now it's a single JOIN query plus at most 2 batched UPDATEs, regardless of library size. */
    private fun recomputeStaleUpToDateShows() {
        val rows = db.getUpToDateShowsData()
        if (rows.isEmpty()) return

        val toWatching = mutableListOf<Long>()
        val toCompleted = mutableListOf<Long>()
        for ((itemId, episodes) in rows.groupBy { it.itemId }) {
            val released = episodes.filter { hasAired(it.airDate) }
            if (released.isEmpty()) continue
            val allWatched = released.all { it.watched }
            if (allWatched) continue // still up to date, nothing to do

            val airingStatusLower = episodes.first().airingStatus?.lowercase().orEmpty()
            val hasFinishedAiring = airingStatusLower in FINISHED_AIRING_STATUSES
            if (hasFinishedAiring) toCompleted.add(itemId) else toWatching.add(itemId)
        }
        db.updateItemsStatusBatch(toWatching, "watching")
        db.updateItemsStatusBatch(toCompleted, "completed")
    }

    // ---------- Next Episode / Backlog bucketing (ported from app.js) ----------

    /** The next episode the user hasn't tracked yet, in air order - only counting episodes that
     *  have actually aired. Used to surface a "next up" card on the Episodes tab. */
    fun nextEpisodeToTrack(item: Item): Episode? =
        item.episodes.firstOrNull { !it.watched && hasAired(it.airDate) }

    /** Watch Next vs Backlog for a "watching" show.
     *
     *  If the show was fully caught up before its newest season started airing
     *  ([Item.forcedWatchBucket], see [AppDatabase.getWatchingShowsBucketData]), it's pulled into
     *  Watch Next for as long as that season is actively releasing, no matter how long it's been
     *  since the user last watched.
     *
     *  That force is one-directional - it only ever pulls a show INTO Watch Next early, it never
     *  pushes one INTO Backlog early. The moment the season finishes airing, the show falls back
     *  to the plain watch-recency check below: Watch Next if tracked within [WATCH_BUCKET_DAYS]
     *  days, Backlog otherwise (Backlog sorts by freshness, so a show whose season just finished
     *  airing unwatched still surfaces at the top once it does land there - see LibraryScreen).
     *
     *  A show that already had unwatched episodes from an *earlier* season is never forced by
     *  this either - a new season airing doesn't pull an already-behind show back into Watch Next;
     *  it just uses the same plain watch-recency check. */
    fun watchBucketOf(item: Item): String {
        item.forcedWatchBucket?.let { return it }
        val reference = item.lastWatchedAt ?: item.addedAt
        return if (daysSince(reference) <= WATCH_BUCKET_DAYS) "next_episode" else "backlog"
    }

    // ---------- TV Time import ----------

    /**
     * Applies a parsed TV Time GDPR export to the local library. This mirrors the web app's
     * `parseGdprZip` (src/import.js) exactly, including its show-status inference heuristic:
     *
     *   all released episodes watched + show has finished airing (Ended/Cancelled) -> completed
     *   all released episodes watched + show still airing (Continuing)             -> up_to_date
     *   any watched episodes + archived in TV Time  -> completed
     *   any watched episodes + not archived         -> watching
     *   no watched episodes + on the "for later" watchlist -> plan_to_watch
     *   no watched episodes + explicitly unfollowed        -> dropped
     *   otherwise                                          -> plan_to_watch
     *
     * "Released" means the episode's TVDB air date is on or before today - an announced-but-
     * unaired future episode never blocks up_to_date/completed. The "all watched" checks run
     * first and win over the archive-flag heuristic, matching the web app, since a fully caught-
     * up show belongs in Completed/Up To Date even if it was never archived in TV Time.
     *
     * Every show/movie is fetched fresh from TVDB (via the same insert path as adding manually),
     * so an import always refreshes metadata and the episode list against the live TVDB API
     * rather than trusting a possibly-stale local cache. Movies have no TVDB id in the export, so
     * they're matched by title (+ release year as a tie-breaker) exactly as the web app does.
     */
    /** Per-show outcome of [importOneShow], collected after all shows finish so the counters in
     *  [importTvTimeGdpr] can be updated from a single thread instead of from N concurrent ones. */
    private data class ShowImportOutcome(
        val added: Boolean,
        val watchedCount: Int,
        val skippedCount: Int,
        val failed: Boolean,
        val warning: String? = null
    )

    /** Matches one TV Time show against TVDB, upserts it + its episodes, and marks the
     *  previously-watched ones - exactly the per-show body the old sequential loop ran, just
     *  extracted so it can be launched concurrently for many shows at once. The two network
     *  round trips inside [TvdbClient.getSeriesExtended] are what actually make an import slow;
     *  everything else here (batched DB writes) is already cheap. */
    private suspend fun importOneShow(show: TvTimeShowImport, forLaterIds: Set<Long>): ShowImportOutcome {
        return try {
            val details = tvdb.getSeriesExtended(show.tvdbId)

            val airingStatusLower = details.airingStatus?.lowercase().orEmpty()
            val hasFinishedAiring = airingStatusLower in FINISHED_AIRING_STATUSES
            val isContinuing = airingStatusLower in CONTINUING_AIRING_STATUSES
            val releasedEpisodes = details.episodes.filter { hasAired(it.airDate) }
            val allEpisodesWatched = releasedEpisodes.isNotEmpty() &&
                releasedEpisodes.all { ep -> ep.tvdbEpisodeId != null && show.watchedEpisodes.containsKey(ep.tvdbEpisodeId) }

            val status = when {
                allEpisodesWatched && hasFinishedAiring -> "completed"
                allEpisodesWatched && isContinuing -> "up_to_date"
                show.watchedEpisodes.isNotEmpty() -> if (show.archived == true) "completed" else "watching"
                forLaterIds.contains(show.tvdbId) -> "plan_to_watch"
                show.followed == false -> "dropped"
                else -> "plan_to_watch"
            }

            val itemId = db.insertOrUpdateItem(
                tvdbId = details.tvdbId, type = "show", title = details.title,
                posterUrl = details.posterUrl, backdropUrl = details.backdropUrl, status = status, runtimeMin = null,
                airingStatus = details.airingStatus, overview = details.overview, year = details.year,
                genresCsv = details.genres.joinToString(",").ifBlank { null }
            )
            // insertOrUpdateItem deliberately preserves status for shows that already exist (so a
            // manual refresh never clobbers a user's choice) - but an import should be
            // authoritative, same as the web app's ON CONFLICT DO UPDATE SET status = ...
            db.updateItemStatus(itemId, status)
            db.upsertEpisodes(itemId, details.episodes)
            db.upsertSeasonBanners(itemId, details.seasonBanners)
            val episodesByTvdbId = db.getEpisodes(itemId).filter { it.tvdbEpisodeId != null }.associateBy { it.tvdbEpisodeId }
            var watchedCount = 0
            var skippedCount = 0
            val watchedEntries = mutableListOf<Pair<Long, String?>>()
            for ((epTvdbId, watchedAt) in show.watchedEpisodes) {
                val match = episodesByTvdbId[epTvdbId]
                if (match != null) {
                    watchedEntries.add(match.id to watchedAt)
                    watchedCount++
                } else {
                    skippedCount++
                }
            }
            db.setEpisodesWatchedAtBatch(watchedEntries)
            ShowImportOutcome(added = true, watchedCount = watchedCount, skippedCount = skippedCount, failed = false)
        } catch (e: Exception) {
            ShowImportOutcome(
                added = false, watchedCount = 0, skippedCount = show.watchedEpisodes.size, failed = true,
                warning = "Show \"${show.title ?: "TVDB #${show.tvdbId}"}\": ${e.message ?: "couldn't be imported"}"
            )
        }
    }

    private data class MovieImportOutcome(val added: Boolean, val warning: String? = null)

    private suspend fun importOneMovie(movie: TvTimeMovieImport): MovieImportOutcome {
        return try {
            val candidates = search(movie.title).filter { it.type == "movie" }
            val match = (movie.year?.let { y -> candidates.firstOrNull { it.year != null && kotlin.math.abs(it.year - y) <= 1 } })
                ?: candidates.firstOrNull()

            if (match == null) {
                return MovieImportOutcome(added = false, warning = "Movie \"${movie.title}\" wasn't found on TVDB or TMDB")
            }

            val details = if (match.source == "tmdb") tmdb.getMovieExtended(match.tvdbId) else tvdb.getMovieExtended(match.tvdbId)
            val movieItemId = db.insertOrUpdateItem(
                tvdbId = details.tvdbId, type = "movie", title = details.title,
                posterUrl = details.posterUrl, backdropUrl = details.backdropUrl, status = movie.status,
                runtimeMin = details.runtimeMin ?: movie.runtimeMin,
                airingStatus = null, overview = details.overview, year = details.year ?: movie.year,
                genresCsv = details.genres.joinToString(",").ifBlank { null }, source = match.source
            )
            db.updateItemStatus(movieItemId, movie.status)
            MovieImportOutcome(added = true)
        } catch (e: Exception) {
            MovieImportOutcome(added = false, warning = "Movie \"${movie.title}\": ${e.message ?: "import failed"}")
        }
    }

    /** Builds a TV-Time-GDPR-shaped .zip (see TvTimeExport.kt) out of every show/movie currently
     *  in the library, so it can be saved to disk and later fed straight back into "Import from
     *  TV Time" - either on this device after a data wipe, or on another install entirely. */
    /** The TV-Time-GDPR export format is inherently TVDB-id-shaped (see TvTimeExport.kt, and
     *  importTvTimeGdpr's matching-by-tvdb-id on the way back in) - a TMDB-sourced item's
     *  [Item.tvdbId] is really a TMDB id, and writing that into a field re-import treats as a
     *  TVDB id would silently corrupt the export. TMDB-sourced items are skipped here rather
     *  than exported incorrectly; they're still fully present in the library, just not part of
     *  this particular round-trippable backup format. */
    suspend fun exportTvTimeGdpr(): Pair<ByteArray, ExportSummary> = withContext(Dispatchers.IO) {
        val items = db.getItems(status = null, type = null).filter { it.source == "tvdb" }
        TvTimeExporter.buildGdprZip(items) { itemId -> db.getEpisodes(itemId) }
    }

    suspend fun importTvTimeGdpr(parsed: TvTimeGdprResult, onProgress: (String) -> Unit): ImportSummary =
        withContext(Dispatchers.IO) {
            var showsAdded = 0
            var episodesMarkedWatched = 0
            var episodesSkipped = 0
            var moviesAdded = 0
            var moviesSkipped = 0
            var showsFailed = 0
            val warnings = mutableListOf<String>()

            // Importing was previously one show at a time, each paying 2+ sequential TVDB round
            // trips - for a library of a couple hundred shows that's minutes of pure network wait
            // with the CPU/DB doing nothing in between. Running IMPORT_CONCURRENCY shows at once
            // keeps the same matching/merge logic per show (see importOneShow) but overlaps their
            // network time, which is what actually dominates import duration.
            val showsDone = AtomicInteger(0)
            val showSemaphore = Semaphore(IMPORT_CONCURRENCY)
            val showOutcomes = coroutineScope {
                val deferreds = parsed.shows.map { show ->
                    async { showSemaphore.withPermit { importOneShow(show, parsed.forLaterIds) } }
                }
                // Progress ticks up as each show *finishes* (order not guaranteed to match the
                // input list under concurrency) - the counter is still monotonic 1..N either way.
                deferreds.forEach { d ->
                    launch {
                        d.await()
                        onProgress("Matching shows (${showsDone.incrementAndGet()}/${parsed.shows.size})…")
                    }
                }
                deferreds.awaitAll()
            }
            for (outcome in showOutcomes) {
                if (outcome.failed) showsFailed++ else showsAdded++
                episodesMarkedWatched += outcome.watchedCount
                episodesSkipped += outcome.skippedCount
                outcome.warning?.let { warnings.add(it) }
            }

            val moviesDone = AtomicInteger(0)
            val movieSemaphore = Semaphore(IMPORT_CONCURRENCY)
            val movieOutcomes = coroutineScope {
                val deferreds = parsed.movies.map { movie ->
                    async { movieSemaphore.withPermit { importOneMovie(movie) } }
                }
                deferreds.forEach { d ->
                    launch {
                        d.await()
                        onProgress("Matching movies (${moviesDone.incrementAndGet()}/${parsed.movies.size})…")
                    }
                }
                deferreds.awaitAll()
            }
            for (outcome in movieOutcomes) {
                if (outcome.added) moviesAdded++ else moviesSkipped++
                outcome.warning?.let { warnings.add(it) }
            }

            ImportSummary(
                showsAdded = showsAdded,
                episodesMarkedWatched = episodesMarkedWatched,
                episodesSkipped = episodesSkipped,
                moviesAdded = moviesAdded,
                moviesSkipped = moviesSkipped,
                filesRead = parsed.filesFound,
                rowsUnrecognized = showsFailed,
                warnings = warnings.take(50)
            )
        }

    fun daysSince(sqliteDateTime: String?): Double {
        val date = parseSqliteUtc(sqliteDateTime) ?: return Double.MAX_VALUE
        return (System.currentTimeMillis() - date.time) / 86_400_000.0
    }

    private fun parseSqliteUtc(value: String?): java.util.Date? {
        if (value.isNullOrBlank()) return null
        return try {
            sqliteUtcFormat.get()!!.parse(value)
        } catch (e: Exception) {
            null
        }
    }
}

// buildSections() on the library screen calls daysSince() for every visible item on every
// recomposition - a fresh SimpleDateFormat per call adds up. Cached per-thread since the class
// isn't thread-safe to share directly.
private val sqliteUtcFormat = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
}

/** Whether an episode has actually aired yet, relative to local calendar time. Ported from dates.js.
 *  A missing/blank air date means TBA - not yet scheduled - so it must NOT be treated as aired,
 *  or a TBA episode on an up_to_date show would look like an unwatched "released" episode and
 *  incorrectly bump the show out of Up To Date (see recomputeShowStatus / recomputeStaleUpToDateShows
 *  below, both of which filter on this). It only counts as aired once TVDB gives it a real date
 *  that's on or before today. */
fun hasAired(airDate: String?): Boolean {
    if (airDate.isNullOrBlank()) return false
    return airDate <= todayDateString()
}

/** "yyyy-MM-dd" for the device's local calendar day - the single definition of "today" shared by
 *  [hasAired] and the season/backlog bucket query in AppDatabase, so a season is never considered
 *  "still airing" by one definition of today and "aired" by another. */
fun todayDateString(): String {
    val cal = Calendar.getInstance()
    return String.format(
        Locale.US, "%04d-%02d-%02d",
        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)
    )
}

/** Outcome of [Repository.translateLibraryToEnglish]. [stillNotEnglish] counts items whose
 *  description is *still* not English afterwards - no TMDB English text, no on-device model, and
 *  the online fallback unavailable (offline or out of its daily allowance). */
data class LibraryTranslationResult(val changed: Int, val stillNotEnglish: Int)
