package com.watchtracker.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

open class TmdbException(message: String) : Exception(message)
class TmdbAuthException(message: String) : TmdbException(message)

/**
 * Talks directly to TMDB (api.themoviedb.org/3) - the fallback data source used wherever TVDB
 * (see TvdbClient.kt) doesn't have something: search results, similar/trending suggestions, and
 * adding a show/movie that TVDB itself doesn't have. v3 auth (a plain `api_key` query param) is
 * used rather than v4's bearer-token auth, since that's what a casual "get a free key" sign-up
 * at themoviedb.org actually hands out. The key lives on-device (see Prefs.kt), same as TVDB's.
 * Every public function here follows TvdbClient's best-effort contract: a missing/invalid key or
 * any request failure yields an empty list / null rather than throwing, since TMDB is always a
 * *fallback* in this app, never the only path - see Repository.kt for where each TVDB-first,
 * TMDB-fallback pairing happens.
 */
class TmdbClient(private val apiKeyProvider: () -> String?) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** True as soon as a key is configured - lets Repository skip the TMDB fallback path
     *  entirely (rather than making a request that will just fail) when the user hasn't set one
     *  up. TMDB is optional; the app works TVDB-only if this is never set. */
    fun hasApiKey(): Boolean = !apiKeyProvider().isNullOrBlank()

    private suspend fun get(path: String, params: String = "", includeLanguage: Boolean = true): JSONObject = withContext(Dispatchers.IO) {
        val rawKey = apiKeyProvider()?.trim()?.takeIf { it.isNotBlank() }
            ?: throw TmdbAuthException("No TMDB API key set.")
        val cleanKey = if (rawKey.startsWith("Bearer ", ignoreCase = true)) {
            rawKey.substring(7).trim()
        } else {
            rawKey
        }
        if (cleanKey.isBlank()) throw TmdbAuthException("No TMDB API key set.")

        val isBearerToken = cleanKey.startsWith("eyJ") || (cleanKey.count { it == '.' } == 2 && cleanKey.length > 60)

        val queryParts = mutableListOf<String>()
        if (!isBearerToken) {
            queryParts.add("api_key=${java.net.URLEncoder.encode(cleanKey, "UTF-8")}")
        }
        val extraParams = params.trimStart('&', '?')
        if (includeLanguage && !extraParams.contains("language=")) {
            queryParts.add("language=en-US")
        }
        if (extraParams.isNotBlank()) {
            queryParts.add(extraParams)
        }

        val url = if (queryParts.isEmpty()) {
            "$BASE$path"
        } else {
            val sep = if (path.contains("?")) "&" else "?"
            "$BASE$path$sep${queryParts.joinToString("&")}"
        }

        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        if (isBearerToken) {
            builder.header("Authorization", "Bearer $cleanKey")
        }

        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code == 401) {
                throw TmdbAuthException("Invalid TMDB API key or Read Access Token (401)")
            }
            if (!resp.isSuccessful) throw TmdbException("TMDB request failed ($path): ${resp.code} $text")
            try {
                JSONObject(text)
            } catch (e: Exception) {
                throw TmdbException("Invalid TMDB response ($path): ${e.message}")
            }
        }
    }

    private fun posterUrl(path: String?): String? =
        path?.takeIf { it.isNotBlank() && it != "null" }?.let { "$IMAGE_BASE$it" }

    private fun backdropUrl(path: String?): String? =
        path?.takeIf { it.isNotBlank() && it != "null" }?.let { "$BACKDROP_BASE$it" }

    private fun seasonPosterUrl(path: String?): String? = backdropUrl(path)

    // ---- search (Repository.search()'s TMDB fallback when TVDB has nothing) ----

    suspend fun search(query: String): List<SearchResult> = try {
        val data = get("/search/multi", "&query=${java.net.URLEncoder.encode(query, "UTF-8")}&include_adult=false")
        val arr = data.optJSONArray("results") ?: org.json.JSONArray()
        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val mediaType = r.optString("media_type")
            if (mediaType != "movie" && mediaType != "tv") continue
            val id = r.optLong("id", -1L).takeIf { it > 0 } ?: continue
            val title = (if (mediaType == "tv") r.optString("name") else r.optString("title"))
                .takeIf { it.isNotBlank() } ?: continue
            val dateField = if (mediaType == "tv") "first_air_date" else "release_date"
            results.add(
                SearchResult(
                    tvdbId = id,
                    type = if (mediaType == "tv") "show" else "movie",
                    title = title,
                    year = r.optString(dateField).take(4).toIntOrNull(),
                    posterUrl = posterUrl(r.optString("poster_path")),
                    backdropUrl = backdropUrl(r.optString("backdrop_path")),
                    source = "tmdb"
                )
            )
        }
        results.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    suspend fun searchTv(query: String, year: Int? = null): List<SearchResult> = try {
        val yearParam = if (year != null) "&first_air_date_year=$year" else ""
        val data = get(
            "/search/tv",
            "query=${java.net.URLEncoder.encode(query, "UTF-8")}&include_adult=false$yearParam"
        )
        val arr = data.optJSONArray("results") ?: org.json.JSONArray()
        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.optLong("id", -1L).takeIf { it > 0 } ?: continue
            val title = r.optString("name").takeIf { it.isNotBlank() } ?: continue
            results.add(
                SearchResult(
                    tvdbId = id,
                    type = "show",
                    title = title,
                    year = r.optString("first_air_date").take(4).toIntOrNull(),
                    posterUrl = posterUrl(r.optString("poster_path")),
                    backdropUrl = backdropUrl(r.optString("backdrop_path")),
                    source = "tmdb"
                )
            )
        }
        results.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: TmdbAuthException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    suspend fun searchMovie(query: String, year: Int? = null): List<SearchResult> = try {
        val yearParam = if (year != null) "&year=$year" else ""
        val data = get(
            "/search/movie",
            "query=${java.net.URLEncoder.encode(query, "UTF-8")}&include_adult=false$yearParam"
        )
        val arr = data.optJSONArray("results") ?: org.json.JSONArray()
        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.optLong("id", -1L).takeIf { it > 0 } ?: continue
            val title = r.optString("title").takeIf { it.isNotBlank() } ?: continue
            results.add(
                SearchResult(
                    tvdbId = id,
                    type = "movie",
                    title = title,
                    year = r.optString("release_date").take(4).toIntOrNull(),
                    posterUrl = posterUrl(r.optString("poster_path")),
                    backdropUrl = backdropUrl(r.optString("backdrop_path")),
                    source = "tmdb"
                )
            )
        }
        results.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: TmdbAuthException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    private fun parseTmdbResultList(data: JSONObject, type: String): List<SearchResult> {
        val arr = data.optJSONArray("results") ?: org.json.JSONArray()
        val isShow = type == "show"
        val titleKey = if (isShow) "name" else "title"
        val dateKey = if (isShow) "first_air_date" else "release_date"
        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.optLong("id", -1L).takeIf { it > 0 } ?: continue
            val title = r.optString(titleKey).takeIf { it.isNotBlank() } ?: continue
            val rawRating = r.optDouble("vote_average", 0.0)
            val rating = rawRating.takeIf { !it.isNaN() && it > 0.0 }
            results.add(
                SearchResult(
                    tvdbId = id,
                    type = type,
                    title = title,
                    year = r.optString(dateKey).take(4).toIntOrNull(),
                    posterUrl = posterUrl(r.optString("poster_path")),
                    backdropUrl = backdropUrl(r.optString("backdrop_path")),
                    source = "tmdb",
                    rating = rating
                )
            )
        }
        return results.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    }

    suspend fun getTrending(type: String, page: Int = 1): List<SearchResult> {
        if (page < 1 || page > 500) return emptyList()
        val media = if (type == "movie") "movie" else "tv"
        val data = get("/trending/$media/week", "page=$page")
        return parseTmdbResultList(data, type)
    }

    suspend fun getTopRated(type: String, year: Int? = null, page: Int = 1): List<SearchResult> {
        if (page < 1 || page > 500) return emptyList()
        val media = if (type == "movie") "movie" else "tv"
        if (year == null) {
            val data = get("/$media/top_rated", "page=$page")
            return parseTmdbResultList(data, type)
        }

        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val yearParam = if (type == "movie") "primary_release_year=$year" else "first_air_date_year=$year"
        val primaryVotes = if (year >= currentYear) {
            if (type == "movie") 50 else 20
        } else {
            if (type == "movie") 200 else 100
        }

        val data = get(
            "/discover/$media",
            "sort_by=vote_average.desc&include_adult=false&$yearParam&vote_count.gte=$primaryVotes&page=$page"
        )
        val primaryResults = parseTmdbResultList(data, type)
        if ((page == 1 && primaryResults.size < 6) || (page > 1 && primaryResults.isEmpty())) {
            val fallbackVotes = if (year >= currentYear) 5 else 20
            val fallbackData = get(
                "/discover/$media",
                "sort_by=vote_average.desc&include_adult=false&$yearParam&vote_count.gte=$fallbackVotes&page=$page"
            )
            val fallbackResults = parseTmdbResultList(fallbackData, type)
            if (fallbackResults.size > primaryResults.size) return fallbackResults
        }
        return primaryResults
    }

    // ---- full details (Repository.addItem()'s TMDB path) ----

    /** TMDB returns a *blank* overview (not the original-language one) when asked for English
     *  and no English synopsis exists - very common for anime. If that's the case and the show
     *  isn't originally English, ask again in its original language so there's something to
     *  hand to [AutoTranslator] instead of ending up with no description at all. */
    private suspend fun originalLanguageOverview(mediaPath: String, details: JSONObject): String? {
        val lang = details.optString("original_language").takeIf { it.isNotBlank() && it != "en" } ?: return null
        return try {
            get(mediaPath, "&language=$lang").optString("overview").takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    /** Full show details + episode list - the TMDB counterpart of TvdbClient.getSeriesExtended.
     *  Season/episode data needs one extra request per season (TMDB doesn't offer a single
     *  "all episodes" endpoint the way TVDB does), so this costs 1 + numberOfSeasons requests
     *  total - still just a one-time cost at add/refresh time, same as TVDB's approach. */
    suspend fun getSeriesExtended(tmdbId: Long): SeriesDetails {
        val series = get("/tv/$tmdbId")
        val year = series.optString("first_air_date").take(4).toIntOrNull()
        // TMDB sources never went through [AutoTranslator] at all, so a show with only a
        // Japanese title/synopsis on TMDB would be saved untranslated.
        val rawOverview = series.optString("overview").takeIf { it.isNotBlank() }
            ?: originalLanguageOverview("/tv/$tmdbId", series)
        val (seriesTitle, seriesOverview) = AutoTranslator.translatePair(series.optString("name"), rawOverview)
        val genres = mutableListOf<String>()
        series.optJSONArray("genres")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { genres.add(it) }
            }
        }

        val episodes = mutableListOf<EpisodeDraft>()
        val seasonBanners = mutableListOf<SeasonBanner>()
        val seasons = series.optJSONArray("seasons") ?: org.json.JSONArray()
        for (i in 0 until seasons.length()) {
            val seasonObj = seasons.optJSONObject(i) ?: continue
            val seasonNum = seasonObj.optInt("season_number", -1)
            if (seasonNum <= 0) continue // skip specials (season 0)
            val listPosterPath = seasonObj.optString("poster_path").takeIf { it.isNotBlank() && it != "null" }
            try {
                val seasonData = get("/tv/$tmdbId/season/$seasonNum")
                val detailPosterPath = seasonData.optString("poster_path").takeIf { it.isNotBlank() && it != "null" }
                seasonPosterUrl(detailPosterPath ?: listPosterPath)?.let {
                    seasonBanners.add(SeasonBanner(season = seasonNum, backdropUrl = null, posterUrl = it))
                }
                val eps = seasonData.optJSONArray("episodes") ?: continue
                for (j in 0 until eps.length()) {
                    val e = eps.optJSONObject(j) ?: continue
                    episodes.add(
                        EpisodeDraft(
                            tvdbEpisodeId = null, // TMDB-sourced episodes have no TVDB episode id
                            season = seasonNum,
                            episodeNum = e.optInt("episode_number"),
                            title = e.optString("name").takeIf { it.isNotBlank() && it != "null" },
                            runtimeMin = e.optInt("runtime", -1).takeIf { it > 0 },
                            airDate = e.optString("air_date").takeIf { it.isNotBlank() && it != "null" },
                            imageUrl = posterUrl(e.optString("still_path")),
                            overview = e.optString("overview").takeIf { it.isNotBlank() && it != "null" }
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                seasonPosterUrl(listPosterPath)?.let {
                    seasonBanners.add(SeasonBanner(season = seasonNum, backdropUrl = null, posterUrl = it))
                }
                // one bad season shouldn't sink the whole add - just skip it, matching this
                // client's overall best-effort contract
            }
        }

        return SeriesDetails(
            tvdbId = series.optLong("id"),
            title = seriesTitle ?: series.optString("name"),
            posterUrl = posterUrl(series.optString("poster_path")),
            backdropUrl = backdropUrl(series.optString("backdrop_path")),
            airingStatus = series.optString("status").takeIf { it.isNotBlank() },
            overview = seriesOverview?.takeIf { it.isNotBlank() },
            year = year,
            episodes = episodes,
            genres = genres,
            seasonBanners = seasonBanners
        )
    }

    /** Full movie details - the TMDB counterpart of TvdbClient.getMovieExtended. */
    suspend fun getMovieExtended(tmdbId: Long): MovieDetails {
        val movie = get("/movie/$tmdbId")
        val rawOverview = movie.optString("overview").takeIf { it.isNotBlank() }
            ?: originalLanguageOverview("/movie/$tmdbId", movie)
        val (movieTitle, movieOverview) = AutoTranslator.translatePair(movie.optString("title"), rawOverview)
        val genres = mutableListOf<String>()
        movie.optJSONArray("genres")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { genres.add(it) }
            }
        }
        return MovieDetails(
            tvdbId = movie.optLong("id"),
            title = movieTitle ?: movie.optString("title"),
            posterUrl = posterUrl(movie.optString("poster_path")),
            backdropUrl = backdropUrl(movie.optString("backdrop_path")),
            runtimeMin = movie.optInt("runtime", -1).takeIf { it > 0 },
            overview = movieOverview?.takeIf { it.isNotBlank() },
            year = movie.optString("release_date").take(4).toIntOrNull(),
            genres = genres
        )
    }

    // ---- OTT/streaming availability ("Available on" section on an item's detail screen) ----

    /** Resolves a TVDB show id to its TMDB id via TMDB's cross-reference endpoint, so
     *  TVDB-sourced shows (the common case - see Item.source) can still look up TMDB-only data
     *  like watch providers without the user having searched via TMDB. TV-only: TMDB's /find
     *  endpoint doesn't cross-reference TVDB ids for movies (TVDB isn't a recognized external id
     *  source for movies there), so movie lookups fall back to a title/year search instead - see
     *  Repository.getWatchProviders. */
    suspend fun findTvByTvdbId(tvdbId: Long): Long? = try {
        val data = get("/find/$tvdbId", "external_source=tvdb_id")
        val results = data.optJSONArray("tv_results")
        if (results != null && results.length() > 0) results.optJSONObject(0)?.optLong("id", -1L)?.takeIf { it > 0 } else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: TmdbAuthException) {
        throw e
    } catch (e: Exception) {
        null
    }

    suspend fun findMovieByTvdbId(tvdbId: Long): Long? = try {
        val data = get("/find/$tvdbId", "external_source=tvdb_id")
        val results = data.optJSONArray("movie_results")
        if (results != null && results.length() > 0) results.optJSONObject(0)?.optLong("id", -1L)?.takeIf { it > 0 } else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: TmdbAuthException) {
        throw e
    } catch (e: Exception) {
        null
    }

    suspend fun findByImdbId(imdbId: String, type: String): Long? = try {
        val data = get("/find/${java.net.URLEncoder.encode(imdbId, "UTF-8")}", "external_source=imdb_id")
        val key = if (type == "movie") "movie_results" else "tv_results"
        val results = data.optJSONArray(key)
        if (results != null && results.length() > 0) results.optJSONObject(0)?.optLong("id", -1L)?.takeIf { it > 0 } else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: TmdbAuthException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** TMDB's English synopsis for [tmdbId], or null if it has none. Human-written, so it beats
     *  machine-translating the original-language one - this is what Repository tries first for
     *  any item whose own synopsis isn't English (and the only option for languages ML Kit has no
     *  model for). */
    suspend fun getEnglishOverview(tmdbId: Long, type: String): String? = try {
        val mediaType = if (type == "movie") "movie" else "tv"
        get("/$mediaType/$tmdbId").optString("overview").takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    /** Returns season_number -> high-res season poster URL for a TMDB TV series. Used as a
     *  per-season hero fallback when TVDB lacks season artwork for one or more seasons. */
    suspend fun getSeasonPosters(tmdbId: Long): Map<Int, String> {
        return try {
            val series = get("/tv/$tmdbId")
            val seasons = series.optJSONArray("seasons") ?: return emptyMap()
            val map = LinkedHashMap<Int, String>()
            for (i in 0 until seasons.length()) {
                val s = seasons.optJSONObject(i) ?: continue
                val seasonNum = s.optInt("season_number", -1)
                if (seasonNum <= 0) continue
                val url = seasonPosterUrl(s.optString("poster_path")) ?: continue
                map[seasonNum] = url
            }
            map
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /** Streaming/OTT availability for [countryCode] (India by default, per Repository's use of
     *  this), from TMDB's watch-providers data (itself sourced from JustWatch).
     *  Prioritizes flatrate ("Stream"), then free/ads ("Free"), then rent ("Rent"), then buy ("Buy"),
     *  normalizes/deduplicates "with Ads" variants, and sorts in Indian OTT priority order matching the PWA. */
    suspend fun getWatchProviders(tmdbId: Long, type: String, countryCode: String = "IN"): WatchProvidersResult {
        val mediaType = if (type == "movie") "movie" else "tv"
        val data = get("/$mediaType/$tmdbId/watch/providers", includeLanguage = false)
        val country = data.optJSONObject("results")?.optJSONObject(countryCode)
            ?: return WatchProvidersResult()
        val link = country.optString("link").takeIf { it.isNotBlank() }
        val seen = mutableSetOf<String>()
        val providers = mutableListOf<WatchProvider>()
        val categories = listOf(
            "flatrate" to "Stream",
            "free" to "Free",
            "ads" to "Free",
            "rent" to "Rent",
            "buy" to "Buy"
        )
        for ((catKey, label) in categories) {
            val arr = country.optJSONArray(catKey) ?: continue
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val name = p.optString("provider_name").takeIf { it.isNotBlank() } ?: continue
                if (!seen.add(name)) continue
                val id = p.optInt("provider_id", 0)
                val logoUrl = p.optString("logo_path")
                    .takeIf { it.isNotBlank() && it != "null" }
                    ?.let { "$PROVIDER_IMAGE_BASE$it" }
                providers.add(
                    WatchProvider(
                        id = id,
                        name = name,
                        logoUrl = logoUrl,
                        category = label
                    )
                )
            }
        }
        return WatchProvidersResult(normalizeAndSortProviders(providers), link)
    }

    companion object {
        private const val BASE = "https://api.themoviedb.org/3"
        private const val IMAGE_BASE = "https://image.tmdb.org/t/p/w500"
        private const val PROVIDER_IMAGE_BASE = "https://image.tmdb.org/t/p/w154"
        private const val BACKDROP_BASE = "https://image.tmdb.org/t/p/w780"

        private val WITH_ADS_REGEX = Regex("""with\s+ads""", RegexOption.IGNORE_CASE)
        private val TRAILING_WITH_ADS_REGEX = Regex("""\s+with\s+ads\b""", RegexOption.IGNORE_CASE)
        private val PRIME_VIDEO_REGEX = Regex("""amazon\s*prime|prime\s*video""", RegexOption.IGNORE_CASE)

        fun getProviderPriority(p: WatchProvider): Int {
            val id = p.id
            val name = p.name.trim().lowercase()

            if (id == 8 || name == "netflix") return 1
            if (id == 119 || id == 2100 || name == "amazon prime video" || name == "amazon prime") return 2
            if (id == 2336 || id == 122 || id == 220 || name.contains("jiohotstar") || name.contains("hotstar") || name == "jiocinema") return 3
            if (id == 192 || name == "youtube" || name == "youtube premium") return 4
            if (id == 283 || name == "crunchyroll") return 5
            if (id == 237 || name.contains("sony liv") || name.contains("sonyliv")) return 6
            if (id == 232 || name.contains("zee5")) return 7
            if (id == 350 || name == "apple tv+" || name == "apple tv plus") return 8
            if (name.contains("lionsgate")) return 9
            if (id == 1968 || name.contains("crunchyroll")) return 10
            if (p.category == "Stream" || p.category == "Free") return 11
            if (p.category == "Rent") return 12
            if (p.category == "Buy") return 13
            return 14
        }

        fun normalizeAndSortProviders(providers: List<WatchProvider>): List<WatchProvider> {
            if (providers.isEmpty()) return emptyList()

            val hasNonAdsAmazonPrime = providers.any { p ->
                p.id == 119 || (PRIME_VIDEO_REGEX.containsMatchIn(p.name) && !WITH_ADS_REGEX.containsMatchIn(p.name))
            }

            val nonAdsBaseNames = providers
                .filter { p -> p.name.isNotBlank() && !WITH_ADS_REGEX.containsMatchIn(p.name) }
                .map { it.name.trim().lowercase() }
                .toSet()

            val seenNames = mutableSetOf<String>()
            val filtered = mutableListOf<IndexedValue<WatchProvider>>()

            for ((index, p) in providers.withIndex()) {
                if (p.name.isBlank()) continue
                val normName = p.name.trim().lowercase()

                if (p.id == 2100 || WITH_ADS_REGEX.containsMatchIn(p.name)) {
                    val baseName = normName.replace(TRAILING_WITH_ADS_REGEX, "").trim()
                    if ((hasNonAdsAmazonPrime && (p.id == 2100 || PRIME_VIDEO_REGEX.containsMatchIn(p.name))) ||
                        baseName in nonAdsBaseNames
                    ) {
                        continue
                    }
                }

                if (!seenNames.add(normName)) continue
                filtered.add(IndexedValue(index, p))
            }

            return filtered
                .sortedWith(compareBy<IndexedValue<WatchProvider>> { getProviderPriority(it.value) }.thenBy { it.index })
                .map { it.value }
        }
    }
}
