plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tomyang.mocklocation"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.tomyang.mocklocation"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "1.8"

    }

    // Two editions share all code; only the edition source sets differ.
    // personal: owner's built-in keys (git-ignored LocalKeys.kt) and the
    // full JL1/Tianditu/Gaode layer set. publicEdition: no built-in
    // keys, key-less OSM/CARTO layers + Nominatim/Photon search by
    // default, plus optional user-filled Tianditu/JL1 keys in settings
    // (local only), safe to publish.
    // Build with assemblePersonalDebug / assemblePublicEditionDebug.
    flavorDimensions += "edition"
    productFlavors {
        create("personal") {
            dimension = "edition"
            isDefault = true
        }
        create("publicEdition") {
            dimension = "edition"
            versionNameSuffix = "-public"
        }
    }

    buildTypes {
        release {
            // Minified + resource-shrunk; debug signing so the public
            // APK is directly installable (no release keystore exists).
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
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
        // buildConfig stays off: generated Java breaks the offline
        // in-process build here, and Edition.kt carries the flavor flag.
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.ui.tooling)
}
