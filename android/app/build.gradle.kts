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
        versionCode = 2
        versionName = "0.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // API base URL must be set at build time. This prevents an APK for a
        // physical phone from silently using the emulator-only 10.0.2.2 host.
        //   emulator:     -PnemotexApiBaseUrl=http://10.0.2.2:3000/v1/ -PnemotexApiEnvironment=emulator
        //   physical LAN: -PnemotexApiBaseUrl=http://<phone-reachable-host>:3000/v1/
        //   production:   -PnemotexApiBaseUrl=https://your-domain.example/v1/
        // The NEMOTEX_API_BASE_URL environment variable is also accepted.
        val configuredApiBaseUrl = (project.findProperty("nemotexApiBaseUrl") as String?)
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotEmpty() }
            ?: System.getenv("NEMOTEX_API_BASE_URL")
                ?.trim()
                ?.trim('"')
                ?.takeIf { it.isNotEmpty() }
        val apiEnvironment = (project.findProperty("nemotexApiEnvironment") as String?)
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?: if (configuredApiBaseUrl?.startsWith("https://") == true) "production" else "development"
        val rawApiBaseUrl = configuredApiBaseUrl ?: if (apiEnvironment == "emulator") {
            "http://10.0.2.2:3000/v1/"
        } else {
            null
        }
        require(rawApiBaseUrl != null) {
            "API base URL is not configured. Pass -PnemotexApiBaseUrl=https://<host>/v1/ " +
                "or set the NEMOTEX_API_BASE_URL environment variable. For the Android emulator " +
                "only, pass -PnemotexApiEnvironment=emulator."
        }
        require(!rawApiBaseUrl.contains('"') && !rawApiBaseUrl.contains('\\')) {
            "nemotexApiBaseUrl must not contain quotes or backslashes"
        }
        val apiBaseUrl = rawApiBaseUrl.trimEnd('/') + "/"
        require(
            apiBaseUrl.startsWith("https://") ||
                apiBaseUrl.startsWith("http://10.0.2.2:") ||
                apiBaseUrl.startsWith("http://192.168.") ||
                apiBaseUrl.startsWith("http://10.") ||
                apiBaseUrl.startsWith("http://172."),
        ) { "nemotexApiBaseUrl must be HTTPS, the Android emulator host, or an RFC1918 LAN host" }
        if (apiEnvironment == "production") {
            require(apiBaseUrl.startsWith("https://")) {
                "Production API configuration must use HTTPS"
            }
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

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
        xmlReport = true
        htmlReport = true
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
    testImplementation(libs.mockwebserver)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
}
