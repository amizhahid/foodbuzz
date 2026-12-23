import groovy.json.JsonSlurper

plugins {
    id("app.cash.paparazzi") version "1.3.5"
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The staging console download contains both Android clients, in no fixed order.
val stagingUrl = "https://foodbuzz-api-staging.amiz.workers.dev/"
val stagingFile = rootProject.file("firebase-staging.json")
val stagingFirebase = if (stagingFile.isFile && !project.hasProperty("firebase.enabled"))
    JsonSlurper().parse(stagingFile) as Map<*, *> else null

fun com.android.build.api.dsl.ApplicationProductFlavor.stagingMessaging() {
    val config = stagingFirebase ?: return
    val info = config["project_info"] as Map<*, *>
    val client = (config["client"] as List<*>).filterIsInstance<Map<*, *>>().single {
        val details = it["client_info"] as Map<*, *>
        (details["android_client_info"] as Map<*, *>)["package_name"] == applicationId
    }
    val appId = (client["client_info"] as Map<*, *>)["mobilesdk_app_id"] as String
    val key = ((client["api_key"] as List<*>).first() as Map<*, *>)["current_key"] as String
    val sender = info["project_number"] as String
    require(info["project_id"] == "foodbuzz-staging-33ed3" && appId.startsWith("1:$sender:android:") && key.isNotBlank()) {
        "Invalid staging Firebase client for $applicationId"
    }
    buildConfigField("Boolean", "FIREBASE_ENABLED", "true")
    buildConfigField("String", "FIREBASE_API_KEY", "\"$key\"")
    buildConfigField("String", "FIREBASE_APP_ID", "\"$appId\"")
    buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${info["project_id"]}\"")
    buildConfigField("String", "FIREBASE_GCM_SENDER_ID", "\"$sender\"")
}

android {
    namespace = "com.foodbuzz"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.foodbuzz"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        versionName = "0.10.0"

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
        // Variant identity (overridden by the "next" flavor below). The
        // former ENVIRONMENT field was never read by any code and is removed.
        buildConfigField("Boolean", "IS_NEXT", "false")
    }

    // Two independently installable applications from one codebase:
    //  - standard: the production FoodBuzz app (com.foodbuzz, unchanged identity/versioning).
    //  - next:     FoodBuzz Next testing app (com.foodbuzz.next), hard-pinned to the
    //              staging API at build time AND at runtime (see ApiClient.baseUrl()).
    // Both share all Kotlin/Compose code; only flavor config differs.
    flavorDimensions += "env"
    productFlavors {
        create("standard") {
            dimension = "env"
            applicationId = "com.foodbuzz"
            if (project.findProperty("api.base.url") == stagingUrl) stagingMessaging()
            // versionCode/versionName/API_BASE_URL inherited from defaultConfig.
        }
        create("next") {
            dimension = "env"
            applicationId = "com.foodbuzz.next"
            stagingMessaging()
            versionCode = 31
            versionName = "0.31.0-next"
            // Staging ONLY: unconditional (a -Papi.base.url production value can never leak in).
            buildConfigField("String", "API_BASE_URL", "\"$stagingUrl\"")
            buildConfigField("Boolean", "IS_NEXT", "true")
            // App label/icon come from shared main resources ("FoodBuzz",
            // burgundy background) — flavor parity (owner direction 2026-12-11).
        }
    }

    // ONE unified codebase: customer / rider / restaurant / admin workspaces chosen
    // after login by account capabilities (see MainActivity.UnifiedShell). The former
    // per-role flavours were replaced by the single com.foodbuzz app ("standard"
    // flavor below, identity unchanged) plus the separate "next" testing flavor.

    // Production signing identity (Option A, approved 2026-12-11; see
    // docs/production-signing-setup.md). INACTIVE until the owner has created
    // the production keystore locally (interactive keytool, never via an
    // agent) and loaded the FOODBUZZ_PROD_* values from protected CI secrets.
    // Staging/debug keeps the default Android debug signing untouched.
    signingConfigs {
        create("production") {
            val ksFile = System.getenv("FOODBUZZ_PROD_KEYSTORE_FILE")
            val ksPass = System.getenv("FOODBUZZ_PROD_STORE_PASSWORD")
            val kAlias = System.getenv("FOODBUZZ_PROD_KEY_ALIAS")
            val kPass = System.getenv("FOODBUZZ_PROD_KEY_PASSWORD")
            if (!ksFile.isNullOrBlank()) {
                storeFile = file(ksFile)
                storePassword = ksPass
                keyAlias = kAlias
                keyPassword = if (!kPass.isNullOrBlank()) kPass else ksPass
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("production")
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
    implementation(libs.coil.compose)
    testImplementation("app.cash.paparazzi:paparazzi:1.3.5")
    testImplementation("junit:junit:4.13.2")
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Fail closed: a production (release) assemble/bundle without the owner's
// FOODBUZZ_PROD_* credentials must never fall back to debug or unsigned
// signing. Debug/staging tasks are unaffected. See
// docs/production-signing-setup.md.
// Parity audit hardening: a STANDARD (Current) release must never target
// the staging API. Next is staging-pinned by design (flavor config AND
// ApiClient.baseUrl()), so this guard only fires for StandardRelease
// tasks built with a staging -Papi.base.url.
gradle.taskGraph.whenReady {
    val releaseBuildTasks = allTasks.filter {
        (it.name.startsWith("assemble") || it.name.startsWith("bundle")) &&
            it.name.contains("Release", ignoreCase = true)
    }
    val standardReleaseTasks = releaseBuildTasks.filter { it.name.contains("Standard", ignoreCase = true) }
    val apiBaseUrlProp = project.findProperty("api.base.url")?.toString() ?: ""
    if (standardReleaseTasks.isNotEmpty() && apiBaseUrlProp.contains("staging")) {
        throw GradleException(
            "Refusing to build a Standard (production) release targeted at the staging API " +
                "(api.base.url=$apiBaseUrlProp). Build Current releases with the production URL; " +
                "staging testing belongs to the Next flavor / debug builds.",
        )
    }
    val hasProdCreds = !System.getenv("FOODBUZZ_PROD_KEYSTORE_FILE").isNullOrBlank() &&
        !System.getenv("FOODBUZZ_PROD_STORE_PASSWORD").isNullOrBlank() &&
        !System.getenv("FOODBUZZ_PROD_KEY_ALIAS").isNullOrBlank()
    if (releaseBuildTasks.isNotEmpty() && !hasProdCreds) {
        throw GradleException(
            "Production signing credentials missing (FOODBUZZ_PROD_* env). " +
                "Release builds fail closed by design; debug/staging builds are unaffected.",
        )
    }
}
