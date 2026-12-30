package com.watchtracker.app.data

import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Parses a TV Time "GDPR data export" .zip - the official data download from TV Time's account
 * settings. This mirrors the web app's `src/import.js` exactly, using the same confirmed field
 * mapping (verified against a real export) rather than a generic column-name guesser:
 *
 * - `user_tv_show_data.csv` / `tracking-prod-records-v2.csv`'s "s_id" IS the TVDB series ID
 *   directly (TV Time never runs its own show catalog - it stores TVDB IDs as-is).
 * - `tracking-prod-records-v2.csv` rows with a "key" starting "watch-episode-"/"rewatch-episode-"
 *   are individual episode watch events; "ep_id"/"episode_id" is the TVDB episode ID.
 * - `tracking-prod-records-v2.csv` rows with "key" starting "user-series-" carry is_followed/
 *   is_archived for that show.
 * - `user_show_special_status.csv` rows with status "for_later" are the explicit watchlist.
 * - Movies have NO TVDB id in the export - only title + release_date - so they're matched via
 *   TVDB search (title, and release year within +/-1 as a tie-breaker) later, in Repository.
 */
data class TvTimeShowImport(
    val tvdbId: Long,
    var title: String?,
    var followed: Boolean? = null,
    var archived: Boolean? = null,
    // TVDB episode id -> earliest watched_at seen for it ("yyyy-MM-dd HH:mm:ss" UTC, or null)
    val watchedEpisodes: LinkedHashMap<Long, String?> = LinkedHashMap()
)

data class TvTimeMovieImport(
    val title: String,
    val year: Int?,
    val status: String, // "completed" | "plan_to_watch"
    val runtimeMin: Int?
)

data class TvTimeGdprResult(
    val shows: List<TvTimeShowImport>,
    val forLaterIds: Set<Long>,
    val movies: List<TvTimeMovieImport>,
    val filesFound: Int // out of the 4 expected filenames
)

object TvTimeParser {

    private const val FILE_V2 = "tracking-prod-records-v2.csv"
    private const val FILE_LEGACY = "tracking-prod-records.csv"
    private const val FILE_SHOW_DATA = "user_tv_show_data.csv"
    private const val FILE_SPECIAL_STATUS = "user_show_special_status.csv"

    fun parseGdprZip(bytes: ByteArray): TvTimeGdprResult {
        val files = readZipCsvs(bytes, setOf(FILE_V2, FILE_LEGACY, FILE_SHOW_DATA, FILE_SPECIAL_STATUS))
        val v2 = files[FILE_V2].orEmpty()
        val legacy = files[FILE_LEGACY].orEmpty()
        val showData = files[FILE_SHOW_DATA].orEmpty()
        val specialStatus = files[FILE_SPECIAL_STATUS].orEmpty()

        // ---------- Shows ----------
        val shows = LinkedHashMap<Long, TvTimeShowImport>()
        fun getShow(tvdbId: Long, title: String?): TvTimeShowImport {
            val show = shows.getOrPut(tvdbId) { TvTimeShowImport(tvdbId = tvdbId, title = title) }
            if (!title.isNullOrBlank() && show.title.isNullOrBlank()) show.title = title
            return show
        }

        for (row in v2) {
            val key = row["key"].orEmpty()
            val sId = row["s_id"]?.trim()?.toLongOrNull() ?: continue

            when {
                key.startsWith("watch-episode") || key.startsWith("rewatch-episode") -> {
                    val show = getShow(sId, row["series_name"])
                    val epId = (row["ep_id"] ?: row["episode_id"])?.trim()?.toLongOrNull()
                    if (epId != null) {
                        val createdAt = row["created_at"]
                        val existing = show.watchedEpisodes[epId]
                        val normalizedNew = normalizeDate(createdAt)
                        if (existing == null || isEarlier(normalizedNew, existing)) {
                            show.watchedEpisodes[epId] = normalizedNew
                        }
                    }
                }
                key.startsWith("user-series") -> {
                    val show = getShow(sId, row["series_name"])
                    show.followed = row["is_followed"]?.trim().equals("true", ignoreCase = true)
                    show.archived = row["is_archived"]?.trim().equals("true", ignoreCase = true)
                }
            }
        }

        for (row in showData) {
            val tvdbId = row["tv_show_id"]?.trim()?.toLongOrNull() ?: continue
            val show = getShow(tvdbId, row["tv_show_name"])
            if (show.followed == null) show.followed = row["is_followed"]?.trim() == "1"
        }

        val forLaterIds = mutableSetOf<Long>()
        for (row in specialStatus) {
            if (row["status"] != "for_later") continue
            val tvdbId = row["tv_show_id"]?.trim()?.toLongOrNull() ?: continue
            forLaterIds.add(tvdbId)
            getShow(tvdbId, row["tv_show_name"])
        }

        // ---------- Movies (no TVDB id in export - matched by title/year later) ----------
        val moviesByKey = LinkedHashMap<Pair<String, Int?>, TvTimeMovieImport>()
        for (row in legacy) {
            if (row["entity_type"] != "movie") continue
            val title = row["movie_name"]?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val year = yearFromDateString(row["release_date"])
            val key = title.lowercase(Locale.US) to year
            when (row["type"]) {
                "watch" -> {
                    val runtime = row["runtime"]?.trim()?.toDoubleOrNull()?.let { (it / 60).toInt() }
                    val existing = moviesByKey[key]
                    moviesByKey[key] = TvTimeMovieImport(
                        title = title,
                        year = year,
                        status = "completed",
                        runtimeMin = runtime ?: existing?.runtimeMin
                    )
                }
                "towatch" -> {
                    if (!moviesByKey.containsKey(key)) {
                        moviesByKey[key] = TvTimeMovieImport(
                            title = title,
                            year = year,
                            status = "plan_to_watch",
                            runtimeMin = null
                        )
                    }
                }
            }
        }
        val movies = moviesByKey.values.toList()

        val filesFound = files.count { (_, rows) -> rows.isNotEmpty() }
        return TvTimeGdprResult(shows.values.toList(), forLaterIds, movies, filesFound)
    }

    /** Reads every requested CSV entry out of the zip by exact filename (case-insensitive, and
     *  tolerant of the file being nested a folder deep, since some TV Time export tools wrap the
     *  CSVs in a subfolder). Returns an empty list for any file not present in the zip. */
    private fun readZipCsvs(bytes: ByteArray, wanted: Set<String>): Map<String, List<Map<String, String>>> {
        val result = mutableMapOf<String, List<Map<String, String>>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.substringAfterLast('/').lowercase(Locale.US)
                    val match = wanted.firstOrNull { it.lowercase(Locale.US) == name }
                    if (match != null) {
                        val text = zis.readBytes().toString(Charsets.UTF_8)
                        result[match] = parseCsvToRows(text)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return result
    }

    private fun parseCsvToRows(text: String): List<Map<String, String>> {
        val rows = parseCsvCells(text)
        if (rows.size < 2) return emptyList()
        val header = rows[0].map { it.trim().removePrefix("\uFEFF").trim('"').trim().lowercase(Locale.US) }
        return rows.drop(1)
            .filter { r -> r.any { it.isNotBlank() } }
            .map { r -> header.indices.associate { i -> header[i] to r.getOrElse(i) { "" } } }
    }

    /** Quote-aware CSV tokenizer - handles quoted fields, escaped quotes ("") and embedded
     *  newlines inside quoted fields, which a naive line split would break on. */
    private fun parseCsvCells(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var field = StringBuilder()
        var row = mutableListOf<String>()
        var inQuotes = false
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (inQuotes) {
                when {
                    c == '"' && i + 1 < n && text[i + 1] == '"' -> { field.append('"'); i++ }
                    c == '"' -> inQuotes = false
                    else -> field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> { row.add(field.toString()); field = StringBuilder() }
                    '\r' -> {}
                    '\n' -> { row.add(field.toString()); field = StringBuilder(); rows.add(row); row = mutableListOf() }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows
    }

    /** TV Time's created_at is typically ISO8601 ("2023-04-01T12:30:00.000Z"); normalizes to the
     *  "yyyy-MM-dd HH:mm:ss" UTC format used throughout the local database. Falls back to null
     *  (caller treats that as "unknown time" and the episode still gets marked watched). */
    private fun normalizeDate(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().replace('T', ' ').removeSuffix("Z")
        val match = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""").find(s)
        if (match != null) return match.value
        if (Regex("""^\d{4}-\d{2}-\d{2}$""").matches(s)) return "$s 00:00:00"
        return null
    }

    /** String comparison is safe here since both are already normalized to "yyyy-MM-dd HH:mm:ss"
     *  (or null, which is never treated as earlier than a known date). */
    private fun isEarlier(a: String?, b: String?): Boolean {
        if (a == null) return false
        if (b == null) return true
        return a < b
    }

    private fun yearFromDateString(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        return Regex("""\d{4}""").find(raw.trim())?.value?.toIntOrNull()
    }
}
