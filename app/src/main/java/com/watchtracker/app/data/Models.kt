package com.watchtracker.app.data

/** Mirrors a row in the web app's `items` table. */
data class Item(
    val id: Long,
    val tvdbId: Long,
    val type: String, // "show" | "movie"
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String? = null,
    val status: String, // watching | plan_to_watch | completed | dropped | up_to_date
    val runtimeMin: Int?,
    val airingStatus: String?,
    val overview: String?,
    val year: Int?,
    val addedAt: String,
    val lastWatchedAt: String? = null, // computed, only populated by getLibrary()
    // Both computed, only populated by getLibrary() for "watching" shows - see
    // Repository.watchBucketOf() and LibraryScreen's Backlog sort.
    val forcedWatchBucket: String? = null, // "next_episode" | "backlog" | null - only set when the show was caught up before its newest season; see AppDatabase.getWatchingShowsBucketData
    val latestUnwatchedAirDate: String? = null, // air date of the most recent released-but-unwatched episode, across all seasons
    val episodes: List<Episode> = emptyList(),
    val watchedEpisodes: Int = 0, // computed, populated by getItems()
    val totalEpisodes: Int = 0, // computed, populated by getItems()
    val genres: List<String> = emptyList(), // from TVDB/TMDB, e.g. ["Drama", "Science Fiction"] - powers "similar shows"
    val source: String = "tvdb", // "tvdb" | "tmdb" - which API this item's id/data came from, see Repository.kt
    val seasonBanners: Map<Int, SeasonBanner> = emptyMap(), // populated by getItem() for shows
    val activeSeasonPosterUrl: String? = null // populated by getLibrary() for shows: poster of the currently tracked season
)

/** Per-season hero artwork for multi-season shows (from TVDB season artworks/images or TMDB
 *  season posters). [backdropUrl] is a landscape/widescreen season backdrop rendered
 *  edge-to-edge; [posterUrl] is a vertical season poster rendered with an ambient crop behind
 *  a fitted foreground when no landscape season backdrop is available. */
data class SeasonBanner(
    val season: Int,
    val backdropUrl: String? = null,
    val posterUrl: String? = null
) {
    val hasArtwork: Boolean get() = !backdropUrl.isNullOrBlank() || !posterUrl.isNullOrBlank()
}

/** Mirrors a row in the web app's `episodes` table. */
data class Episode(
    val id: Long,
    val itemId: Long,
    val tvdbEpisodeId: Long?,
    val season: Int,
    val episodeNum: Int,
    val title: String?,
    val runtimeMin: Int?,
    val watched: Boolean,
    val watchedAt: String?,
    val airDate: String?,
    val imageUrl: String? = null,
    val overview: String? = null
)

/** A single search hit, before it's been added to the local library. [source] says which API
 *  ([tvdbId] is that source's own id, not necessarily a real TVDB id - see [source]) it came
 *  from: "tvdb" (the primary source) or "tmdb" (the fallback used when TVDB has nothing - see
 *  Repository.search() and friends). */
data class SearchResult(
    val tvdbId: Long,
    val type: String, // "show" | "movie"
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val backdropUrl: String? = null,
    val source: String = "tvdb", // "tvdb" | "tmdb"
    val rating: Double? = null
)

data class Stats(
    val moviesWatched: Int,
    val showsCompleted: Int,
    val episodesWatched: Int,
    val tvMinutes: Int,
    val movieMinutes: Int
)

/** Episode watch count for one calendar week (Mon-Sun, UTC). [weekStart] is that Monday as
 *  "yyyy-MM-dd", used both as a stable key and for chart labeling. */
data class WeeklyEpisodeCount(
    val weekStart: String,
    val count: Int
)

/** Episode watch count for one calendar month (UTC). [monthStart] is the first of that month
 *  as "yyyy-MM-dd", used both as a stable key and for chart labeling. */
data class MonthlyEpisodeCount(
    val monthStart: String,
    val count: Int
)

/** Result of a TV Time import, shown on the summary screen. */
data class ImportSummary(
    val showsAdded: Int,
    val episodesMarkedWatched: Int,
    val episodesSkipped: Int,
    val moviesAdded: Int,
    val moviesSkipped: Int,
    val filesRead: Int,
    val rowsUnrecognized: Int,
    val warnings: List<String>
)

val STATUSES_BY_TYPE = mapOf(
    "show" to listOf("watching", "up_to_date", "plan_to_watch", "completed", "dropped"),
    "movie" to listOf("plan_to_watch", "completed", "dropped")
)

val STATUS_LABELS = mapOf(
    "watching" to "Watching",
    "up_to_date" to "Up To Date",
    "plan_to_watch" to "Plan to Watch",
    "completed" to "Completed",
    "dropped" to "Dropped"
)

/** A single streaming service a show/movie is available on, for a given country - from TMDB's
 *  watch-providers data (see TmdbClient.getWatchProviders / Repository.getWatchProviders), shown
 *  as an "Available on" row on the item detail screen's About tab. TMDB-only - there's no TVDB
 *  equivalent for this, so it always requires a TMDB key to be configured. */
data class WatchProvider(
    val id: Int = 0,
    val name: String,
    val logoUrl: String?,
    val category: String = "Stream"
)

data class WatchProvidersResult(
    val providers: List<WatchProvider> = emptyList(),
    val justWatchUrl: String? = null,
    val error: String? = null
)
