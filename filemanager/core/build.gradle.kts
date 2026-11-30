// Pure Kotlin/JVM: the file-system, SMB, NFS, transfer and scanner code. No Android APIs, so it is
// unit-tested on a normal JVM against real Samba / NFS servers (see src/test).
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api("eu.agno3.jcifs:jcifs-ng:2.1.10") {
        exclude(group = "javax.servlet")
    }
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // Integration tests read TEST_SMB_* / TEST_NFS_* and are skipped when those are not set.
    environment(System.getenv().filterKeys { it.startsWith("TEST_") })
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}
