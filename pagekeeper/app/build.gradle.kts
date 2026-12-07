plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aicodeplace.pagekeeper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aicodeplace.pagekeeper"
        minSdk = 26
        targetSdk = 35
        versionCode = 14
        versionName = "1.11.0"
    }

    // A committed sideload key so every build installs as an update (personal use only).
    signingConfigs {
        create("sideload") {
            storeFile = file("sideload.keystore")
            storePassword = "pagekeeper-sideload"
            keyAlias = "pagekeeper"
            keyPassword = "pagekeeper-sideload"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("sideload")
        }
        debug { signingConfig = signingConfigs.getByName("sideload") }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Mozilla Readability, ported to the JVM (Apache-2.0); brings jsoup (MIT).
    implementation("net.dankito.readability4j:readability4j:1.0.8")
    implementation("org.jsoup:jsoup:1.17.2")  // newer than readability4j's transitive 1.11.2
}

// >> GIT_ALL_IN_ONE:preBuildStartApi
tasks.named("preBuild") { dependsOn(rootProject.tasks.named("startApi")) }
// << GIT_ALL_IN_ONE:preBuildStartApi
