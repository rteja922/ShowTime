package com.watchtracker.app.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("watch_tracker_prefs", Context.MODE_PRIVATE)

    var tvdbApiKey: String?
        get() = sp.getString(KEY_API, null)
        set(value) = sp.edit().putString(KEY_API, value).apply()

    /** Optional - TMDB is used purely as a fallback wherever TVDB comes up empty (search,
     *  suggestions, adding an item TVDB doesn't have - see Repository.kt). The app works fine
     *  TVDB-only if this is never set. */
    var tmdbApiKey: String?
        get() = sp.getString(KEY_TMDB_API, null)
        set(value) = sp.edit().putString(KEY_TMDB_API, value).apply()

    /** Epoch millis of the last time the weekly episode check ran (manually or via
     *  [com.watchtracker.app.data.EpisodeCheckWorker]), or 0 if it's never run. */
    var lastEpisodeCheckAt: Long
        get() = sp.getLong(KEY_LAST_EPISODE_CHECK, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_EPISODE_CHECK, value).apply()

    /** Whether the automatic-export background job (see AutoExportWorker) is turned on. Only
     *  meaningful once [autoExportFolderUri] is also set - the Profile screen only lets this be
     *  turned on together with picking a folder. */
    var autoExportEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_EXPORT_ENABLED, false)
        set(value) = sp.edit().putBoolean(KEY_AUTO_EXPORT_ENABLED, value).apply()

    /** String form of the SAF tree Uri the user picked to auto-export into (persisted
     *  read/write permission taken at pick time - see AppViewModel.setAutoExportFolder), or null
     *  if none has been picked yet. */
    var autoExportFolderUri: String?
        get() = sp.getString(KEY_AUTO_EXPORT_FOLDER, null)
        set(value) = sp.edit().putString(KEY_AUTO_EXPORT_FOLDER, value).apply()

    /** Epoch millis of the last successful automatic export, or 0 if one hasn't run yet. */
    var lastAutoExportAt: Long
        get() = sp.getLong(KEY_LAST_AUTO_EXPORT, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_AUTO_EXPORT, value).apply()

    companion object {
        private const val KEY_API = "tvdb_api_key"
        private const val KEY_TMDB_API = "tmdb_api_key"
        private const val KEY_LAST_EPISODE_CHECK = "last_episode_check_at"
        private const val KEY_AUTO_EXPORT_ENABLED = "auto_export_enabled"
        private const val KEY_AUTO_EXPORT_FOLDER = "auto_export_folder_uri"
        private const val KEY_LAST_AUTO_EXPORT = "last_auto_export_at"
    }
}
