plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// OAuth-клиент «Desktop app» из твоего проекта Google Cloud (вход через Google для моделей Gemini).
// Задай в ~/.gradle/gradle.properties или gradle.properties: googleOauthClientId / googleOauthClientSecret,
// либо переменными окружения GOOGLE_OAUTH_CLIENT_ID / GOOGLE_OAUTH_CLIENT_SECRET (например, секретами GitHub Actions).
fun googleOauthValue(property: String, env: String): String =
    ((project.findProperty(property) as String?) ?: System.getenv(env) ?: "").trim().replace("\"", "")

android {
    namespace = "com.opencode.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "ytk.youcode.dev"
        ndk { abiFilters += "arm64-v8a" }
        minSdk = 28
        targetSdk = 35
        buildConfigField("String", "SUPABASE_URL", "\"https://gzuzyagiqgvpeqkksaml.supabase.co\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"sb_publishable_gXGst8Hdc4LbcdGqMF4MbA_bwAodaTr\"")
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_ID", "\"${googleOauthValue("googleOauthClientId", "GOOGLE_OAUTH_CLIENT_ID")}\"")
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_SECRET", "\"${googleOauthValue("googleOauthClientSecret", "GOOGLE_OAUTH_CLIENT_SECRET")}\"")
        versionCode = 27
        versionName = "1.7.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Постоянный ключ YouCode: и debug, и release подписываются им, поэтому
        // новые версии ставятся поверх старых без удаления приложения.
        create("stable") {
            storeFile = rootProject.file("keystore/youcode-codesign.p12")
            storeType = "PKCS12"
            storePassword = "f8a727a922f0f7c4c5b333d87c182c4b"
            keyAlias = "YouCode Code Signing"
            keyPassword = "f8a727a922f0f7c4c5b333d87c182c4b"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("stable")
        }
        release {
            signingConfig = signingConfigs.getByName("stable")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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
        jniLibs.useLegacyPackaging = true
        // strip отрезал бы программу, которую Bun хранит в конце своего файла
        jniLibs.keepDebugSymbols += setOf("**/libopencode.so")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.foundation:foundation")
    implementation("com.google.android.material:material:1.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
