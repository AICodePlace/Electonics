plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.aicodeplace.darkcoin"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aicodeplace.darkcoin"
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // A committed sideload key so every CI build installs as an update (personal use only).
    signingConfigs {
        create("sideload") {
            storeFile = file("sideload.keystore")
            storePassword = "darkcoin-sideload"
            keyAlias = "darkcoin"
            keyPassword = "darkcoin-sideload"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("sideload")
        }
        debug { signingConfig = signingConfigs.getByName("sideload") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        // Screenshots of the screens (light and dark), only when asked: ./gradlew :app:testDebugUnitTest -Pscreenshots=<dir>
        unitTests.all { t ->
            (project.findProperty("screenshots") as String?)?.let {
                t.systemProperty("screenshots", it); t.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            }
            // The app's network code against a running server: -PliveServer=http://127.0.0.1:8765 (a DC_DEV=1 server).
            (project.findProperty("liveServer") as String?)?.let { t.systemProperty("liveServer", it) }
            // A folder with Robolectric's Android runtime jar already downloaded (no downloads during the test).
            (project.findProperty("robolectricJars") as String?)?.let {
                t.systemProperty("robolectric.offline", "true"); t.systemProperty("robolectric.dependency.dir", it)
            }
            t.maxHeapSize = "2g"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.robolectric:nativeruntime-dist-compat") { version { strictly("1.0.15") } }
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
