// Nabd for Android: push notifications and delivery receipts from https://trynabd.com.
// AGP 9 compiles Kotlin itself (built-in Kotlin): no Kotlin Gradle plugin is applied here.
plugins {
    id("com.android.library")
    `maven-publish`
    signing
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

    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
    }
}

// Maven Central: com.arayya:nabd-android. `publishReleasePublicationToStagingRepository` writes the signed files to
// build/staging-deploy; the publish workflow (.github/workflows/publish.yml, started by hand) uploads them to the
// Central Portal as a deployment the owner releases by hand.
publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "nabd-android"
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Nabd for Android")
                description.set("Push notifications and delivery receipts for Android apps, from Nabd (trynabd.com).")
                url.set("https://github.com/arayyamedia/nabd-android")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/license/mit")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("arayya")
                        name.set("Arayya Media Group")
                        email.set("info@arayya.net")
                        organization.set("Arayya Media Group")
                        organizationUrl.set("https://trynabd.com")
                    }
                }
                scm {
                    url.set("https://github.com/arayyamedia/nabd-android")
                    connection.set("scm:git:https://github.com/arayyamedia/nabd-android.git")
                    developerConnection.set("scm:git:ssh://git@github.com/arayyamedia/nabd-android.git")
                }
            }
        }
    }
    repositories {
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("staging-deploy"))
        }
    }
}

// signed only when the key is given (the publish workflow passes it from the repository's secrets)
val signingKey = providers.environmentVariable("SIGNING_KEY")
if (signingKey.isPresent) {
    signing {
        useInMemoryPgpKeys(signingKey.get(), providers.environmentVariable("SIGNING_PASSWORD").orNull)
        sign(publishing.publications["release"])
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
