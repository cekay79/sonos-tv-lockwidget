plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

android {
    namespace = "de.cekay.sonostvwidget"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.cekay.sonostvwidget"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "GITHUB_REPO", "\"cekay79/sonos-tv-lockwidget\"")
        buildConfigField("String", "OTA_RELEASE_TAG", "\"ota\"")
        buildConfigField("String", "FIRESTORE_DB_ID", "\"sonos-tv-lockwidget-db\"")
        buildConfigField("String", "WEB_CLIENT_ID", "\"468234406239-8nncpv8e0v0afqnltmsg6ktlilabkb27.apps.googleusercontent.com\"")
    }

    val devKeystore = rootProject.file("keystore/cekay-dev.jks")
    signingConfigs {
        if (devKeystore.exists()) {
            create("cekayDev") {
                storeFile = devKeystore
                storePassword = System.getenv("CEKAY_KEYSTORE_PASSWORD") ?: "cekaydev2026"
                keyAlias = System.getenv("CEKAY_KEY_ALIAS") ?: "cekay-dev"
                keyPassword = System.getenv("CEKAY_KEY_PASSWORD") ?: "cekaydev2026"
            }
        }
    }

    buildTypes {
        debug {
            if (devKeystore.exists()) {
                signingConfig = signingConfigs.getByName("cekayDev")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (devKeystore.exists()) {
                signingConfig = signingConfigs.getByName("cekayDev")
            }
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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
}
