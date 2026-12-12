// Nabd for Android: push notifications and delivery receipts from https://trynabd.com.
// AGP 9 compiles Kotlin itself (built-in Kotlin): no Kotlin Gradle plugin is applied here.
plugins {
    id("com.android.library")
}

group = property("GROUP") as String
version = property("VERSION_NAME") as String

android {
    namespace = "com.arayya.nabd.android"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "SDK_VERSION_NAME", "\"${property("VERSION_NAME")}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        // the JVM tests send PATCH through HttpURLConnection (see NabdApi.setMethod)
        unitTests.all { it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // FCM only (the pipe); no Analytics, no other Firebase
    implementation("com.google.firebase:firebase-messaging:24.1.2")
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.activity:activity:1.9.3")

    testImplementation("junit:junit:4.13.2")
    // the real org.json for the JVM tests (Android's own is a stub there)
    testImplementation("org.json:json:20250517")
}
