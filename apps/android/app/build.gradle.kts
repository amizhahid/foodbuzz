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
        // Emulator -> local Worker (`npm run dev` in apps/api). For a physical phone,
        // change to your PC's LAN IP, e.g. http://192.168.0.10:8787/
        buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8787/\"")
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
    debugImplementation("androidx.compose.ui:ui-tooling")
}
