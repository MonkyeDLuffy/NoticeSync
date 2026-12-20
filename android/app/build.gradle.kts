import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}

val localPropertiesFile = rootProject.file("local.properties")
val localProperties = Properties()
if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}
// Allow a build-time override, e.g. -PAPI_BASE_URL=http://127.0.0.1:8787 for
// local Worker testing via `adb reverse`.
val apiBaseUrl: String = providers.gradleProperty("API_BASE_URL").orNull
    ?: localProperties.getProperty("API_BASE_URL", "")
// Public HTTPS base URL encoded in admin invite QR codes. It must match the
// Android App Links host in AndroidManifest.xml. Defaults to the production
// Worker domain so QR links stay https/shareable even for local-API debug builds.
val inviteBaseUrl: String = (providers.gradleProperty("INVITE_BASE_URL").orNull
    ?: localProperties.getProperty("INVITE_BASE_URL", ""))
    .trim()
    .trimEnd('/')
    .ifBlank { "https://noticesync.animetoonsekai.workers.dev" }
val supabaseUrl: String = localProperties.getProperty("SUPABASE_URL", "")
val supabaseAnonKey: String = localProperties.getProperty("SUPABASE_ANON_KEY", "")
// Optional Firebase Cloud Messaging client config (non-secret Android app
// identifiers). Leave blank to run without FCM; WorkManager sync still works.
val fcmProjectId: String = localProperties.getProperty("FCM_PROJECT_ID", "")
// Release package (app.noticesync) Firebase Android App ID.
val fcmApplicationId: String = localProperties.getProperty("FCM_APPLICATION_ID", "")
// Optional debug package (app.noticesync.debug) Firebase Android App ID.
val fcmApplicationIdDebug: String = localProperties.getProperty("FCM_APPLICATION_ID_DEBUG", "")
val fcmApiKey: String = localProperties.getProperty("FCM_API_KEY", "")
val fcmSenderId: String = localProperties.getProperty("FCM_SENDER_ID", "")

// Release signing material stays outside Git and is supplied per build via
// Gradle properties, e.g. -PNOTICESYNC_RELEASE_STORE_FILE=/path/noticesync.p12
val releaseStorePath: String? = providers.gradleProperty("NOTICESYNC_RELEASE_STORE_FILE").orNull
val releaseStorePassword: String? = providers.gradleProperty("NOTICESYNC_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias: String? = providers.gradleProperty("NOTICESYNC_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword: String? = providers.gradleProperty("NOTICESYNC_RELEASE_KEY_PASSWORD").orNull

android {
    namespace = "app.noticesync"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.noticesync"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "0.5.0-beta.5"

        // Configurable API base URL / Supabase config from local.properties
        // (machine-specific, kept out of Git).
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        buildConfigField("String", "INVITE_BASE_URL", "\"$inviteBaseUrl\"")
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
        buildConfigField("String", "FCM_PROJECT_ID", "\"$fcmProjectId\"")
        buildConfigField("String", "FCM_APPLICATION_ID", "\"$fcmApplicationId\"")
        buildConfigField("String", "FCM_APPLICATION_ID_DEBUG", "\"$fcmApplicationIdDebug\"")
        buildConfigField("String", "FCM_API_KEY", "\"$fcmApiKey\"")
        buildConfigField("String", "FCM_SENDER_ID", "\"$fcmSenderId\"")

        signingConfigs {
            if (!releaseStorePath.isNullOrBlank() &&
                !releaseStorePassword.isNullOrBlank() &&
                !releaseKeyAlias.isNullOrBlank()
            ) {
                create("release") {
                    storeFile = file(releaseStorePath)
                    storePassword = releaseStorePassword
                    keyAlias = releaseKeyAlias
                    keyPassword = releaseKeyPassword ?: releaseStorePassword
                }
            }
        }

        buildTypes {
            getByName("debug") {
                applicationIdSuffix = ".debug"
            }
            getByName("release") {
                signingConfigs.findByName("release")?.let { signingConfig = it }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.11"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1,LGPL3.0}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE"
            excludes += "/META-INF/NOTICE"
        }
    }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation(platform("androidx.compose:compose-bom:2024.10.00"))
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.compose.runtime:runtime-livedata")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-device PDF text extraction (selectable text). PdfBox-Android is the
    // Android port of Apache PDFBox; the desktop artifact depends on AWT and
    // crashes on Android.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // On-device OCR (offline-capable). The bundled text-recognition library
    // ships its Latin-script recognition model in the APK, so scanned PDFs
    // and screenshots are recognized entirely on this device with no network
    // call.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // Adapts ML Kit's Task-based API to Kotlin coroutines.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.0")

    // WorkManager + local alarms for deadline reminders (entirely on-device).
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Firebase Cloud Messaging (data-only push; optional at runtime until
    // Firebase app identifiers are supplied via local.properties).
    implementation("com.google.firebase:firebase-messaging:24.0.3")

    // Personal inbox: local-only Room storage scoped by signed-in user id.
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    testImplementation("junit:junit:4.13.2")
}
