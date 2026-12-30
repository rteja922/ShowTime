package com.watchtracker.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class TvdbException(message: String) : Exception(message)

/**
 * Talks directly to TVDB (api4.thetvdb.com) - a straight port of the web app's tvdb.js.
 * No server in between; the API key lives on-device (see Prefs.kt) exactly like it lived
 * in .env on the server before.
 */
class TvdbClient(private val apiKeyProvider: () -> String?) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private var cachedToken: String? = null
    private var cachedApiKey: String? = null
    private var cachedTokenExpiry: Long = 0
    // Guards the token fetch/cache above. Without this, importTvTimeGdpr's concurrent shows would
    // each see a cold cache at the same time and fire off their own simultaneous /login call.
    private val tokenLock = Mutex()

    private suspend fun getToken(): String = withContext(Dispatchers.IO) {
        tokenLock.withLock {
            val apiKey = apiKeyProvider()
                ?: throw TvdbException("No TVDB API key set. Get a free key at thetvdb.com/api-information and add it in Settings.")

            val existing = cachedToken
            if (existing != null && apiKey == cachedApiKey && System.currentTimeMillis() < cachedTokenExpiry) {
                return@withLock existing
            }

            val body = JSONObject().put("apikey", apiKey).toString()
                .toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$BASE/login")
                .post(body)
                .build()

            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw TvdbException("TVDB login failed (${resp.code}): $text")
                val token = try {
                    JSONObject(text).optJSONObject("data")?.optString("token")
                        ?.takeIf { it.isNotBlank() }
                        ?: throw TvdbException("TVDB login response missing token")
                } catch (e: TvdbException) {
                    throw e
                } catch (e: Exception) {
                    throw TvdbException("Invalid TVDB login response: ${e.message}")
                }
                cachedToken = token
                cachedApiKey = apiKey
                cachedTokenExpiry = System.currentTimeMillis() + 25L * 24 * 60 * 60 * 1000
                token
            }
        }
    }

    private suspend fun invalidateToken(staleToken: String) {
        tokenLock.withLock {
            if (cachedToken == staleToken) {
                cachedToken = null
                cachedTokenExpiry = 0L
            }
        }
    }

    private suspend fun getRaw(path: String): JSONObject = withContext(Dispatchers.IO) {
        val token = getToken()
        val request = Request.Builder()
            .url("$BASE$path")
            .header("Authorization", "Bearer $token")
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code == 401) {
                invalidateToken(token)
                val freshToken = getToken()
                val retryRequest = Request.Builder()
                    .url("$BASE$path")
                    .header("Authorization", "Bearer $freshToken")
                    .build()
                return@withContext client.newCall(retryRequest).execute().use { retryResp ->
                    val retryText = retryResp.body?.string().orEmpty()
                    if (!retryResp.isSuccessful) throw TvdbException("TVDB request failed ($path): ${retryResp.code} $retryText")
                    parseJsonObject(path, retryText)
                }
            }
            if (!resp.isSuccessful) throw TvdbException("TVDB request failed ($path): ${resp.code} $text")
            parseJsonObject(path, text)
        }
    }

    private suspend fun get(path: String): Any {
        val json = getRaw(path)
        return json.opt("data")
            ?: throw TvdbException("TVDB response missing data ($path)")
    }

    private fun parseJsonObject(path: String, text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: Exception) {
        throw TvdbException("Invalid TVDB response ($path): ${e.message}")
    }

    suspend fun search(query: String): List<SearchResult> {
        val data = get("/search?query=${java.net.URLEncoder.encode(query, "UTF-8")}&limit=20")
        val arr = data as? org.json.JSONArray ?: return emptyList()
        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val rawType = r.optString("type")
            if (rawType != "series" && rawType != "movie") continue
            val tvdbIdStr = r.optString("tvdb_id").filter { it.isDigit() }
            val tvdbId = tvdbIdStr.toLongOrNull() ?: continue
            // Prefer TVDB's own curated English translation of the title when the primary name
            // isn't already English; only reach for on-device ML translation if TVDB doesn't
            // have one, since that's an extra model call per result.
            val rawTitle = r.optString("name").ifBlank { r.optString("slug") }
            val curatedEnglish = r.optJSONObject("translations")?.optString("eng")?.takeIf { it.isNotBlank() }
            val title = curatedEnglish
                ?: (if (AutoTranslator.isEnglish(rawTitle)) rawTitle else AutoTranslator.translateToEnglish(rawTitle, allowOnline = false) ?: rawTitle)
            val imgUrl = r.optString("image_url").takeIf { it.isNotBlank() }
            results.add(
                SearchResult(
                    tvdbId = tvdbId,
                    type = if (rawType == "series") "show" else "movie",
                    title = title,
                    year = r.optString("year").toIntOrNull(),
                    posterUrl = imgUrl,
                    backdropUrl = imgUrl
                )
            )
        }
        return results.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    }

    /** Resolves a foreign id (TMDB, IMDB, etc.) to TVDB entries via TVDB's own /search/remoteid
     *  endpoint, so a TMDB or IMDB id from an import file gets turned into a *verified* TVDB id
     *  instead of ever being treated as one directly (those id spaces are unrelated and numbers
     *  can collide). TVDB's remoteid endpoint is known to sometimes include unrelated extra
     *  entries alongside the real match (see thetvdb/v4-api#317), so callers should still sanity
     *  check the returned title/year against what they already know before trusting a hit. */
    suspend fun searchByRemoteId(remoteId: String, type: String): List<SearchResult> {
        val data = get("/search/remoteid/${java.net.URLEncoder.encode(remoteId, "UTF-8")}")
        val arr = data as? org.json.JSONArray ?: return emptyList()
        val wantedKey = if (type == "show") "series" else "movie"
        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val entry = arr.optJSONObject(i) ?: continue
            val record = entry.optJSONObject(wantedKey) ?: continue
            val tvdbId = record.optLong("id", -1L).takeIf { it > 0 } ?: continue
            val title = record.optString("name").ifBlank { record.optString("slug") }
            if (title.isBlank()) continue
            val yearField = record.optString("year")
            val firstAired = record.optString(if (type == "show") "firstAired" else "releaseDate")
            val imgUrl = record.optString("image").takeIf { it.isNotBlank() }
            results.add(
                SearchResult(
                    tvdbId = tvdbId,
                    type = type,
                    title = title,
                    year = yearField.toIntOrNull() ?: firstAired.take(4).toIntOrNull(),
                    posterUrl = imgUrl,
                    backdropUrl = imgUrl
                )
            )
        }
        return results
    }

    /** Official English name/overview from TVDB's own translations record, if it has one -
     *  human-curated (community-submitted), so this is always preferred over ML translation
     *  when available. Returns null (not an exception) if TVDB has no English translation for
     *  this entry - that's a normal, common case, not an error. */
    private suspend fun getTranslation(path: String): Pair<String?, String?>? = try {
        val data = get(path) as? JSONObject
        val name = data?.optString("name")?.takeIf { it.isNotBlank() && it != "null" }
        val overview = data?.optString("overview")?.takeIf { it.isNotBlank() && it != "null" }
        if (name == null && overview == null) null else name to overview
    } catch (e: Exception) {
        null
    }

    /** Fills in English title/overview for a media entry that TVDB returned in another language,
     *  *or* whose top-level overview is simply blank (TVDB commonly has an English title filled
     *  in already while the real description only exists in the dedicated translations record -
     *  checking the title's language alone isn't enough to know whether overview needs it too).
     *  Tries TVDB's own curated English translation first, then falls back to on-device ML
     *  translation of whatever TVDB returned for any field still missing after that. Never
     *  throws - worst case the original (non-English, or blank) text is kept, same as before
     *  this existed. */
    private suspend fun anglicize(
        translationPath: String,
        title: String,
        overview: String?
    ): Pair<String, String?> {
        val titleLooksForeign = !AutoTranslator.isEnglish(title.ifBlank { overview.orEmpty() })
        val overviewMissing = overview.isNullOrBlank()
        // The synopsis has to be judged on its own. This gate used to only look at the title
        // (and whether the overview was missing), so a show with a romaji/English title but a
        // Japanese synopsis - the typical anime case - sailed straight through untranslated.
        val overviewLooksForeign = !overviewMissing && !AutoTranslator.isEnglishDescription(overview!!)
        if (!titleLooksForeign && !overviewMissing && !overviewLooksForeign) return title to overview

        val tvdbTranslation = getTranslation(translationPath)
        var newTitle = tvdbTranslation?.first?.takeIf { it.isNotBlank() } ?: title
        var newOverview = tvdbTranslation?.second?.takeIf { it.isNotBlank() } ?: overview

        // TVDB's translation record sometimes has only one of the two fields filled in (e.g. an
        // English title but no English synopsis yet) - ML-translate whichever field is still
        // non-English rather than discarding the accurate TVDB field we did get.
        if (!AutoTranslator.isEnglish(newTitle)) newTitle = AutoTranslator.translateToEnglish(newTitle) ?: newTitle
        if (newOverview != null && !AutoTranslator.isEnglishDescription(newOverview)) {
            newOverview = AutoTranslator.translateDescription(newOverview)
        }
        return newTitle to newOverview
    }

    /** Full show details + episode list, mirroring getSeriesExtended in tvdb.js. */
    suspend fun getSeriesExtended(tvdbId: Long): SeriesDetails {
        val series = get("/series/$tvdbId/extended") as? JSONObject
            ?: throw TvdbException("Unexpected TVDB series response")
        val avgRuntime = series.optInt("averageRuntime", -1).takeIf { it > 0 }

        val episodes = mutableListOf<EpisodeDraft>()
        for (page in 0 until 20) {
            val rawPage = getRaw("/series/$tvdbId/episodes/default?page=$page")
            val episodesData = rawPage.opt("data") as? JSONObject ?: break
            val episodesArr = episodesData.optJSONArray("episodes") ?: break
            for (i in 0 until episodesArr.length()) {
                val e = episodesArr.optJSONObject(i) ?: continue
                val seasonNum = e.optInt("seasonNumber", 0)
                if (seasonNum <= 0) continue // skip specials
                val (epTitle, epOverview) = anglicizeEpisode(
                    e.optString("name").takeIf { it.isNotBlank() && it != "null" },
                    e.optString("overview").takeIf { it.isNotBlank() && it != "null" }
                )
                episodes.add(
                    EpisodeDraft(
                        tvdbEpisodeId = e.optLong("id"),
                        season = seasonNum,
                        episodeNum = e.optInt("number"),
                        title = epTitle,
                        runtimeMin = e.optInt("runtime", -1).takeIf { it > 0 } ?: avgRuntime,
                        airDate = e.optString("aired").takeIf { it.isNotBlank() && it != "null" },
                        imageUrl = e.optString("image").takeIf { it.isNotBlank() && it != "null" },
                        overview = epOverview
                    )
                )
            }
            val nextLink = rawPage.optJSONObject("links")?.optString("next")
            if (nextLink.isNullOrBlank() || nextLink == "null") break
        }

        val firstAired = series.optString("firstAired").takeIf { it.isNotBlank() }
        val yearField = series.optString("year")
        val year = yearField.toIntOrNull() ?: firstAired?.take(4)?.toIntOrNull()

        val (title, overview) = anglicize(
            "/series/$tvdbId/translations/eng",
            series.optString("name"),
            series.optString("overview").takeIf { it.isNotBlank() }
        )

        // Comes free with the extended record we already fetch for every show (add/refresh) -
        // no extra network call. Powers "similar shows" in Repository.getSimilarToItem() /
        // getSimilarMovies().
        val genres = mutableListOf<String>()
        series.optJSONArray("genres")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { genres.add(it) }
            }
        }

        val artworks = selectArtworks(series)
        val seasonBanners = selectSeasonBanners(series, tvdbId)

        return SeriesDetails(
            tvdbId = series.optLong("id").takeIf { it > 0 } ?: tvdbId,
            title = title,
            posterUrl = artworks.posterUrl,
            backdropUrl = artworks.backdropUrl,
            airingStatus = series.optJSONObject("status")?.optString("name")?.takeIf { it.isNotBlank() },
            overview = overview,
            year = year,
            episodes = episodes,
            genres = genres,
            seasonBanners = seasonBanners
        )
    }

    /** Full movie details, mirroring getMovieExtended in tvdb.js. */
    suspend fun getMovieExtended(tvdbId: Long): MovieDetails {
        val movie = get("/movies/$tvdbId/extended") as? JSONObject
            ?: throw TvdbException("Unexpected TVDB movie response")
        val releaseDate = movie.optString("releaseDate").takeIf { it.isNotBlank() }
        val yearField = movie.optString("year")
        val year = yearField.toIntOrNull() ?: releaseDate?.take(4)?.toIntOrNull()

        val (title, overview) = anglicize(
            "/movies/$tvdbId/translations/eng",
            movie.optString("name"),
            movie.optString("overview").takeIf { it.isNotBlank() }
        )

        // Comes free with the extended record we already fetch for every movie (add/refresh) -
        // no extra network call. Powers "similar movies" in Repository.getSimilarMovies().
        val genres = mutableListOf<String>()
        movie.optJSONArray("genres")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { genres.add(it) }
            }
        }

        val artworks = selectArtworks(movie)

        return MovieDetails(
            tvdbId = movie.optLong("id").takeIf { it > 0 } ?: tvdbId,
            title = title,
            posterUrl = artworks.posterUrl,
            backdropUrl = artworks.backdropUrl,
            runtimeMin = movie.optInt("runtime", -1).takeIf { it > 0 },
            overview = overview,
            year = year,
            genres = genres
        )
    }

    private data class TvdbArtworks(val posterUrl: String?, val backdropUrl: String?)

    private fun selectArtworks(record: JSONObject): TvdbArtworks {
        val fallbackImage = normalizeImageUrl(record.optString("image"))
        val artworks = record.optJSONArray("artworks")
        if (artworks == null || artworks.length() == 0) {
            return TvdbArtworks(posterUrl = fallbackImage, backdropUrl = fallbackImage)
        }

        var bestSeriesPosterUrl: String? = null
        var bestSeriesPosterScore = -1.0
        var bestSeriesBackdropUrl: String? = null
        var bestSeriesBackdropScore = -1.0

        var bestAnyPosterUrl: String? = null
        var bestAnyPosterScore = -1.0
        var bestAnyBackdropUrl: String? = null
        var bestAnyBackdropScore = -1.0

        for (i in 0 until artworks.length()) {
            val art = artworks.optJSONObject(i) ?: continue
            val img = normalizeImageUrl(art.optString("image")) ?: continue
            val type = art.optInt("type", 0)
            val w = art.optInt("width", 0)
            val h = art.optInt("height", 0)
            val score = art.optDouble("score", 0.0)
            val lang = art.optString("language")
            val isEng = lang.equals("eng", ignoreCase = true) || lang.isBlank() || lang.equals("null", ignoreCase = true)
            val langBonus = if (isEng) 50000.0 else 0.0
            val effectiveScore = score + langBonus
            val isSeriesLevel = art.isNull("seasonId") || art.optLong("seasonId", 0L) <= 0L

            val ratio = if (w > 0 && h > 0) w.toFloat() / h.toFloat() else 0f

            // Backdrop: 16:9 widescreen or horizontal banner
            // TVDB type 3 is background/fanart (1920x1080), type 22 is background, type 1 is banner (758x140)
            val isBackdrop = type == 3 || type == 22 || (ratio in 1.3f..2.5f) || (type == 1 && ratio > 2.0f)
            if (isBackdrop) {
                // Prefer 16:9 backgrounds (1920x1080, ratio ~ 1.77) over skinny banners
                val ratioBonus = if (ratio in 1.5f..1.9f || type == 3 || type == 22) 100000.0 else 0.0
                val totalScore = effectiveScore + ratioBonus
                if (totalScore > bestAnyBackdropScore) {
                    bestAnyBackdropScore = totalScore
                    bestAnyBackdropUrl = img
                }
                if (isSeriesLevel && totalScore > bestSeriesBackdropScore) {
                    bestSeriesBackdropScore = totalScore
                    bestSeriesBackdropUrl = img
                }
            }

            // Vertical Poster (2:3 aspect ratio, TVDB type 2 or type 23, or ratio 0.5 to 0.9)
            val isPoster = type == 2 || type == 23 || (ratio in 0.5f..0.9f)
            if (isPoster) {
                if (effectiveScore > bestAnyPosterScore) {
                    bestAnyPosterScore = effectiveScore
                    bestAnyPosterUrl = img
                }
                if (isSeriesLevel && effectiveScore > bestSeriesPosterScore) {
                    bestSeriesPosterScore = effectiveScore
                    bestSeriesPosterUrl = img
                }
            }
        }

        val finalPoster = bestSeriesPosterUrl ?: bestAnyPosterUrl ?: fallbackImage
        val finalBackdrop = bestSeriesBackdropUrl ?: bestAnyBackdropUrl ?: finalPoster
        return TvdbArtworks(
            posterUrl = finalPoster,
            backdropUrl = finalBackdrop
        )
    }

    private suspend fun selectSeasonBanners(series: JSONObject, tvdbId: Long): List<SeasonBanner> {
        val seasonsArr = series.optJSONArray("seasons") ?: return emptyList()
        val defaultSeasonType = series.optInt("defaultSeasonType", 1)

        val seasonObjs = mutableListOf<JSONObject>()
        for (i in 0 until seasonsArr.length()) {
            val s = seasonsArr.optJSONObject(i) ?: continue
            if (s.optInt("number", 0) > 0) seasonObjs.add(s)
        }
        if (seasonObjs.isEmpty()) return emptyList()

        val preferredSeasons = seasonObjs.filter { it.optJSONObject("type")?.optInt("id", -1) == defaultSeasonType }
            .ifEmpty { seasonObjs.filter { it.optJSONObject("type")?.optInt("id", -1) == 1 } }
            .ifEmpty { seasonObjs }

        val knownSeasons = mutableSetOf<Int>()
        val seasonIdToNum = HashMap<Long, Int>()
        val fallbackBackdropBySeason = HashMap<Int, String>()
        val fallbackPosterBySeason = HashMap<Int, String>()

        for (s in preferredSeasons) {
            val id = s.optLong("id", -1L)
            val num = s.optInt("number", 0)
            if (num <= 0) continue
            knownSeasons.add(num)
            if (id > 0L) seasonIdToNum[id] = num

            val img = normalizeImageUrl(s.optString("image")) ?: continue
            if (s.optInt("imageType", 0) == 8) {
                if (num !in fallbackBackdropBySeason) fallbackBackdropBySeason[num] = img
            } else {
                if (num !in fallbackPosterBySeason) fallbackPosterBySeason[num] = img
            }
        }

        val bestBackdropBySeason = HashMap<Int, Pair<Double, String>>()
        val bestPosterBySeason = HashMap<Int, Pair<Double, String>>()

        fun scanArtworks(artworks: org.json.JSONArray?): Int {
            if (artworks == null) return 0
            var matched = 0
            for (i in 0 until artworks.length()) {
                val art = artworks.optJSONObject(i) ?: continue
                if (art.isNull("seasonId")) continue
                val seasonId = art.optLong("seasonId", -1L)
                val seasonNum = seasonIdToNum[seasonId] ?: continue
                val img = normalizeImageUrl(art.optString("image")) ?: continue
                matched++

                val type = art.optInt("type", 0)
                val w = art.optInt("width", 0)
                val h = art.optInt("height", 0)
                val score = art.optDouble("score", 0.0).let { if (it.isNaN()) 0.0 else it }
                val lang = art.optString("language")
                val isEng = lang.equals("eng", ignoreCase = true) || lang.isBlank() || lang.equals("null", ignoreCase = true)
                val effectiveScore = score + (if (isEng) 50000.0 else 0.0)
                val ratio = if (w > 0 && h > 0) w.toFloat() / h.toFloat() else 0f

                val isLandscapeBackdrop =
                    (type == 8 && (ratio == 0f || ratio in 1.3f..2.5f)) ||
                        (type == 3 && (ratio == 0f || ratio in 1.3f..2.5f)) ||
                        (ratio in 1.3f..2.5f && type != 7 && type != 2)
                if (isLandscapeBackdrop) {
                    val ratioBonus = if (ratio in 1.5f..1.9f || type == 8) 100000.0 else 0.0
                    val totalScore = effectiveScore + ratioBonus
                    val current = bestBackdropBySeason[seasonNum]
                    if (current == null || totalScore > current.first) {
                        bestBackdropBySeason[seasonNum] = totalScore to img
                    }
                }

                val isSeasonPoster = type == 7 || (ratio in 0.5f..0.9f && type != 8 && type != 3)
                if (isSeasonPoster) {
                    val current = bestPosterBySeason[seasonNum]
                    if (current == null || effectiveScore > current.first) {
                        bestPosterBySeason[seasonNum] = effectiveScore to img
                    }
                }
            }
            return matched
        }

        val matchedInExtended = scanArtworks(series.optJSONArray("artworks"))
        if (knownSeasons.size > 1 && seasonIdToNum.isNotEmpty() && matchedInExtended == 0) {
            val extraArtworks = try {
                when (val resp = get("/series/$tvdbId/artworks")) {
                    is JSONObject -> resp.optJSONArray("artworks")
                    is org.json.JSONArray -> resp
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            scanArtworks(extraArtworks)
        }

        val result = mutableListOf<SeasonBanner>()
        for (seasonNum in knownSeasons.sorted()) {
            val backdrop = bestBackdropBySeason[seasonNum]?.second ?: fallbackBackdropBySeason[seasonNum]
            val poster = bestPosterBySeason[seasonNum]?.second ?: fallbackPosterBySeason[seasonNum]
            if (backdrop != null || poster != null) {
                result.add(SeasonBanner(season = seasonNum, backdropUrl = backdrop, posterUrl = poster))
            }
        }
        return result
    }

    /** Episodes don't get a TVDB translation lookup (that'd be one extra network call per
     *  episode - hundreds per show during an import) - ML-translate only, best-effort. */
    private suspend fun anglicizeEpisode(title: String?, overview: String?): Pair<String?, String?> =
        // Each field is checked independently (see AutoTranslator.translatePair): an episode
        // with a romaji/English title but a Japanese synopsis used to be skipped entirely
        // because only the title was looked at.
        AutoTranslator.translatePair(title, overview, allowOnline = false)

    /** Fetches a single episode's base record - used to backfill image/overview for episodes
     *  that were tracked before the app started storing that data (or whose banner is missing). */
    suspend fun getEpisodeBase(tvdbEpisodeId: Long): EpisodeMediaDetails {
        val e = get("/episodes/$tvdbEpisodeId") as? JSONObject
            ?: throw TvdbException("Unexpected TVDB episode response")
        val overview = e.optString("overview").takeIf { it.isNotBlank() && it != "null" }
        return EpisodeMediaDetails(
            imageUrl = e.optString("image").takeIf { it.isNotBlank() && it != "null" },
            overview = AutoTranslator.translateDescription(overview)
        )
    }

    private fun normalizeImageUrl(raw: String?): String? {
        val cleaned = raw?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        return if (cleaned.startsWith("http", ignoreCase = true)) {
            cleaned
        } else {
            "https://artworks.thetvdb.com/${cleaned.trimStart('/')}"
        }
    }

    /** Popular/top-scored fallback from TVDB `/series/filter` or `/movies/filter` when TMDB
     *  isn't configured or fails. */
    suspend fun getPopularByFilter(type: String, year: Int? = null, page: Int = 0): List<SearchResult> {
        if (page < 0 || page > 20) return emptyList()
        val basePath = if (type == "movie") "/movies/filter" else "/series/filter"
        val yearParam = if (year != null) "&year=$year" else ""
        val pageParam = if (page > 0) "&page=$page" else ""
        val firstPath = "$basePath?sort=score&sortType=desc$yearParam$pageParam"
        val fallbackPath = "$basePath?country=usa&lang=eng&sort=score&sortType=desc$yearParam$pageParam"

        val arr = try {
            (get(firstPath) as? org.json.JSONArray)?.takeIf { it.length() > 0 }
                ?: (get(fallbackPath) as? org.json.JSONArray)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            try {
                get(fallbackPath) as? org.json.JSONArray
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return emptyList()

        val results = mutableListOf<SearchResult>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val tvdbId = r.optLong("id", -1L).takeIf { it > 0 } ?: continue
            val rawTitle = r.optString("name").ifBlank { r.optString("slug") }.takeIf { it.isNotBlank() } ?: continue
            val title = if (AutoTranslator.isEnglish(rawTitle)) {
                rawTitle
            } else {
                AutoTranslator.translateToEnglish(rawTitle, allowOnline = false) ?: rawTitle
            }
            val yearVal = r.optString("year").toIntOrNull()
                ?: r.optString(if (type == "show") "firstAired" else "releaseDate").take(4).toIntOrNull()
            val imgUrl = normalizeImageUrl(r.optString("image"))
            results.add(
                SearchResult(
                    tvdbId = tvdbId,
                    type = type,
                    title = title,
                    year = yearVal,
                    posterUrl = imgUrl,
                    backdropUrl = imgUrl,
                    source = "tvdb",
                    rating = null
                )
            )
        }
        return results.distinctBy { Triple(it.tvdbId, it.type, it.source) }
    }

    /** Fetches linked TMDB / IMDB ids from TVDB's extended record, used as a reliable fallback
     *  when TMDB's `/find/{tvdb_id}` cross-reference doesn't return a match (common for movies
     *  and newer shows). Best-effort: returns empty [TvdbRemoteIds] on any failure. */
    suspend fun getRemoteIds(tvdbId: Long, type: String): TvdbRemoteIds {
        return try {
            val path = if (type == "movie") "/movies/$tvdbId/extended?short=true" else "/series/$tvdbId/extended?short=true"
            val record = get(path) as? JSONObject ?: return TvdbRemoteIds()
            val arr = record.optJSONArray("remoteIds") ?: return TvdbRemoteIds()
            var tmdbId: Long? = null
            var imdbId: String? = null
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val sourceName = entry.optString("sourceName").trim()
                val remoteId = entry.optString("id").trim()
                if (remoteId.isBlank() || remoteId == "null") continue
                if (tmdbId == null && (sourceName.contains("themoviedb", ignoreCase = true) || sourceName.contains("tmdb", ignoreCase = true))) {
                    tmdbId = remoteId.toLongOrNull()?.takeIf { it > 0 }
                } else if (imdbId == null && (sourceName.equals("IMDB", ignoreCase = true) || remoteId.startsWith("tt"))) {
                    imdbId = remoteId
                }
            }
            TvdbRemoteIds(tmdbId = tmdbId, imdbId = imdbId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            TvdbRemoteIds()
        }
    }

    companion object {
        private const val BASE = "https://api4.thetvdb.com/v4"
    }
}

data class TvdbRemoteIds(
    val tmdbId: Long? = null,
    val imdbId: String? = null
)

data class EpisodeDraft(
    val tvdbEpisodeId: Long?,
    val season: Int,
    val episodeNum: Int,
    val title: String?,
    val runtimeMin: Int?,
    val airDate: String?,
    val imageUrl: String? = null,
    val overview: String? = null
)

data class EpisodeMediaDetails(
    val imageUrl: String?,
    val overview: String?
)

data class SeriesDetails(
    val tvdbId: Long,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String? = null,
    val airingStatus: String?,
    val overview: String?,
    val year: Int?,
    val episodes: List<EpisodeDraft>,
    val genres: List<String> = emptyList(),
    val seasonBanners: List<SeasonBanner> = emptyList()
)

data class MovieDetails(
    val tvdbId: Long,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String? = null,
    val runtimeMin: Int?,
    val overview: String?,
    val year: Int?,
    val genres: List<String> = emptyList()
)
