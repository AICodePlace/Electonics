// Pure Kotlin/JVM: the sync protocol server. No Android APIs, so it is unit-tested
// on a normal JVM and can be run on a PC for testing (`./gradlew :core:run`).
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

application { mainClass.set("com.aicodeplace.dirsync.core.DevServerKt") }

// org.json for `:core:run` only, so it is not packaged into the APK (Android has its own).
val devRuntime by configurations.creating
tasks.named<JavaExec>("run") { classpath += devRuntime }
// `installDist` makes build/install/core/bin/core, which the Ubuntu app's tests run as a fake phone.
tasks.named<CreateStartScripts>("startScripts") { classpath = classpath!! + devRuntime }
distributions { main { contents { into("lib") { from(devRuntime) } } } }

dependencies {
    // Android ships org.json itself; only compile against it here (and use it at test/run time).
    compileOnly("org.json:json:20240303")
    devRuntime("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}
