// Pure Kotlin/JVM: dessert cupboard model, ingredient matching, dessert prompts/schemas, backup and the Claude / Gemini clients.
// No Android APIs, so it is unit-tested on a normal JVM (with fake AI servers).
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Official Anthropic SDK for Claude.
    api("com.anthropic:anthropic-java:3.14.0")
    // Android ships org.json itself; only compile against it here (and use it in tests).
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}

