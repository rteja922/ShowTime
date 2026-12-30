# Add project specific ProGuard rules here.

# Keep data models
-keep class com.watchtracker.app.data.Item { *; }
-keep class com.watchtracker.app.data.Episode { *; }
-keep class com.watchtracker.app.data.SearchResult { *; }
-keep class com.watchtracker.app.data.Stats { *; }
-keep class com.watchtracker.app.data.WatchProvider { *; }
-keep class com.watchtracker.app.data.WatchProvidersResult { *; }
-keep class com.watchtracker.app.data.WeeklyEpisodeCount { *; }
-keep class com.watchtracker.app.data.MonthlyEpisodeCount { *; }
-keep class com.watchtracker.app.data.ImportSummary { *; }
-keep class com.watchtracker.app.data.ExportSummary { *; }
-keep class com.watchtracker.app.data.SeriesDetails { *; }
-keep class com.watchtracker.app.data.MovieDetails { *; }
-keep class com.watchtracker.app.data.EpisodeDraft { *; }
-keep class com.watchtracker.app.data.EpisodeMediaDetails { *; }
-keep class com.watchtracker.app.data.LibraryTranslationResult { *; }

# ML Kit
-dontwarn com.google.mlkit.**

# WorkManager Workers
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
