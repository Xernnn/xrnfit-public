import java.util.Properties

plugins {
    // Kotlin is built into AGP 9: no kotlin-android plugin.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The hub's address stays out of the repo: it comes from local.properties, which git ignores,
// and only fills in the sign-in page.
val machine = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun filled(name: String): String = (findProperty(name) ?: machine.getProperty(name) ?: "").toString()

android {
    namespace = "com.xern.xrnfit"
    // Compose 1.13 and core-ktx 1.19 ask for 37.1 or later.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.xern.xrnfit"
        // Android 14 is where Health Connect is part of the system and companion-device presence
        // can wake an app; the phone this is for runs 15.
        minSdk = 34
        // Not 37 yet: an app targeting 37 may change the volume and ringer from the background
        // only from a foreground service started while it was on screen, and the watch's service
        // usually starts at boot, after an update or from the hourly job, so the watch's volume
        // buttons and a call's Mute would do nothing on Android 17.
        targetSdk = 36
        versionCode = 56
        versionName = "1.21.0"
        buildConfigField("String", "DEFAULT_ADDRESS", "\"${filled("hub.address")}\"")
        buildConfigField("String", "DEFAULT_USER", "\"${filled("hub.user")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // The machine's debug key, as xrnwal and xrnhub: build with
            // ANDROID_USER_HOME=$HOME/.android so it's the key the phone already trusts.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.health.connect)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.bouncycastle)
}
