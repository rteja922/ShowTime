package com.watchtracker.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.watchtracker.app.data.AutoExportScheduler
import com.watchtracker.app.data.EpisodeCheckWorker
import java.util.concurrent.TimeUnit

/**
 * Sets up the weekly "check for new episodes" background job. Scheduling lives here (rather
 * than in MainActivity/AppViewModel) so it's registered exactly once per install and keeps
 * running on WorkManager's own schedule even if the app is killed or not opened for a while -
 * it doesn't depend on MainActivity ever having been launched again.
 */
class WatchTrackerApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        try {
            scheduleWeeklyEpisodeCheck()
        } catch (_: Exception) {
        }
        // No-op if the user never turned auto-export on; otherwise resumes it across app/process
        // restarts using whatever folder was picked last session (see data/AutoExportWorker.kt).
        try {
            AutoExportScheduler.reschedule(this)
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            EpisodeCheckWorker.CHANNEL_ID,
            "New episodes",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Lets you know when shows you're tracking have new episodes out"
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun scheduleWeeklyEpisodeCheck() {
        val request = PeriodicWorkRequestBuilder<EpisodeCheckWorker>(7, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        // KEEP: if this work is already scheduled, leave its existing 7-day cycle alone rather
        // than resetting the timer every time the app process starts.
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            EpisodeCheckWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
