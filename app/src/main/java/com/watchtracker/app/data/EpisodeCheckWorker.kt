package com.watchtracker.app.data

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.watchtracker.app.MainActivity

/**
 * Runs weekly (scheduled from WatchTrackerApplication) and pulls the latest episode list from
 * TVDB for every show currently sitting in the Library screen's "Watch Next", "Backlog" or
 * "Up To Date" banners - i.e. every show with status "watching" or "up_to_date". Shows that are
 * "plan_to_watch", "completed" or "dropped" are left alone, same as the manual per-show refresh
 * button on the item detail screen.
 *
 * New episodes are simply upserted into the local DB via [Repository.refreshShow] - the existing
 * status/bucket logic already run there sorts each show into the right banner next time the
 * Library screen loads, exactly as if the user had hit refresh on every tracked show by hand.
 * Can also be run on demand (see AppViewModel.checkForNewEpisodesNow) so the user isn't stuck
 * waiting up to 7 days to see it work.
 */
class EpisodeCheckWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        if (prefs.tvdbApiKey.isNullOrBlank()) return Result.success() // nothing to check against yet

        val db = AppDatabase.getInstance(applicationContext)
        val tvdb = TvdbClient { prefs.tvdbApiKey }
        val tmdb = TmdbClient { prefs.tmdbApiKey }
        val repo = Repository(db, tvdb, tmdb)

        // "watching" covers both Watch Next and Backlog (they're the same status, split into two
        // banners client-side by recency in LibraryScreen.kt); "up_to_date" is the third banner.
        val shows = db.getItems(status = "watching", type = "show") +
            db.getItems(status = "up_to_date", type = "show")

        var newEpisodeTotal = 0
        var showsWithNewEpisodes = 0
        var succeededCount = 0
        var anyFailures = false

        for (show in shows) {
            try {
                val newCount = repo.refreshShow(show.id)
                succeededCount++
                if (newCount > 0) {
                    newEpisodeTotal += newCount
                    showsWithNewEpisodes++
                }
            } catch (e: Exception) {
                anyFailures = true // one show's network hiccup shouldn't block the rest
            }
        }

        prefs.lastEpisodeCheckAt = System.currentTimeMillis()
        if (newEpisodeTotal > 0) {
            notifyNewEpisodes(newEpisodeTotal, showsWithNewEpisodes)
        }

        // Retry later only if literally every show failed and there was actually something to
        // check - likely a connectivity blip. Otherwise (including "nothing new this week") this
        // run is done; WorkManager will fire the next one in 7 days regardless.
        val allFailed = shows.isNotEmpty() && anyFailures && succeededCount == 0
        return if (allFailed) Result.retry() else Result.success()
    }

    private fun notifyNewEpisodes(episodeCount: Int, showCount: Int) {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            return // user never granted (or declined) notification permission - fail silently
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val episodeWord = if (episodeCount == 1) "episode" else "episodes"
        val showWord = if (showCount == 1) "show" else "shows"
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("New episodes are out")
            .setContentText("$episodeCount new $episodeWord across $showCount $showWord you're tracking")
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Permission revoked between the check above and here - nothing more to do.
        }
    }

    companion object {
        const val CHANNEL_ID = "new_episodes"
        const val WORK_NAME = "weekly_episode_check"
        private const val NOTIFICATION_ID = 1001
    }
}
