package com.watchtracker.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.watchtracker.app.ui.AppViewModel
import com.watchtracker.app.ui.WatchTrackerApp
import com.watchtracker.app.ui.theme.Background
import com.watchtracker.app.ui.theme.WatchTrackerTheme

/**
 * Everything lives on-device: TVDB is called directly (see data/TvdbClient.kt) and the
 * library is stored in a local SQLite database (see data/AppDatabase.kt). There is no
 * server dependency at all - this app works anywhere with internet access.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels { AppViewModel.factory(application) }

    // No-op callback - whatever the user picks, the weekly episode check (see
    // WatchTrackerApplication/EpisodeCheckWorker) just skips the notification if this was denied.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        setContent {
            WatchTrackerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Background) {
                    WatchTrackerApp(viewModel)
                }
            }
        }
    }

    /** Only relevant on API 33+ (POST_NOTIFICATIONS didn't exist as a runtime permission before
     *  that) - lets the weekly new-episodes notification actually show up. */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            try {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Exception) {
            }
        }
    }
}
