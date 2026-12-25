plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.nemotex.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.nemotex.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // Local API from the Android emulator. Override with
        // -PnemotexApiBaseUrl=https://your-host/v1/ for a device or a real server.
        // The CI workflow passes the NEMOTEX_API_BASE_URL repository variable here.
        val configuredApiBaseUrl = (project.findProperty("nemotexApiBaseUrl") as String?)
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotEmpty() }
        val apiBaseUrl = if (configuredApiBaseUrl == null) {
            "http://10.0.2.2:3000/v1/"
        } else {
            require(
                configuredApiBaseUrl.startsWith("https://") ||
                    configuredApiBaseUrl.startsWith("http://"),
            ) {
                "nemotexApiBaseUrl must start with https:// or http://"
            }
            require(!configuredApiBaseUrl.contains('"') && !configuredApiBaseUrl.contains('\\')) {
                "nemotexApiBaseUrl must not contain quotes or backslashes"
            }
            if (configuredApiBaseUrl.endsWith("/")) configuredApiBaseUrl else "$configuredApiBaseUrl/"
        }
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")

        // Optional Firebase Cloud Messaging values. When all are empty, push
        // registration is off. Set them with Gradle properties, for example
        // -PnemotexFcmProjectId=... -PnemotexFcmAppId=... -PnemotexFcmApiKey=...
        // -PnemotexFcmSenderId=... or in ~/.gradle/gradle.properties.
        fun fcmProperty(name: String): String =
            (project.findProperty(name) as String?)?.replace("\"", "") ?: ""
        buildConfigField("String", "FCM_PROJECT_ID", "\"${fcmProperty("nemotexFcmProjectId")}\"")
        buildConfigField("String", "FCM_APP_ID", "\"${fcmProperty("nemotexFcmAppId")}\"")
        buildConfigField("String", "FCM_API_KEY", "\"${fcmProperty("nemotexFcmApiKey")}\"")
        buildConfigField("String", "FCM_SENDER_ID", "\"${fcmProperty("nemotexFcmSenderId")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    // WebRTC media for voice and video calls.
    implementation(libs.stream.webrtc.android)

    // Offline nearby chat over Bluetooth and Wi-Fi (no internet needed).
    implementation(libs.play.services.nearby)

    // On-device AI (Gemini Nano through ML Kit) for the offline assistant.
    implementation(libs.mlkit.genai.prompt)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)

    debugImplementation(libs.compose.ui.tooling)
}
