package com.watchtracker.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local database - a straight port of the web app's db.js schema. No server, no sync: this
 * is the single source of truth for the Android app, mirroring what SQLite did on the Node
 * server so all the same status/bucket logic in Repository.kt behaves identically.
 */
class AppDatabase(context: Context) : SQLiteOpenHelper(context, "watch_tracker.db", null, 11) {

    override fun onCreate(db: SQLiteDatabase) {
        // items.watched_at mirrors episodes.watched_at, but for movies: set when a movie's
        // status becomes 'completed', cleared otherwise. Shows don't populate this column -
        // their watch history comes from episodes.watched_at instead. Powers the "Movies
        // watched" stats charts the same way episodes.watched_at powers the episode ones.
        db.execSQL(
            """
            CREATE TABLE items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                tvdb_id INTEGER NOT NULL,
                type TEXT NOT NULL,
                title TEXT NOT NULL,
                poster_url TEXT,
                backdrop_url TEXT,
                status TEXT NOT NULL DEFAULT 'plan_to_watch',
                runtime_min INTEGER,
                airing_status TEXT,
                overview TEXT,
                year INTEGER,
                added_at TEXT NOT NULL DEFAULT (datetime('now')),
                watched_at TEXT,
                genres TEXT,
                source TEXT NOT NULL DEFAULT 'tvdb',
                UNIQUE(tvdb_id, type, source)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE episodes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                tvdb_episode_id INTEGER,
                season INTEGER NOT NULL,
                episode_num INTEGER NOT NULL,
                title TEXT,
                runtime_min INTEGER,
                watched INTEGER NOT NULL DEFAULT 0,
                watched_at TEXT,
                air_date TEXT,
                image_url TEXT,
                overview TEXT,
                UNIQUE(item_id, season, episode_num)
            )
            """.trimIndent()
        )
        // "Not interested" taps on a Trending/Similar suggestion card land here so the item
        // never comes back as a suggestion again - just a dismissal list, not tied to which
        // carousel it came from, since both draw from the same "things not in your library"
        // pool. Keyed on (tvdb_id, type, source) rather than (tvdb_id, type): a TVDB id and a
        // TMDB id can be the same number for two completely unrelated titles (see items.source),
        // so source has to be part of the key too or dismissing one could wrongly suppress the
        // other. No foreign key to items on purpose: this outlives an item that's never added.
        db.execSQL(
            """
            CREATE TABLE dismissed_suggestions (
                tvdb_id INTEGER NOT NULL,
                type TEXT NOT NULL,
                dismissed_at TEXT NOT NULL DEFAULT (datetime('now')),
                source TEXT NOT NULL DEFAULT 'tvdb',
                PRIMARY KEY (tvdb_id, type, source)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE season_artworks (
                item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                season INTEGER NOT NULL,
                backdrop_url TEXT,
                poster_url TEXT,
                PRIMARY KEY (item_id, season)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_episodes_item ON episodes(item_id)")
        db.execSQL("CREATE INDEX idx_season_artworks_item ON season_artworks(item_id)")
        db.execSQL("CREATE INDEX idx_items_status ON items(status)")
        // Covers the (type, status) filter used by getItems()/getLibrary() and by the up-to-date
        // sweep, so those don't fall back to a full table scan as the library grows.
        db.execSQL("CREATE INDEX idx_items_type_status ON items(type, status)")
    }

    private fun SQLiteDatabase.hasColumn(table: String, column: String): Boolean {
        rawQuery("PRAGMA table_info($table)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(1).equals(column, ignoreCase = true)) return true
            }
        }
        return false
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            if (!db.hasColumn("episodes", "image_url")) db.execSQL("ALTER TABLE episodes ADD COLUMN image_url TEXT")
            if (!db.hasColumn("episodes", "overview")) db.execSQL("ALTER TABLE episodes ADD COLUMN overview TEXT")
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_type_status ON items(type, status)")
        }
        if (oldVersion < 4) {
            if (!db.hasColumn("items", "watched_at")) db.execSQL("ALTER TABLE items ADD COLUMN watched_at TEXT")
            // Backfill: movies already marked completed have no recorded watch date. added_at
            // is the closest thing we have, same fallback LibraryScreen already uses elsewhere
            // (lastWatchedAt ?: addedAt) - better than leaving the stats charts empty for
            // existing users.
            db.execSQL(
                "UPDATE items SET watched_at = added_at WHERE type = 'movie' AND status = 'completed' AND watched_at IS NULL"
            )
        }
        if (oldVersion < 5) {
            // Genres are stored comma-joined (e.g. "Drama,Science Fiction") rather than a
            // separate table - there's no querying-by-genre locally, just display + a simple
            // frequency count for "similar shows", so a normalized table would be pure overhead.
            // Existing rows backfill lazily: the field fills in the next time a show is added or
            // refreshed (see Repository.addItem / refreshShow), not via a batch of network calls
            // here on every existing user's next app open.
            if (!db.hasColumn("items", "genres")) db.execSQL("ALTER TABLE items ADD COLUMN genres TEXT")
        }
        if (oldVersion < 6) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS dismissed_suggestions (
                    tvdb_id INTEGER PRIMARY KEY,
                    dismissed_at TEXT NOT NULL DEFAULT (datetime('now'))
                )
                """.trimIndent()
            )
        }
        if (oldVersion < 7) {
            // v6's dismissed_suggestions keyed on tvdb_id alone, which was fine while only shows
            // could be dismissed. Now that movies use the same table, ids can collide across the
            // two (TVDB's show/movie id spaces aren't related), so this rebuilds the table with
            // a composite (tvdb_id, type) key. Existing rows are all shows - nothing but shows
            // had a "not interested" button before this version - so they backfill as such.
            db.execSQL("DROP TABLE IF EXISTS dismissed_suggestions_v6")
            db.execSQL("ALTER TABLE dismissed_suggestions RENAME TO dismissed_suggestions_v6")
            db.execSQL(
                """
                CREATE TABLE dismissed_suggestions (
                    tvdb_id INTEGER NOT NULL,
                    type TEXT NOT NULL,
                    dismissed_at TEXT NOT NULL DEFAULT (datetime('now')),
                    PRIMARY KEY (tvdb_id, type)
                )
                """.trimIndent()
            )
            val hasType = db.hasColumn("dismissed_suggestions_v6", "type")
            if (hasType) {
                db.execSQL(
                    "INSERT OR IGNORE INTO dismissed_suggestions (tvdb_id, type, dismissed_at) " +
                        "SELECT tvdb_id, COALESCE(type, 'show'), dismissed_at FROM dismissed_suggestions_v6"
                )
            } else {
                db.execSQL(
                    "INSERT OR IGNORE INTO dismissed_suggestions (tvdb_id, type, dismissed_at) " +
                        "SELECT tvdb_id, 'show', dismissed_at FROM dismissed_suggestions_v6"
                )
            }
            db.execSQL("DROP TABLE dismissed_suggestions_v6")
        }
        if (oldVersion < 8) {
            // Build under temporary names first, copy data, drop old table, then rename into place
            // so SQLite never rewrites episodes' FK clause to point at a dropped table.
            db.execSQL("DROP TABLE IF EXISTS items_v8_new")
            db.execSQL(
                """
                CREATE TABLE items_v8_new (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    tvdb_id INTEGER NOT NULL,
                    type TEXT NOT NULL,
                    title TEXT NOT NULL,
                    poster_url TEXT,
                    status TEXT NOT NULL DEFAULT 'plan_to_watch',
                    runtime_min INTEGER,
                    airing_status TEXT,
                    overview TEXT,
                    year INTEGER,
                    added_at TEXT NOT NULL DEFAULT (datetime('now')),
                    watched_at TEXT,
                    genres TEXT,
                    source TEXT NOT NULL DEFAULT 'tvdb',
                    UNIQUE(tvdb_id, type, source)
                )
                """.trimIndent()
            )
            val sourceExpr = if (db.hasColumn("items", "source")) "COALESCE(source, 'tvdb')" else "'tvdb'"
            db.execSQL(
                """
                INSERT INTO items_v8_new
                    (id, tvdb_id, type, title, poster_url, status, runtime_min, airing_status,
                     overview, year, added_at, watched_at, genres, source)
                SELECT
                    id, tvdb_id, type, title, poster_url, status, runtime_min, airing_status,
                    overview, year, added_at, watched_at, genres, $sourceExpr
                FROM items
                """.trimIndent()
            )
            db.execSQL("DROP TABLE items")
            db.execSQL("ALTER TABLE items_v8_new RENAME TO items")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_status ON items(status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_type_status ON items(type, status)")

            db.execSQL("DROP TABLE IF EXISTS dismissed_suggestions_v8_new")
            db.execSQL(
                """
                CREATE TABLE dismissed_suggestions_v8_new (
                    tvdb_id INTEGER NOT NULL,
                    type TEXT NOT NULL,
                    dismissed_at TEXT NOT NULL DEFAULT (datetime('now')),
                    source TEXT NOT NULL DEFAULT 'tvdb',
                    PRIMARY KEY (tvdb_id, type, source)
                )
                """.trimIndent()
            )
            val dsSourceExpr = if (db.hasColumn("dismissed_suggestions", "source")) "COALESCE(source, 'tvdb')" else "'tvdb'"
            db.execSQL(
                "INSERT OR IGNORE INTO dismissed_suggestions_v8_new (tvdb_id, type, dismissed_at, source) " +
                    "SELECT tvdb_id, type, dismissed_at, $dsSourceExpr FROM dismissed_suggestions"
            )
            db.execSQL("DROP TABLE dismissed_suggestions")
            db.execSQL("ALTER TABLE dismissed_suggestions_v8_new RENAME TO dismissed_suggestions")
        }
        if (oldVersion < 9) {
            // Repairs real damage the old v8 migration could cause when items was renamed to
            // items_v7 before being dropped. Rebuilds both tables cleanly without ever renaming
            // the live parent table while episodes points to it, preserving backdrop_url if present.
            db.execSQL("DROP TABLE IF EXISTS items_repair")
            db.execSQL("DROP TABLE IF EXISTS episodes_repair")
            val hasBackdrop = db.hasColumn("items", "backdrop_url")
            db.execSQL(
                """
                CREATE TABLE items_repair (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    tvdb_id INTEGER NOT NULL,
                    type TEXT NOT NULL,
                    title TEXT NOT NULL,
                    poster_url TEXT,
                    ${if (hasBackdrop) "backdrop_url TEXT," else ""}
                    status TEXT NOT NULL DEFAULT 'plan_to_watch',
                    runtime_min INTEGER,
                    airing_status TEXT,
                    overview TEXT,
                    year INTEGER,
                    added_at TEXT NOT NULL DEFAULT (datetime('now')),
                    watched_at TEXT,
                    genres TEXT,
                    source TEXT NOT NULL DEFAULT 'tvdb',
                    UNIQUE(tvdb_id, type, source)
                )
                """.trimIndent()
            )
            val backdropCol = if (hasBackdrop) ", backdrop_url" else ""
            db.execSQL(
                """
                INSERT INTO items_repair
                    (id, tvdb_id, type, title, poster_url$backdropCol, status, runtime_min, airing_status,
                     overview, year, added_at, watched_at, genres, source)
                SELECT
                    id, tvdb_id, type, title, poster_url$backdropCol, status, runtime_min, airing_status,
                    overview, year, added_at, watched_at, genres, COALESCE(source, 'tvdb')
                FROM items
                """.trimIndent()
            )
            db.execSQL("DROP TABLE items")
            db.execSQL("ALTER TABLE items_repair RENAME TO items")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_status ON items(status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_items_type_status ON items(type, status)")

            db.execSQL(
                """
                CREATE TABLE episodes_repair (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                    tvdb_episode_id INTEGER,
                    season INTEGER NOT NULL,
                    episode_num INTEGER NOT NULL,
                    title TEXT,
                    runtime_min INTEGER,
                    watched INTEGER NOT NULL DEFAULT 0,
                    watched_at TEXT,
                    air_date TEXT,
                    image_url TEXT,
                    overview TEXT,
                    UNIQUE(item_id, season, episode_num)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO episodes_repair
                    (id, item_id, tvdb_episode_id, season, episode_num, title, runtime_min,
                     watched, watched_at, air_date, image_url, overview)
                SELECT
                    id, item_id, tvdb_episode_id, season, episode_num, title, runtime_min,
                    watched, watched_at, air_date, image_url, overview
                FROM episodes
                """.trimIndent()
            )
            db.execSQL("DROP TABLE episodes")
            db.execSQL("ALTER TABLE episodes_repair RENAME TO episodes")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_episodes_item ON episodes(item_id)")
        }
        if (oldVersion < 10) {
            if (!db.hasColumn("items", "backdrop_url")) {
                db.execSQL("ALTER TABLE items ADD COLUMN backdrop_url TEXT")
            }
        }
        if (oldVersion < 11) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS season_artworks (
                    item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                    season INTEGER NOT NULL,
                    backdrop_url TEXT,
                    poster_url TEXT,
                    PRIMARY KEY (item_id, season)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_season_artworks_item ON season_artworks(item_id)")
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        // Keep foreign keys OFF during onConfigure so onUpgrade's table rebuilds (DROP TABLE)
        // never trigger ON DELETE CASCADE on episodes or fail constraint checks inside the
        // upgrade transaction. Foreign keys are enabled in onOpen() once migrations complete.
        db.setForeignKeyConstraintsEnabled(false)
        // WAL lets a library read proceed without waiting behind an in-progress bulk write (e.g.
        // a TV Time import) - both otherwise serialize on the single connection SQLiteOpenHelper
        // hands out by default.
        db.enableWriteAheadLogging()
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.inTransaction()) {
            if (!db.isReadOnly) {
                db.setForeignKeyConstraintsEnabled(true)
            } else {
                db.execSQL("PRAGMA foreign_keys = ON")
            }
        }
    }

    /** Runs [block] inside a single SQLite transaction, so a batch of writes pays for one disk
     *  sync instead of one per statement. This is the single biggest lever against UI lag: every
     *  individual insert/update issued outside a transaction is its own implicit transaction in
     *  SQLite and fsyncs to disk before returning - harmless for a single row, ruinous in a loop
     *  over a season's or a whole show's worth of episodes. */
    private inline fun <T> transaction(block: () -> T): T {
        val database = writableDatabase
        database.beginTransaction()
        try {
            val result = block()
            database.setTransactionSuccessful()
            return result
        } finally {
            database.endTransaction()
        }
    }

    // ---------- items ----------

    fun insertOrUpdateItem(
        tvdbId: Long, type: String, title: String, posterUrl: String?, backdropUrl: String? = null, status: String,
        runtimeMin: Int?, airingStatus: String?, overview: String?, year: Int?, genresCsv: String? = null,
        source: String = "tvdb"
    ): Long = transaction {
        fun findExistingId(): Long? = readableDatabase.rawQuery(
            "SELECT id FROM items WHERE tvdb_id = ? AND type = ? AND source = ?",
            arrayOf(tvdbId.toString(), type, source)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

        val values = ContentValues().apply {
            put("tvdb_id", tvdbId)
            put("type", type)
            put("title", title)
            put("poster_url", posterUrl)
            if (backdropUrl != null) put("backdrop_url", backdropUrl)
            put("status", status)
            put("runtime_min", runtimeMin)
            put("airing_status", airingStatus)
            put("overview", overview)
            put("year", year)
            put("genres", genresCsv)
            put("source", source)
        }

        val existing = findExistingId()
        if (existing != null) {
            values.remove("status") // don't clobber an explicit user status choice on refresh
            writableDatabase.update("items", values, "id = ?", arrayOf(existing.toString()))
            existing
        } else {
            val inserted = writableDatabase.insert("items", null, values)
            if (inserted != -1L) {
                inserted
            } else {
                // Handle rare concurrent conflict by updating the existing row
                val racedId = findExistingId()
                if (racedId != null) {
                    values.remove("status")
                    writableDatabase.update("items", values, "id = ?", arrayOf(racedId.toString()))
                    racedId
                } else {
                    -1L
                }
            }
        }
    }

    fun updateItemMeta(id: Long, airingStatus: String?, overview: String?, year: Int?, genresCsv: String? = null) {
        val values = ContentValues().apply {
            put("airing_status", airingStatus)
            put("overview", overview)
            put("year", year)
            if (genresCsv != null) put("genres", genresCsv) // don't clobber existing genres on a refresh that came back empty
        }
        writableDatabase.update("items", values, "id = ?", arrayOf(id.toString()))
    }

    /** Backfills title/poster/overview for an item whose local record is missing them (e.g. added
     *  before the app stored this data, or a row that only ever got a bare title). Only touches
     *  the columns actually passed in, so it never clobbers a field TVDB happened not to return. */
    fun updateItemMedia(id: Long, title: String?, posterUrl: String?, backdropUrl: String? = null, overview: String?) {
        val values = ContentValues().apply {
            if (title != null) put("title", title)
            if (posterUrl != null) put("poster_url", posterUrl)
            if (backdropUrl != null) put("backdrop_url", backdropUrl)
            if (overview != null) put("overview", overview)
        }
        if (values.size() == 0) return
        writableDatabase.update("items", values, "id = ?", arrayOf(id.toString()))
    }

    /** Persists an on-device translation of an item's title/overview, so it only ever has to be
     *  translated once - the next time this item is opened, its title/overview are already
     *  English and AutoTranslator short-circuits on the language check. */
    fun updateItemTranslation(id: Long, title: String, overview: String?) {
        val values = ContentValues().apply {
            put("title", title)
            put("overview", overview)
        }
        writableDatabase.update("items", values, "id = ?", arrayOf(id.toString()))
    }

    fun updateItemStatus(id: Long, status: String) {
        val values = ContentValues().apply {
            put("status", status)
            // Mirrors how episode watched_at is stamped on watched=1 and cleared on watched=0 -
            // see setEpisodeWatched below. Only meaningful for movies (shows don't read this
            // column) but harmless to set unconditionally here.
            put("watched_at", if (status == "completed") nowUtc() else null)
        }
        writableDatabase.update("items", values, "id = ?", arrayOf(id.toString()))
    }

    fun deleteItem(id: Long) {
        writableDatabase.delete("items", "id = ?", arrayOf(id.toString()))
    }

    fun getItem(id: Long): Item? =
        readableDatabase.rawQuery("SELECT * FROM items WHERE id = ?", arrayOf(id.toString()))
            .use { c -> if (c.moveToFirst()) c.toItem() else null }

    fun getItemByTvdb(tvdbId: Long, type: String, source: String = "tvdb"): Item? =
        readableDatabase.rawQuery(
            "SELECT * FROM items WHERE tvdb_id = ? AND type = ? AND source = ?",
            arrayOf(tvdbId.toString(), type, source)
        ).use { c -> if (c.moveToFirst()) c.toItem() else null }

    /** All items, optionally filtered - mirrors GET /api/items, including the last_watched_at subquery. */
    fun getItems(status: String? = null, type: String? = null): List<Item> {
        val where = StringBuilder("1=1")
        val args = mutableListOf<String>()
        if (status != null) { where.append(" AND status = ?"); args.add(status) }
        if (type != null) { where.append(" AND type = ?"); args.add(type) }

        val sql = """
            SELECT items.*, (
                SELECT MAX(watched_at) FROM episodes WHERE episodes.item_id = items.id
            ) AS last_watched_at, (
                SELECT COUNT(*) FROM episodes WHERE episodes.item_id = items.id
            ) AS total_episodes, (
                SELECT COUNT(*) FROM episodes WHERE episodes.item_id = items.id AND watched = 1
            ) AS watched_episodes
            FROM items WHERE $where ORDER BY added_at DESC
        """.trimIndent()

        return readableDatabase.rawQuery(sql, args.toTypedArray()).use { c ->
            val list = mutableListOf<Item>()
            while (c.moveToNext()) list.add(c.toItem())
            list
        }
    }

    /** Bare-minimum projection for "similar shows": just enough to count genre frequency and
     *  know which TVDB shows to exclude from suggestions, without paying to hydrate posters,
     *  overviews, episodes, etc. for the whole library on every Search tab visit. */
    fun getLibraryGenreRows(): List<LibraryGenreRow> =
        readableDatabase.rawQuery("SELECT tvdb_id, type, genres, source FROM items", null).use { c ->
            val rows = mutableListOf<LibraryGenreRow>()
            while (c.moveToNext()) {
                rows.add(
                    LibraryGenreRow(
                        tvdbId = c.getLong(c.getColumnIndexOrThrow("tvdb_id")),
                        type = c.getString(c.getColumnIndexOrThrow("type")),
                        genres = c.getStringCol("genres")?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }
                            ?: emptyList(),
                        source = c.getStringCol("source") ?: "tvdb"
                    )
                )
            }
            rows
        }

    // ---------- dismissed suggestions ("not interested") ----------

    /** Records a "not interested" tap so [getDismissedIds] excludes it from every future
     *  Trending/Similar suggestion fetch, forever (until the user clears app data) - this is a
     *  deliberate, permanent signal, not a per-session hide. Keyed on (tvdb_id, type, source):
     *  a TVDB id and a TMDB id can be the same number for two unrelated titles (see
     *  items.source), so source has to be part of the key too. */
    fun dismissSuggestion(tvdbId: Long, type: String, source: String = "tvdb") {
        val values = ContentValues().apply {
            put("tvdb_id", tvdbId)
            put("type", type)
            put("source", source)
        }
        writableDatabase.insertWithOnConflict(
            "dismissed_suggestions", null, values, SQLiteDatabase.CONFLICT_IGNORE
        )
    }

    /** Returns (id, source) pairs rather than plain ids, since ids alone aren't unique across
     *  the two data sources - see [dismissSuggestion]. */
    fun getDismissedIds(type: String): Set<Pair<Long, String>> =
        readableDatabase.rawQuery(
            "SELECT tvdb_id, source FROM dismissed_suggestions WHERE type = ?", arrayOf(type)
        ).use { c ->
            val ids = mutableSetOf<Pair<Long, String>>()
            while (c.moveToNext()) ids.add(c.getLong(0) to (c.getStringOrNull(1) ?: "tvdb"))
            ids
        }

    // ---------- episodes ----------

    /** Upserts an entire show's episode list in one transaction. Replaces the old pattern of
     *  calling a single-row upsert per episode (a SELECT + INSERT/UPDATE - each its own fsync'd
     *  transaction - for every one of a show's episodes): here the existing rows are looked up
     *  once via a single query, and every write shares one commit. For a 100+ episode show this
     *  turns "add show" / "refresh show" / "import" from ~100-200 individual disk syncs into 1. */
    fun upsertEpisodes(itemId: Long, episodes: List<EpisodeDraft>) {
        if (episodes.isEmpty()) return
        transaction {
            val existingIds = readableDatabase.rawQuery(
                "SELECT season, episode_num, id FROM episodes WHERE item_id = ?",
                arrayOf(itemId.toString())
            ).use { c ->
                val map = HashMap<Pair<Int, Int>, Long>()
                while (c.moveToNext()) map[c.getInt(0) to c.getInt(1)] = c.getLong(2)
                map
            }
            val database = writableDatabase
            for (ep in episodes) {
                val values = ContentValues().apply {
                    put("item_id", itemId)
                    put("tvdb_episode_id", ep.tvdbEpisodeId)
                    put("season", ep.season)
                    put("episode_num", ep.episodeNum)
                    put("title", ep.title)
                    put("runtime_min", ep.runtimeMin)
                    put("air_date", ep.airDate)
                    put("image_url", ep.imageUrl)
                    put("overview", ep.overview)
                }
                val existingId = existingIds[ep.season to ep.episodeNum]
                if (existingId != null) {
                    // On an update, a null/blank incoming field means "the source didn't give us
                    // one this time", not "erase it" - dropping it from the update keeps whatever
                    // we already have (including a previously saved translation) instead of
                    // blanking it on every refresh.
                    for (key in values.keySet().toList()) {
                        val v = values.get(key)
                        if (v == null || (v is String && v.isBlank())) values.remove(key)
                    }
                    database.update("episodes", values, "id = ?", arrayOf(existingId.toString()))
                } else {
                    database.insert("episodes", null, values)
                }
            }
        }
    }

    fun updateEpisodeMedia(id: Long, imageUrl: String?, overview: String?) {
        val values = ContentValues().apply {
            put("image_url", imageUrl)
            put("overview", overview)
        }
        writableDatabase.update("episodes", values, "id = ?", arrayOf(id.toString()))
    }

    /** Persists an on-device translation of an episode's title/overview - the episode equivalent
     *  of [updateItemTranslation], so a re-opened episode doesn't get re-translated every time. */
    fun updateEpisodeTranslation(id: Long, title: String?, overview: String?) {
        val values = ContentValues().apply {
            put("title", title)
            put("overview", overview)
        }
        writableDatabase.update("episodes", values, "id = ?", arrayOf(id.toString()))
    }

    fun countEpisodes(itemId: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM episodes WHERE item_id = ?", arrayOf(itemId.toString()))
            .use { c -> c.moveToFirst(); c.getInt(0) }

    fun getEpisodes(itemId: Long): List<Episode> =
        readableDatabase.rawQuery(
            "SELECT * FROM episodes WHERE item_id = ? ORDER BY season, episode_num",
            arrayOf(itemId.toString())
        ).use { c ->
            val list = mutableListOf<Episode>()
            while (c.moveToNext()) list.add(c.toEpisode())
            list
        }

    fun getEpisode(id: Long): Episode? =
        readableDatabase.rawQuery("SELECT * FROM episodes WHERE id = ?", arrayOf(id.toString()))
            .use { c -> if (c.moveToFirst()) c.toEpisode() else null }

    fun setEpisodeWatched(id: Long, watched: Boolean) {
        val values = ContentValues().apply {
            put("watched", if (watched) 1 else 0)
            put("watched_at", if (watched) nowUtc() else null)
        }
        writableDatabase.update("episodes", values, "id = ?", arrayOf(id.toString()))
    }

    /** Sets watched=true with an explicit timestamp for a whole batch of episodes in one
     *  transaction, preserving each episode's original watch date instead of stamping "now" like
     *  setEpisodeWatched does - used by the TV Time importer, which otherwise would pay one fsync
     *  per imported episode. */
    fun setEpisodesWatchedAtBatch(entries: List<Pair<Long, String?>>) {
        if (entries.isEmpty()) return
        transaction {
            val database = writableDatabase
            for ((id, watchedAt) in entries) {
                val values = ContentValues().apply {
                    put("watched", 1)
                    put("watched_at", watchedAt ?: nowUtc())
                }
                database.update("episodes", values, "id = ?", arrayOf(id.toString()))
            }
        }
    }

    fun getEpisodeIdsForSeason(itemId: Long, season: Int): List<Long> =
        readableDatabase.rawQuery(
            "SELECT id FROM episodes WHERE item_id = ? AND season = ?",
            arrayOf(itemId.toString(), season.toString())
        ).use { c ->
            val list = mutableListOf<Long>()
            while (c.moveToNext()) list.add(c.getLong(0))
            list
        }

    /** Sets watched (and watched_at) for a whole set of episode ids in batched UPDATE statements
     *  wrapped in one transaction - chunked to stay well under SQLite's 999 bind-parameter limit. */
    fun setEpisodesWatchedBatch(ids: List<Long>, watched: Boolean) {
        if (ids.isEmpty()) return
        transaction {
            val values = ContentValues().apply {
                put("watched", if (watched) 1 else 0)
                put("watched_at", if (watched) nowUtc() else null)
            }
            for (chunk in ids.chunked(500)) {
                val placeholders = chunk.joinToString(",") { "?" }
                writableDatabase.update(
                    "episodes", values, "id IN ($placeholders)", chunk.map { it.toString() }.toTypedArray()
                )
            }
        }
    }

    /** Batch status update for a set of item ids in chunked statements/transaction - used by the
     *  up-to-date sweep, staying well under SQLite's 999 bind-parameter limit. */
    fun updateItemsStatusBatch(ids: List<Long>, status: String) {
        if (ids.isEmpty()) return
        transaction {
            for (chunk in ids.chunked(500)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = (listOf(status) + chunk.map { it.toString() }).toTypedArray()
                writableDatabase.execSQL("UPDATE items SET status = ? WHERE id IN ($placeholders)", args)
            }
        }
    }

    /** One row per (up-to-date show, episode): id, airing_status, watched, air_date - fetched via
     *  a single JOIN instead of one "get item" + one "get episodes" query per show. Used by the
     *  library-load "stale up_to_date" sweep, which previously issued 2 queries per up-to-date
     *  show on every single library load. */
    data class LibraryGenreRow(val tvdbId: Long, val type: String, val genres: List<String>, val source: String)

    data class UpToDateShowRow(val itemId: Long, val airingStatus: String?, val watched: Boolean, val airDate: String?)

    fun getUpToDateShowsData(): List<UpToDateShowRow> =
        readableDatabase.rawQuery(
            """
            SELECT items.id, items.airing_status, episodes.watched, episodes.air_date
            FROM items JOIN episodes ON episodes.item_id = items.id
            WHERE items.type = 'show' AND items.status = 'up_to_date'
            """.trimIndent(),
            null
        ).use { c ->
            val list = mutableListOf<UpToDateShowRow>()
            while (c.moveToNext()) {
                list.add(UpToDateShowRow(c.getLong(0), c.getStringOrNull(1), c.getInt(2) == 1, c.getStringOrNull(3)))
            }
            list
        }

    /** One row per "watching" show, used to force a show into Watch Next independent of watch
     *  recency (see [Repository.watchBucketOf]). The force only ever applies to a show that was
     *  fully caught up *before* its newest season - i.e. it has no unwatched-and-aired episode in
     *  any earlier season - AND whose newest season is still actively releasing (has a
     *  not-yet-aired episode still to come). A show that already has older backlog debt is never
     *  forced by this regardless of what its newest season is doing.
     *
     *  The force is one-directional: it only ever pulls a show INTO Watch Next early. It never
     *  pushes a show INTO Backlog early. The moment the newest season finishes airing (no more
     *  not-yet-aired episodes), [forcedBucket] goes back to null and the show falls through to the
     *  plain watch-recency check in [Repository.watchBucketOf] - same as any other show, so a show
     *  tracked within [WATCH_BUCKET_DAYS] days still lands in Watch Next regardless of whether its
     *  season finale has aired yet.
     *   - [forcedBucket]: "next_episode" when caught up before the newest season AND that season
     *     has both a released-but-unwatched episode and a not-yet-aired one; null otherwise.
     *   - [latestUnwatchedAirDate]: air date of the most recent released-but-unwatched episode,
     *     used to sort Backlog by freshness so a show whose season just finished airing (unwatched)
     *     lands above shows that have been stale for a while, even if neither has been opened
     *     recently. Only populated when the show was caught up before its newest season - i.e. the
     *     same eligibility as [forcedBucket] above. A show that already had older backlog debt gets
     *     null here even if a new season is airing/aired for it, so that new season never bumps its
     *     position in the Backlog sort; it stays ordered purely by last-tracked date, same as if the
     *     new season didn't exist.
     *  [today] must be "yyyy-MM-dd" in the same local calendar used by [hasAired], so a season is
     *  never considered "still airing" or an episode "unwatched-and-released" by a different
     *  definition of "today" than the rest of the app uses. */
    data class WatchingBucketRow(val itemId: Long, val forcedBucket: String?, val latestUnwatchedAirDate: String?)

    fun getWatchingShowsBucketData(today: String): List<WatchingBucketRow> =
        readableDatabase.rawQuery(
            """
            SELECT
                items.id,
                (
                    NOT EXISTS(
                        SELECT 1 FROM episodes e
                        WHERE e.item_id = items.id
                            AND e.season < (SELECT MAX(season) FROM episodes WHERE item_id = items.id)
                            AND e.watched = 0 AND e.air_date IS NOT NULL AND e.air_date <= ?
                    )
                ) AS caught_up_before_newest_season,
                (
                    EXISTS(
                        SELECT 1 FROM episodes e
                        WHERE e.item_id = items.id
                            AND e.season = (SELECT MAX(season) FROM episodes WHERE item_id = items.id)
                            AND e.watched = 0 AND e.air_date IS NOT NULL AND e.air_date <= ?
                    )
                ) AS newest_season_has_unwatched_aired,
                (
                    EXISTS(
                        SELECT 1 FROM episodes e
                        WHERE e.item_id = items.id
                            AND e.season = (SELECT MAX(season) FROM episodes WHERE item_id = items.id)
                            AND (e.air_date IS NULL OR e.air_date > ?)
                    )
                ) AS newest_season_still_airing,
                (
                    SELECT MAX(air_date) FROM episodes
                    WHERE item_id = items.id AND watched = 0 AND air_date IS NOT NULL AND air_date <= ?
                ) AS latest_unwatched_air_date
            FROM items
            WHERE items.type = 'show' AND items.status = 'watching'
            """.trimIndent(),
            arrayOf(today, today, today, today)
        ).use { c ->
            val list = mutableListOf<WatchingBucketRow>()
            while (c.moveToNext()) {
                val caughtUpBeforeNewestSeason = c.getInt(1) == 1
                val newestSeasonHasUnwatchedAired = c.getInt(2) == 1
                val newestSeasonStillAiring = c.getInt(3) == 1
                val forcedBucket =
                    if (caughtUpBeforeNewestSeason && newestSeasonHasUnwatchedAired && newestSeasonStillAiring) {
                        "next_episode"
                    } else {
                        null
                    }
                list.add(
                    WatchingBucketRow(
                        itemId = c.getLong(0),
                        forcedBucket = forcedBucket,
                        // Only a freshness signal for shows caught up before their newest season -
                        // otherwise a new season airing for an already-backlogged show would bump
                        // it in the Backlog sort, which it shouldn't.
                        latestUnwatchedAirDate = if (caughtUpBeforeNewestSeason) c.getStringOrNull(4) else null
                    )
                )
            }
            list
        }

    fun getEpisodesForStatus(itemId: Long): List<Pair<Boolean, String?>> =
        readableDatabase.rawQuery(
            "SELECT watched, air_date FROM episodes WHERE item_id = ?",
            arrayOf(itemId.toString())
        ).use { c ->
            val list = mutableListOf<Pair<Boolean, String?>>()
            while (c.moveToNext()) {
                list.add((c.getInt(0) == 1) to c.getStringOrNull(1))
            }
            list
        }

    // ---------- season artworks ----------

    fun upsertSeasonBanners(itemId: Long, banners: List<SeasonBanner>) {
        if (banners.isEmpty()) return
        transaction {
            val existingBySeason = readableDatabase.rawQuery(
                "SELECT season, backdrop_url, poster_url FROM season_artworks WHERE item_id = ?",
                arrayOf(itemId.toString())
            ).use { c ->
                val map = HashMap<Int, Pair<String?, String?>>()
                while (c.moveToNext()) {
                    map[c.getInt(0)] = c.getStringOrNull(1) to c.getStringOrNull(2)
                }
                map
            }
            val database = writableDatabase
            for (b in banners) {
                if (b.season <= 0 || !b.hasArtwork) continue
                val existing = existingBySeason[b.season]
                val backdrop = b.backdropUrl?.takeIf { it.isNotBlank() } ?: existing?.first
                val poster = b.posterUrl?.takeIf { it.isNotBlank() } ?: existing?.second
                if (backdrop.isNullOrBlank() && poster.isNullOrBlank()) continue
                val values = ContentValues().apply {
                    put("item_id", itemId)
                    put("season", b.season)
                    put("backdrop_url", backdrop)
                    put("poster_url", poster)
                }
                if (existing != null) {
                    database.update(
                        "season_artworks",
                        values,
                        "item_id = ? AND season = ?",
                        arrayOf(itemId.toString(), b.season.toString())
                    )
                } else {
                    database.insertWithOnConflict(
                        "season_artworks",
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                existingBySeason[b.season] = backdrop to poster
            }
        }
    }

    fun getSeasonBanners(itemId: Long): Map<Int, SeasonBanner> =
        readableDatabase.rawQuery(
            "SELECT season, backdrop_url, poster_url FROM season_artworks WHERE item_id = ? ORDER BY season",
            arrayOf(itemId.toString())
        ).use { c ->
            val map = LinkedHashMap<Int, SeasonBanner>()
            while (c.moveToNext()) {
                val season = c.getInt(0)
                val backdrop = c.getStringOrNull(1)?.takeIf { it.isNotBlank() }
                val poster = c.getStringOrNull(2)?.takeIf { it.isNotBlank() }
                if (backdrop != null || poster != null) {
                    map[season] = SeasonBanner(season = season, backdropUrl = backdrop, posterUrl = poster)
                }
            }
            map
        }

    /** Returns the season poster URL for each show's currently tracked season (first season with
     *  an unwatched episode, or the latest season if all episodes are watched). */
    fun getTrackedSeasonPosters(): Map<Long, String> {
        val sql = """
            SELECT s.item_id, s.poster_url
            FROM season_artworks s
            INNER JOIN (
                SELECT e.item_id,
                       COALESCE(
                           MIN(CASE WHEN e.watched = 0 THEN e.season END),
                           MAX(e.season)
                       ) AS active_season
                FROM episodes e
                INNER JOIN items i ON i.id = e.item_id
                WHERE i.type = 'show' AND e.season > 0
                GROUP BY e.item_id
            ) t ON s.item_id = t.item_id AND s.season = t.active_season
            WHERE s.poster_url IS NOT NULL AND s.poster_url != ''
        """.trimIndent()
        return readableDatabase.rawQuery(sql, null).use { c ->
            val map = HashMap<Long, String>()
            while (c.moveToNext()) {
                val itemId = c.getLong(0)
                val poster = c.getStringOrNull(1)?.takeIf { it.isNotBlank() } ?: continue
                map[itemId] = poster
            }
            map
        }
    }

    // ---------- stats ----------

    fun getStats(): Stats {
        fun count(sql: String, vararg args: String): Int =
            readableDatabase.rawQuery(sql, args).use { c -> c.moveToFirst(); c.getInt(0) }
        fun sum(sql: String, vararg args: String): Int =
            readableDatabase.rawQuery(sql, args).use { c -> c.moveToFirst(); c.getInt(0) }

        return Stats(
            moviesWatched = count("SELECT COUNT(*) FROM items WHERE type='movie' AND status='completed'"),
            showsCompleted = count("SELECT COUNT(*) FROM items WHERE type='show' AND status='completed'"),
            episodesWatched = count("SELECT COUNT(*) FROM episodes WHERE watched = 1"),
            tvMinutes = sum("SELECT COALESCE(SUM(runtime_min), 0) FROM episodes WHERE watched = 1"),
            movieMinutes = sum("SELECT COALESCE(SUM(runtime_min), 0) FROM items WHERE type='movie' AND status='completed'")
        )
    }

    /** Episode watch counts bucketed by calendar week (Mon-Sun, UTC) for the last [weeks] weeks,
     *  oldest first, ending with the current (possibly partial) week. Weeks with no watched
     *  episodes are included with a count of 0 so callers can render a fixed-width chart. */
    fun getEpisodesPerWeek(weeks: Int = 12): List<WeeklyEpisodeCount> {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val cal = java.util.Calendar.getInstance(utc)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        // Snap back to the Monday of the current week - Calendar.DAY_OF_WEEK is locale-relative,
        // so this walks back day-by-day rather than relying on firstDayOfWeek/WEEK_OF_YEAR math.
        while (cal.get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.MONDAY) {
            cal.add(java.util.Calendar.DAY_OF_MONTH, -1)
        }
        cal.add(java.util.Calendar.DAY_OF_MONTH, -7 * (weeks - 1))

        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = utc }
        val sqlFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = utc }

        val boundaries = mutableListOf<java.util.Date>()
        repeat(weeks + 1) {
            boundaries.add(cal.time)
            cal.add(java.util.Calendar.DAY_OF_MONTH, 7)
        }

        return (0 until weeks).map { i ->
            val from = sqlFormat.format(boundaries[i])
            val to = sqlFormat.format(boundaries[i + 1])
            val count = readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM episodes WHERE watched = 1 AND watched_at >= ? AND watched_at < ?",
                arrayOf(from, to)
            ).use { c -> c.moveToFirst(); c.getInt(0) }
            WeeklyEpisodeCount(dateFormat.format(boundaries[i]), count)
        }
    }

    /** Episode watch counts bucketed by calendar month (UTC) for the last [months] months,
     *  oldest first, ending with the current (possibly partial) month. Months with no watched
     *  episodes are included with a count of 0 so callers can render a fixed-width chart. */
    fun getEpisodesPerMonth(months: Int = 12): List<MonthlyEpisodeCount> {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val cal = java.util.Calendar.getInstance(utc)
        cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        cal.add(java.util.Calendar.MONTH, -(months - 1))

        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = utc }
        val sqlFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = utc }

        val boundaries = mutableListOf<java.util.Date>()
        repeat(months + 1) {
            boundaries.add(cal.time)
            cal.add(java.util.Calendar.MONTH, 1)
        }

        return (0 until months).map { i ->
            val from = sqlFormat.format(boundaries[i])
            val to = sqlFormat.format(boundaries[i + 1])
            val count = readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM episodes WHERE watched = 1 AND watched_at >= ? AND watched_at < ?",
                arrayOf(from, to)
            ).use { c -> c.moveToFirst(); c.getInt(0) }
            MonthlyEpisodeCount(dateFormat.format(boundaries[i]), count)
        }
    }

    /** Average episodes watched per week, based on every episode watched in the last [weeks]
     *  weeks (default 12), regardless of the current status of the show it belongs to, divided
     *  by the exact number of weeks in that window.
     *
     *  Deliberately NOT scoped to only currently-tracked shows: this average is meant to reflect
     *  overall watching pace, and feeds the "estimated date of catch up" together with
     *  [getRemainingEpisodesToWatch] - which IS scoped to your active backlog. The average is
     *  "how fast you watch"; the remaining count is "what's left to watch". */
    /** Average episodes watched per week over the last [weeks] completed weeks (default 12),
     *  falling back to the current week only if there is no completed-week watch history yet.
     *  Anchoring to completed weeks keeps the weekly pace steady within the current week so
     *  normal daily tracking doesn't artificially inflate the average mid-week. */
    fun getAverageEpisodesPerWeek(weeks: Int = 12): Double =
        queryAveragePerWeek("episodes", "watched = 1", weeks)

    private fun queryAveragePerWeek(table: String, whereClause: String, weeks: Int): Double {
        if (weeks <= 0) return 0.0
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val sqlFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = utc }

        val weekStartCal = java.util.Calendar.getInstance(utc).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            while (get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.MONDAY) {
                add(java.util.Calendar.DAY_OF_MONTH, -1)
            }
        }
        val completedTo = weekStartCal.time
        val completedFromCal = (weekStartCal.clone() as java.util.Calendar).apply {
            add(java.util.Calendar.WEEK_OF_YEAR, -weeks)
        }
        val completedFrom = completedFromCal.time

        var count = 0
        var earliestStr: String? = null
        readableDatabase.rawQuery(
            "SELECT COUNT(*), MIN(watched_at) FROM $table WHERE $whereClause AND watched_at >= ? AND watched_at < ?",
            arrayOf(sqlFormat.format(completedFrom), sqlFormat.format(completedTo))
        ).use { c ->
            if (c.moveToFirst()) {
                count = c.getInt(0)
                earliestStr = c.getStringOrNull(1)
            }
        }
        if (count > 0) {
            val earliestTime = earliestStr?.let { runCatching { sqlFormat.parse(it) }.getOrNull() }
            val elapsedWeeks = if (earliestTime != null) {
                val diffDays = (completedTo.time - earliestTime.time).toDouble() / (1000.0 * 60 * 60 * 24)
                (diffDays / 7.0).coerceIn(1.0, weeks.toDouble())
            } else {
                weeks.toDouble()
            }
            return count / elapsedWeeks
        }

        // Brand-new tracker with no completed-week history yet: use current week's count as 1 week.
        val nowPlus1s = java.util.Calendar.getInstance(utc).apply { add(java.util.Calendar.SECOND, 1) }.time
        val currentCount = readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $table WHERE $whereClause AND watched_at >= ? AND watched_at < ?",
            arrayOf(sqlFormat.format(completedTo), sqlFormat.format(nowPlus1s))
        ).use { c -> c.moveToFirst(); c.getInt(0) }
        return currentCount.toDouble()
    }

    /** Unwatched, already-aired episodes (excluding specials) across shows still being actively
     *  tracked (watching, up to date, or plan to watch) - excludes completed shows, dropped shows,
     *  and future/TBA episodes that haven't aired yet. */
    fun getRemainingEpisodesToWatch(today: String): Int {
        val sql = """
            SELECT COUNT(*) FROM episodes e
            JOIN items i ON i.id = e.item_id
            WHERE e.watched = 0
              AND e.season > 0
              AND e.air_date IS NOT NULL AND e.air_date != '' AND e.air_date <= ?
              AND i.type = 'show'
              AND i.status IN ('watching', 'up_to_date', 'plan_to_watch')
        """.trimIndent()
        return readableDatabase.rawQuery(sql, arrayOf(today)).use { c -> c.moveToFirst(); c.getInt(0) }
    }

    // ---------- movie stats ----------
    // Mirrors the episode stats above exactly, one movie counting the same as one episode:
    // items.watched_at (set in updateItemStatus) stands in for episodes.watched_at, and a
    // completed movie stands in for a watched episode.

    /** Movies watched counts bucketed by calendar week (Mon-Sun, UTC) for the last [weeks]
     *  weeks, oldest first, ending with the current (possibly partial) week. Weeks with no
     *  watched movies are included with a count of 0 so callers can render a fixed-width chart. */
    fun getMoviesPerWeek(weeks: Int = 12): List<WeeklyEpisodeCount> {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val cal = java.util.Calendar.getInstance(utc)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        while (cal.get(java.util.Calendar.DAY_OF_WEEK) != java.util.Calendar.MONDAY) {
            cal.add(java.util.Calendar.DAY_OF_MONTH, -1)
        }
        cal.add(java.util.Calendar.DAY_OF_MONTH, -7 * (weeks - 1))

        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = utc }
        val sqlFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = utc }

        val boundaries = mutableListOf<java.util.Date>()
        repeat(weeks + 1) {
            boundaries.add(cal.time)
            cal.add(java.util.Calendar.DAY_OF_MONTH, 7)
        }

        return (0 until weeks).map { i ->
            val from = sqlFormat.format(boundaries[i])
            val to = sqlFormat.format(boundaries[i + 1])
            val count = readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM items WHERE type = 'movie' AND status = 'completed' AND watched_at >= ? AND watched_at < ?",
                arrayOf(from, to)
            ).use { c -> c.moveToFirst(); c.getInt(0) }
            WeeklyEpisodeCount(dateFormat.format(boundaries[i]), count)
        }
    }

    /** Movies watched counts bucketed by calendar month (UTC) for the last [months] months,
     *  oldest first, ending with the current (possibly partial) month. Months with no watched
     *  movies are included with a count of 0 so callers can render a fixed-width chart. */
    fun getMoviesPerMonth(months: Int = 12): List<MonthlyEpisodeCount> {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val cal = java.util.Calendar.getInstance(utc)
        cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        cal.add(java.util.Calendar.MONTH, -(months - 1))

        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = utc }
        val sqlFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = utc }

        val boundaries = mutableListOf<java.util.Date>()
        repeat(months + 1) {
            boundaries.add(cal.time)
            cal.add(java.util.Calendar.MONTH, 1)
        }

        return (0 until months).map { i ->
            val from = sqlFormat.format(boundaries[i])
            val to = sqlFormat.format(boundaries[i + 1])
            val count = readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM items WHERE type = 'movie' AND status = 'completed' AND watched_at >= ? AND watched_at < ?",
                arrayOf(from, to)
            ).use { c -> c.moveToFirst(); c.getInt(0) }
            MonthlyEpisodeCount(dateFormat.format(boundaries[i]), count)
        }
    }

    /** Average movies watched per week, based on every movie completed in the last [weeks]
     *  weeks (default 24), divided by the exact number of weeks in that window. Same
     *  "how fast you watch" role as [getAverageEpisodesPerWeek], paired with
     *  [getRemainingMoviesToWatch] for the catch-up estimate. */
    fun getAverageMoviesPerWeek(weeks: Int = 24): Double =
        queryAveragePerWeek("items", "type = 'movie' AND status = 'completed'", weeks)

    /** Movies still on the plan-to-watch list - the movie equivalent of
     *  [getRemainingEpisodesToWatch]'s active backlog (movies have no "watching"/"up to date"
     *  state, so plan_to_watch is the whole remaining backlog). */
    fun getRemainingMoviesToWatch(): Int {
        val sql = "SELECT COUNT(*) FROM items WHERE type = 'movie' AND status = 'plan_to_watch'"
        return readableDatabase.rawQuery(sql, null).use { c -> c.moveToFirst(); c.getInt(0) }
    }

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: AppDatabase(context.applicationContext).also { instance = it }
            }
    }
}

// SimpleDateFormat isn't thread-safe, so this is a ThreadLocal rather than a shared instance -
// still avoids allocating + reparsing a new formatter on every single watched-episode write.
private val utcFormat = object : ThreadLocal<java.text.SimpleDateFormat>() {
    override fun initialValue(): java.text.SimpleDateFormat =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
}

private fun nowUtc(): String = utcFormat.get()!!.format(java.util.Date())

private fun Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)
private fun Cursor.getIntOrNull(colName: String): Int? {
    val i = getColumnIndex(colName)
    return if (i < 0 || isNull(i)) null else getInt(i)
}
private fun Cursor.getLongOrNull(colName: String): Long? {
    val i = getColumnIndex(colName)
    return if (i < 0 || isNull(i)) null else getLong(i)
}
private fun Cursor.getStringCol(colName: String): String? {
    val i = getColumnIndex(colName)
    return if (i < 0 || isNull(i)) null else getString(i)
}

private fun Cursor.toItem(): Item = Item(
    id = getLong(getColumnIndexOrThrow("id")),
    tvdbId = getLong(getColumnIndexOrThrow("tvdb_id")),
    type = getString(getColumnIndexOrThrow("type")),
    title = getString(getColumnIndexOrThrow("title")),
    posterUrl = getStringCol("poster_url"),
    backdropUrl = getStringCol("backdrop_url"),
    status = getString(getColumnIndexOrThrow("status")),
    runtimeMin = getIntOrNull("runtime_min"),
    airingStatus = getStringCol("airing_status"),
    overview = getStringCol("overview"),
    year = getIntOrNull("year"),
    addedAt = getString(getColumnIndexOrThrow("added_at")),
    lastWatchedAt = getStringCol("last_watched_at"),
    watchedEpisodes = getIntOrNull("watched_episodes") ?: 0,
    totalEpisodes = getIntOrNull("total_episodes") ?: 0,
    genres = getStringCol("genres")?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList(),
    source = getStringCol("source") ?: "tvdb"
)

private fun Cursor.toEpisode(): Episode = Episode(
    id = getLong(getColumnIndexOrThrow("id")),
    itemId = getLong(getColumnIndexOrThrow("item_id")),
    tvdbEpisodeId = getLongOrNull("tvdb_episode_id"),
    season = getInt(getColumnIndexOrThrow("season")),
    episodeNum = getInt(getColumnIndexOrThrow("episode_num")),
    title = getStringCol("title"),
    runtimeMin = getIntOrNull("runtime_min"),
    watched = getInt(getColumnIndexOrThrow("watched")) == 1,
    watchedAt = getStringCol("watched_at"),
    airDate = getStringCol("air_date"),
    imageUrl = getStringCol("image_url"),
    overview = getStringCol("overview")
)
