plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val configuredAppName = providers.gradleProperty("ospayAppName").orElse("Listener").get()
val configuredAppId = providers.gradleProperty("ospayApplicationId").orElse("com.ospay.listener").get()
val configuredVersionName = providers.gradleProperty("ospayVersionName").orElse("1.0.0").get()
val configuredVersionCode = providers.gradleProperty("ospayVersionCode").orElse("1").get().toInt()
val configuredDefaultBaseUrl = providers.gradleProperty("ospayDefaultBaseUrl").orElse("").get()
val configuredPrimaryColorHex = providers.gradleProperty("ospayPrimaryColorHex").orElse("#4F46E5").get()
val configuredSuccessColorHex = providers.gradleProperty("ospaySuccessColorHex").orElse("#059669").get()
val configuredWarningColorHex = providers.gradleProperty("ospayWarningColorHex").orElse("#D97706").get()
val configuredDangerColorHex = providers.gradleProperty("ospayDangerColorHex").orElse("#DC2626").get()
val configuredSurfaceColorHex = providers.gradleProperty("ospaySurfaceColorHex").orElse("#FFFFFF").get()
val configuredBgCanvasHex = providers.gradleProperty("ospayBgCanvasHex").orElse("#F3F4F6").get()

val ciKeystorePath = System.getenv("OSPAY_KEYSTORE_PATH").orEmpty()
val ciKeystoreStorePass = System.getenv("OSPAY_KEYSTORE_STORE_PASS").orEmpty()
val ciKeystoreAlias = System.getenv("OSPAY_KEYSTORE_ALIAS").orEmpty()
val ciKeystoreKeyPass = System.getenv("OSPAY_KEYSTORE_KEY_PASS").orEmpty()
val hasReleaseSigning = ciKeystorePath.isNotBlank() &&
    ciKeystoreStorePass.isNotBlank() &&
    ciKeystoreAlias.isNotBlank() &&
    ciKeystoreKeyPass.isNotBlank()

fun escapeBuildConfig(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.ospay.listener"
    compileSdk = 35

    defaultConfig {
        applicationId = configuredAppId
        minSdk = 26
        targetSdk = 35
        versionCode = configuredVersionCode
        versionName = configuredVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        resValue("string", "app_name", configuredAppName)
        buildConfigField("String", "APP_NAME", escapeBuildConfig(configuredAppName))
        buildConfigField("String", "DEFAULT_BASE_URL", escapeBuildConfig(configuredDefaultBaseUrl))
        buildConfigField("String", "PRIMARY_COLOR_HEX", escapeBuildConfig(configuredPrimaryColorHex))
        buildConfigField("String", "SUCCESS_COLOR_HEX", escapeBuildConfig(configuredSuccessColorHex))
        buildConfigField("String", "WARNING_COLOR_HEX", escapeBuildConfig(configuredWarningColorHex))
        buildConfigField("String", "DANGER_COLOR_HEX", escapeBuildConfig(configuredDangerColorHex))
        buildConfigField("String", "SURFACE_COLOR_HEX", escapeBuildConfig(configuredSurfaceColorHex))
        buildConfigField("String", "BG_CANVAS_HEX", escapeBuildConfig(configuredBgCanvasHex))
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(ciKeystorePath)
                storePassword = ciKeystoreStorePass
                keyAlias = ciKeystoreAlias
                keyPassword = ciKeystoreKeyPass
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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

    kotlinOptions {
        jvmTarget = "17"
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
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Offline durable SQLite queue (Room + WAL)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Reliable background sync with exponential backoff
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Hardware-backed Keystore + EncryptedSharedPreferences
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Minimal HTTP client (strict timeouts, TLS only in release)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // CameraX + MLKit QR Barcode Scanning (GATE-06 pairing)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    // JVM Unit Tests (executed in GitHub Actions CI — GATE-06)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
