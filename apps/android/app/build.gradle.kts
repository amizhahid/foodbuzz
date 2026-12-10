plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.foodbuzz"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.foodbuzz"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // API base URL: override with -Papi.base.url=https://your-worker.workers.dev/
        // Default is emulator -> local Worker (`npm run dev` in apps/api, 10.0.2.2 = host machine).
        // Physical phones must use a real URL (staging Worker or your PC's LAN IP + `wrangler dev --host 0.0.0.0`).
        buildConfigField(
            "String",
            "API_BASE_URL",
            "\"${project.findProperty("api.base.url") ?: "http://10.0.2.2:8787/"}\"",
        )
        // Map tiles style URL (Phase 3). Default: free OpenFreeMap liberty style.
        // Production plan: self-hosted Protomaps PMTiles on R2, e.g. https://images.example.com/bd.pmtiles
        buildConfigField(
            "String",
            "MAP_STYLE_URL",
            "\"${project.findProperty("map.style.url") ?: "https://tiles.openfreemap.org/styles/liberty"}\"",
        )
        // Firebase push is opt-in (needs a Firebase project). Enable with
        // -Pfirebase.enabled=true -Pfirebase.api.key=... -Pfirebase.app.id=...
        // -Pfirebase.project.id=... -Pfirebase.gcm.sender.id=... (see docs/BUILD_PLAN.md Phase 3).
        buildConfigField(
            "Boolean",
            "FIREBASE_ENABLED",
            project.findProperty("firebase.enabled")?.toString() ?: "false",
        )
        buildConfigField("String", "FIREBASE_API_KEY", "\"${project.findProperty("firebase.api.key") ?: "placeholder"}\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${project.findProperty("firebase.app.id") ?: "placeholder"}\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${project.findProperty("firebase.project.id") ?: "placeholder"}\"")
        buildConfigField("String", "FIREBASE_GCM_SENDER_ID", "\"${project.findProperty("firebase.gcm.sender.id") ?: "placeholder"}\"")
    }

    // ONE codebase, TWO apps: customer orders food, rider delivers it.
    flavorDimensions += "app"
    productFlavors {
        create("customer") {
            dimension = "app"
            applicationIdSuffix = ".customer"
        }
        create("rider") {
            dimension = "app"
            applicationIdSuffix = ".rider"
        }
        create("restaurant") {
            dimension = "app"
            applicationIdSuffix = ".restaurant"
        }
        create("admin") {
            dimension = "app"
            applicationIdSuffix = ".admin"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.maplibre.android)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    debugImplementation("androidx.compose.ui:ui-tooling")
}
