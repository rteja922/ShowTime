plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.watchtracker.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.watchtracker.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }
    composeOptions {
        // Paired with the Kotlin 1.9.24 plugin version above - see
        // https://developer.android.com/jetpack/androidx/releases/compose-kotlin
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")

    // Compose (BOM 2024.06.00 -> Compose UI 1.6.x / Material3 1.2.x, the version line that
    // matches Compose Compiler 1.5.14 above without needing the Kotlin 2.0 compiler plugin)
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Coroutines (used throughout Repository.kt / AppViewModel.kt)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Weekly background episode check (data/EpisodeCheckWorker.kt) - survives app kills/reboots
    // and respects Doze/battery optimizations far better than a manually managed timer/alarm.
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Lets AutoExportWorker create a named file inside a user-picked SAF folder (tree Uri)
    // without hand-rolling DocumentsContract calls.
    implementation("androidx.documentfile:documentfile:1.0.1")

    // Direct TVDB networking (TvdbClient.kt) - raw OkHttp + org.json (built into Android),
    // no Retrofit/Gson needed for the handful of endpoints this app calls.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Poster image loading
    implementation("io.coil-kt:coil-compose:2.6.0")

    // On-device auto-translation (Translation.kt) - detects the language of titles/overviews
    // coming back from TVDB and translates non-English ones to English. Fully on-device
    // (Google's ML Kit), no API key, works offline once the small per-language model is
    // downloaded once.
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    // Lets suspend functions await() a Task<T> from ML Kit's Play Services-based APIs.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
}
