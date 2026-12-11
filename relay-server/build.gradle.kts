// NOTE: kotlin-gradle-plugin is already on the root classpath (via the Android
// application plugin), so the JVM plugin is applied without a version.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

// Independent operator-owned relay broker (Phase 7C.1). Pure JDK + Kotlin:
// no third-party runtime dependencies, so the broker can be audited and run
// anywhere a JVM runs. It is NOT packaged into the Android APK.

group = "com.mysvcs"
version = "1.0.0"

application {
    mainClass.set("com.mysvcs.relay.MainKt")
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
}
