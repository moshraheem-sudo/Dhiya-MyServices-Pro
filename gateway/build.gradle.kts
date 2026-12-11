// NOTE: kotlin-gradle-plugin is already on the root classpath (via the Android
// application plugin), so the JVM plugin is applied without a version.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

// Independent gateway runtime foundation (Phase 7C.2-B). Pure JDK + Kotlin,
// zero third-party runtime dependencies. The gateway dials OUT to the
// operator broker (WSS/WS) with its own enrolled identity; it carries no
// device traffic yet (connection/identity/config-sync/heartbeat only).
// Main sources MUST NOT depend on :relay-server — tests may.

group = "com.mysvcs"
version = "1.0.0"

application {
    mainClass.set("com.mysvcs.gateway.MainKt")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(project(":relay-server"))
}
