package com.watchtracker.app.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * (Re)schedules or cancels the weekly [AutoExportWorker] job. Called from
 * WatchTrackerApplication.onCreate (so a job enabled in a previous session keeps running even if
 * the app isn't opened for a while) and from AppViewModel whenever the user flips the Profile
 * screen's auto-export toggle or picks a new folder.
 */
object AutoExportScheduler {

    fun reschedule(context: Context) {
        val prefs = Prefs(context)
        if (prefs.autoExportEnabled && !prefs.autoExportFolderUri.isNullOrBlank()) {
            val request = PeriodicWorkRequestBuilder<AutoExportWorker>(7, TimeUnit.DAYS).build()
            // UPDATE: a folder change should take effect on the next run rather than waiting out
            // whatever's left of the old cycle.
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                AutoExportWorker.WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
            )
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(AutoExportWorker.WORK_NAME)
        }
    }
}

/**
 * Runs on whatever cadence [AutoExportScheduler] set it up with (scheduled from
 * WatchTrackerApplication and re-scheduled from AppViewModel whenever the user changes the
 * setting on the Profile screen) and writes a fresh TV-Time-shaped export .zip (see
 * TvTimeExport.kt / Repository.exportTvTimeGdpr) into the folder the user picked via SAF.
 *
 * Files are never overwritten - each run gets its own timestamped name - so a bad or interrupted
 * run never clobbers a previous good backup; the user (or their OS's own folder-size limits) is
 * left to prune old ones.
 */
class AutoExportWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        if (!prefs.autoExportEnabled) return Result.success() // turned off since this was scheduled
        val folderUriString = prefs.autoExportFolderUri ?: return Result.success() // no folder picked

        return try {
            val folderUri = Uri.parse(folderUriString)
            val folder = DocumentFile.fromTreeUri(applicationContext, folderUri)
                ?: return Result.failure()
            if (!folder.exists() || !folder.canWrite()) {
                // Folder was deleted, or its grant was revoked (e.g. SD card removed) - retrying
                // won't help until the user picks a new one from the Profile screen.
                return Result.failure()
            }

            val db = AppDatabase.getInstance(applicationContext)
            val tvdb = TvdbClient { prefs.tvdbApiKey }
            val tmdb = TmdbClient { prefs.tmdbApiKey }
            val repo = Repository(db, tvdb, tmdb)
            val (bytes, _) = repo.exportTvTimeGdpr()

            val timestamp = SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date())
            val filename = "watchtracker-export-$timestamp.zip"
            val file = folder.createFile("application/zip", filename)
                ?: return Result.retry()
            applicationContext.contentResolver.openOutputStream(file.uri)?.use { out ->
                out.write(bytes)
            } ?: return Result.retry()

            prefs.lastAutoExportAt = System.currentTimeMillis()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "auto_export"
    }
}
