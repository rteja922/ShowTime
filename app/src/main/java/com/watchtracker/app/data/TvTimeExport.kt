package com.watchtracker.app.data

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Result of [TvTimeExporter.buildGdprZip], shown on the export summary screen. */
data class ExportSummary(
    val showsExported: Int,
    val episodesExported: Int,
    val moviesExported: Int,
    val moviesSkipped: Int // "dropped" movies have no TV Time equivalent status - see below
)

/**
 * Builds a .zip shaped like TV Time's real GDPR data export - verified column-for-column,
 * row-kind-for-row-kind against an actual export (both the header and a sample of every row
 * "kind" each file contains) - out of the local library, so a file this produces looks like the
 * real thing rather than an app-specific shorthand of it. It also stays the mirror image of
 * [TvTimeParser]: every field it writes is one TvTimeParser already knows how to read back, so
 * a file this produces can still be fed straight into "Import from TV Time"
 * (TvTimeImportScreen.kt) to restore the library on a fresh install, another device, or after a
 * data wipe - the extra columns/files below are for fidelity to the real format, not because the
 * importer needs them.
 *
 * Scope: this covers the five files that actually carry watch-tracking data (the ones a show or
 * movie you've tracked shows up in) - [FILE_V2], [FILE_LEGACY], [FILE_SHOW_DATA],
 * [FILE_SPECIAL_STATUS], [FILE_FOLLOWED]. A real export also bundles ~40 more CSVs covering
 * things this app has no concept of at all - friends, badges, comments, ad/analytics events,
 * device/session records, and so on - and fabricating rows for those would mean inventing data
 * about things that never happened, so they're left out rather than populated with placeholders.
 *
 * Three things are inherently lossy in this format (not a bug here - the format itself has no
 * room for them), worth knowing if a round trip is done:
 * - Movies have no TVDB id in a TV Time export, so on re-import they're re-matched by
 *   title/year, exactly like a real TV Time import.
 * - "dropped" is a WatchTracker-only status. Shows export as followed=false/archived=true and
 *   round-trip correctly *if they have no watched episodes*; a dropped show with some episodes
 *   already watched will come back as "completed" (TV Time's own archived+watched combination),
 *   same ambiguity a real TV Time export would have. Movies have no "dropped" equivalent at all
 *   in TV Time's schema, so dropped movies are skipped (counted in [ExportSummary.moviesSkipped]).
 * - Several columns in the real format (user_id, per-device country, rewatch counts, the
 *   `most_recent_ep_watched` map-shaped field, notification preferences, etc.) reflect TV Time
 *   account/device state this app has no equivalent for, so they're written blank rather than
 *   guessed at.
 */
object TvTimeExporter {

    private const val FILE_V2 = "tracking-prod-records-v2.csv"
    private const val FILE_LEGACY = "tracking-prod-records.csv"
    private const val FILE_SHOW_DATA = "user_tv_show_data.csv"
    private const val FILE_SPECIAL_STATUS = "user_show_special_status.csv"
    private const val FILE_FOLLOWED = "followed_tv_show.csv"

    fun buildGdprZip(items: List<Item>, episodesOf: (Long) -> List<Episode>): Pair<ByteArray, ExportSummary> {
        val shows = items.filter { it.type == "show" }
        val movies = items.filter { it.type == "movie" }

        val v2Rows = mutableListOf<List<String>>()
        val legacyRows = mutableListOf<List<String>>()
        val showDataRows = mutableListOf<List<String>>()
        val specialStatusRows = mutableListOf<List<String>>()
        val followedRows = mutableListOf<List<String>>()

        var episodesExported = 0
        var totalSeriesRuntimeSeconds = 0L
        var totalMoviesRuntimeSeconds = 0L
        var moviesWatched = 0
        var showsFollowed = 0

        for (show in shows) {
            val followed = show.status != "dropped" && show.status != "plan_to_watch"
            val archived = show.status == "completed" || show.status == "dropped"
            val seriesUuid = pseudoUuid("show-${show.id}")
            val watchedEpisodes = episodesOf(show.id).filter { it.watched && it.tvdbEpisodeId != null }
            if (followed) showsFollowed++

            // ---- tracking-prod-records-v2.csv ----
            v2Rows.add(
                v2Row(
                    gsi = "", key = "user-series-$seriesUuid", createdAt = show.addedAt, sId = show.tvdbId.toString(),
                    epId = "", updatedAt = show.addedAt, epWatchCount = watchedEpisodes.size.toString(),
                    isFollowed = followed.toString(), isArchived = archived.toString(), uuid = seriesUuid,
                    isForLater = (show.status == "plan_to_watch").toString(), seriesName = show.title
                )
            )

            for (ep in watchedEpisodes) {
                val epochSeconds = epochSecondsOf(ep.watchedAt)
                // One id per watch event, shared by both files exactly the way a real export
                // does: it's the second half of the v2 "watch-episode-<series uuid>-<watch
                // uuid>" key (verified against every watch-episode row in a real export: the
                // first uuid is always the show's own "user-series" uuid), and the "uuid" of
                // the matching row in the other file.
                val watchUuid = pseudoUuid("watch-${ep.id}")
                val runtimeSeconds = ep.runtimeMin?.takeIf { it > 0 }?.let { it * 60 }
                if (runtimeSeconds != null) totalSeriesRuntimeSeconds += runtimeSeconds
                v2Rows.add(
                    v2Row(
                        gsi = if (epochSeconds != null) "watch-episode-$epochSeconds" else "",
                        key = "watch-episode-$seriesUuid-$watchUuid", createdAt = ep.watchedAt.orEmpty(),
                        sId = show.tvdbId.toString(), epId = ep.tvdbEpisodeId.toString(), updatedAt = ep.watchedAt.orEmpty(),
                        isUnitary = "true", epNo = ep.episodeNum.toString(), sNo = ep.season.toString(),
                        runtime = runtimeSeconds?.toString().orEmpty(),
                        seriesName = show.title, seasonNumber = ep.season.toString(), episodeNumber = ep.episodeNum.toString()
                    )
                )

                // ---- tracking-prod-records.csv: matching watch/episode row ----
                // A real export carries the same watch event twice, in both files (this file's
                // "watch"+"episode" rows and the v2 file's "watch-episode-" rows) - TvTimeParser
                // only reads episode watches from the v2 file, so this is purely for format
                // fidelity, not something a round-trip through this app's own importer needs.
                legacyRows.add(
                    legacyRow(
                        createdAt = ep.watchedAt.orEmpty(), uuid = watchUuid, seriesId = show.tvdbId.toString(),
                        typeUuidN = "watch-$watchUuid-0", updatedAt = ep.watchedAt.orEmpty(), type = "watch",
                        entityType = "episode", watchDate = epochSeconds?.toString().orEmpty(),
                        seasonNumber = ep.season.toString(), episodeNumber = ep.episodeNum.toString(),
                        seriesUuid = seriesUuid, episodeId = ep.tvdbEpisodeId.toString(),
                        watchedEpisodeRangeKey = "watched-episode-$seriesUuid-$watchUuid", unitarian = "true",
                        watchDateRangeKey = if (epochSeconds != null) "watch-date-$epochSeconds" else "",
                        seriesName = show.title
                    )
                )
                episodesExported++
            }

            showDataRows.add(
                listOf(show.title, "", show.tvdbId.toString(), if (followed) "1" else "0", "0", watchedEpisodes.size.toString())
            )
            if (show.status == "plan_to_watch") {
                specialStatusRows.add(listOf(show.addedAt, show.addedAt, show.title, "", show.tvdbId.toString(), "for_later"))
            }
            followedRows.add(
                listOf(
                    "", show.tvdbId.toString(), if (followed) "1" else "0", "original", "",
                    "0", show.addedAt, show.addedAt, "2", "1440", show.title
                )
            )
        }

        var moviesExported = 0
        var moviesSkipped = 0
        for (movie in movies) {
            val tvTimeStatus = when (movie.status) {
                "completed" -> "watch"
                "plan_to_watch" -> "towatch"
                else -> null
            }
            if (tvTimeStatus == null) {
                moviesSkipped++
                continue
            }
            val releaseDate = movie.year?.let { "$it-01-01" } ?: ""
            val releaseDateOnly = movie.year?.let { "$it-01-01 00:00:00" } ?: ""
            val runtimeSeconds = movie.runtimeMin?.let { (it * 60).toString() } ?: ""
            val addedAt = movie.addedAt
            val watchedAt = movie.lastWatchedAt ?: movie.addedAt
            val slug = slugify(movie.title)
            val uuid = pseudoUuid("movie-${movie.id}")

            legacyRows.add(
                legacyRow(
                    createdAt = if (tvTimeStatus == "watch") watchedAt else addedAt, uuid = uuid,
                    typeUuidN = "$tvTimeStatus-$uuid" + if (tvTimeStatus == "watch") "-0" else "",
                    updatedAt = if (tvTimeStatus == "watch") watchedAt else addedAt, type = tvTimeStatus,
                    followDateRangeKey = if (tvTimeStatus == "towatch") "towatch-follow-date-${epochSecondsOf(addedAt) ?: ""}" else "",
                    runtime = runtimeSeconds, releaseDate = releaseDateOnly, entityType = "movie",
                    releaseDateRangeKey = "$tvTimeStatus-release-date-$releaseDate", alphaRangeKey = "$tvTimeStatus-alpha-$slug",
                    watchDateRangeKey = if (tvTimeStatus == "watch") "watch-date-${epochSecondsOf(watchedAt) ?: ""}" else "",
                    movieName = movie.title
                )
            )
            legacyRows.add(
                legacyRow(
                    createdAt = addedAt, uuid = uuid, typeUuidN = "follow-$uuid-0", updatedAt = addedAt, type = "follow",
                    followDateRangeKey = "follow-follow-date-${epochSecondsOf(addedAt) ?: ""}", runtime = runtimeSeconds,
                    releaseDate = releaseDateOnly, entityType = "movie", releaseDateRangeKey = "follow-release-date-$releaseDate",
                    alphaRangeKey = "follow-alpha-$slug", movieName = movie.title
                )
            )
            if (tvTimeStatus == "watch") {
                moviesWatched++
                movie.runtimeMin?.takeIf { it > 0 }?.let { totalMoviesRuntimeSeconds += it * 60L }
            }
            moviesExported++
        }

        // ---- tracking-stats: the one summary row a real v2 file carries ----
        // Every figure here is an actual aggregate of what's being exported (not made up), so
        // it stays consistent with the rows around it. user_id is blank like everywhere else.
        v2Rows.add(
            v2Row(
                key = "tracking-stats", createdAt = items.minOfOrNull { it.addedAt }.orEmpty(), updatedAt = nowUtc(),
                totalSeriesRuntime = totalSeriesRuntimeSeconds.toString(), totalMoviesRuntime = totalMoviesRuntimeSeconds.toString(),
                movieWatchCount = moviesWatched.toString(), seriesFollowCount = showsFollowed.toString(),
                epWatchCount = episodesExported.toString()
            )
        )

        // Real exports list rows in key / type-uuid-n / show-id order (checked against every row
        // of a real export) rather than grouped per show, so match that.
        v2Rows.sortBy { it[1] }
        legacyRows.sortBy { it[4] }
        showDataRows.sortBy { it[2].toLongOrNull() ?: Long.MAX_VALUE }
        specialStatusRows.sortBy { it[4].toLongOrNull() ?: Long.MAX_VALUE }
        followedRows.sortBy { it[1].toLongOrNull() ?: Long.MAX_VALUE }

        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                writeCsvEntry(zos, FILE_V2, V2_HEADER, v2Rows)
                writeCsvEntry(zos, FILE_LEGACY, LEGACY_HEADER, legacyRows)
                writeCsvEntry(zos, FILE_SHOW_DATA, listOf("tv_show_name", "user_id", "tv_show_id", "is_followed", "is_favorited", "nb_episodes_seen"), showDataRows)
                writeCsvEntry(zos, FILE_SPECIAL_STATUS, listOf("created_at", "updated_at", "tv_show_name", "user_id", "tv_show_id", "status"), specialStatusRows)
                writeCsvEntry(zos, FILE_FOLLOWED, listOf("user_id", "tv_show_id", "active", "diffusion", "folder_id", "archived", "created_at", "updated_at", "notification_type", "notification_offset", "tv_show_name"), followedRows)
            }
            bos.toByteArray()
        }

        return zipBytes to ExportSummary(
            showsExported = shows.size,
            episodesExported = episodesExported,
            moviesExported = moviesExported,
            moviesSkipped = moviesSkipped
        )
    }

    private val V2_HEADER = listOf(
        "gsi", "key", "user_id", "created_at", "s_id", "ep_id", "total_series_runtime", "total_movies_runtime",
        "movie_watch_count", "series_follow_count", "updated_at", "ep_watch_count", "is_followed", "is_archived",
        "uuid", "followed_at", "is_for_later", "most_recent_ep_watched", "is_unitary", "ep_no", "s_no",
        "rewatch_count", "runtime", "bulk_type", "movie_name", "series_name", "season_number", "episode_number"
    )

    private fun v2Row(
        gsi: String = "", key: String, createdAt: String = "", sId: String = "", epId: String = "",
        totalSeriesRuntime: String = "", totalMoviesRuntime: String = "", movieWatchCount: String = "",
        seriesFollowCount: String = "", updatedAt: String = "", epWatchCount: String = "",
        isFollowed: String = "", isArchived: String = "", uuid: String = "", isForLater: String = "",
        isUnitary: String = "", epNo: String = "", sNo: String = "", runtime: String = "",
        seriesName: String = "", seasonNumber: String = "", episodeNumber: String = ""
    ) = listOf(
        gsi, key, "", createdAt, sId, epId, totalSeriesRuntime, totalMoviesRuntime, movieWatchCount,
        seriesFollowCount, updatedAt, epWatchCount, isFollowed, isArchived, uuid, "", isForLater, "",
        isUnitary, epNo, sNo, "", runtime, "", "", seriesName, seasonNumber, episodeNumber
    )

    private val LEGACY_HEADER = listOf(
        "created_at", "user_id", "uuid", "series_id", "type-uuid-n", "watch_count", "updated_at", "type", "watches",
        "follow_date_range_key", "runtime", "release_date", "entity_type", "release_date_range_key", "alpha_range_key",
        "rewatch_count", "watch_date", "season_number", "episode_number", "series_uuid", "episode_id",
        "watched_episode_range_key", "total_movies_runtime", "total_series_runtime", "country", "unitarian",
        "watch_date_range_key", "bulk_type", "movie_name", "series_name"
    )

    private fun legacyRow(
        createdAt: String, uuid: String, seriesId: String = "", typeUuidN: String, updatedAt: String, type: String,
        followDateRangeKey: String = "", runtime: String = "", releaseDate: String = "", entityType: String,
        releaseDateRangeKey: String = "", alphaRangeKey: String = "", watchDate: String = "",
        seasonNumber: String = "", episodeNumber: String = "", seriesUuid: String = "", episodeId: String = "",
        watchedEpisodeRangeKey: String = "", unitarian: String = "",
        watchDateRangeKey: String = "", movieName: String = "", seriesName: String = ""
    ) = listOf(
        createdAt, "", uuid, seriesId, typeUuidN, "", updatedAt, type, "", followDateRangeKey, runtime, releaseDate,
        entityType, releaseDateRangeKey, alphaRangeKey, "", watchDate, seasonNumber, episodeNumber, seriesUuid,
        episodeId, watchedEpisodeRangeKey, "", "", "", unitarian, watchDateRangeKey, "", movieName, seriesName
    )

    private fun writeCsvEntry(zos: ZipOutputStream, name: String, header: List<String>, rows: List<List<String>>) {
        zos.putNextEntry(ZipEntry(name))
        val sb = StringBuilder()
        sb.append(header.joinToString(",") { csvEscape(it) }).append("\r\n")
        for (row in rows) {
            sb.append(row.joinToString(",") { csvEscape(it) }).append("\r\n")
        }
        zos.write(sb.toString().toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun csvEscape(value: String): String {
        return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
    }

    private fun epochSecondsOf(dateTime: String?): Long? {
        if (dateTime.isNullOrBlank()) return null
        return try {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
            fmt.parse(dateTime)?.time?.let { it / 1000 }
        } catch (e: Exception) {
            null
        }
    }

    private fun pseudoUuid(seed: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(seed.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    /** Mirrors the "alpha_range_key" slugs in a real export. Derived from the data itself: it
     *  reproduces ~94% of real slugs for Latin-script titles - lowercase, colons / periods / "!" /
     *  "?" dropped, en/em dashes become hyphens, whitespace runs become one hyphen (commas,
     *  apostrophes and "&" are kept as-is). The remainder can't be reproduced: TV Time slugs
     *  those from its own internal canonical title (a translated or alternate name), which this
     *  app doesn't have. Non-Latin titles just get the same treatment. The key is only ever used
     *  for sorting on TV Time's side, so a mismatch is cosmetic. */
    private fun slugify(title: String): String =
        title.trim().lowercase(java.util.Locale.US)
            .replace(Regex("[:.!?]"), "")
            .replace(Regex("[\\u2013\\u2014]"), "-")
            .replace(Regex("\\s+"), "-")

    private fun nowUtc(): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return fmt.format(java.util.Date())
    }
}
