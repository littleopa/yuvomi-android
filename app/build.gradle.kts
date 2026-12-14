import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing is optional: F-Droid builds unsigned and signs itself.
// Local/CI: KEYSTORE_PROPERTIES=/path/keystore.properties or ./keystore.properties
val keyPropsFile = (System.getenv("KEYSTORE_PROPERTIES") ?: rootProject.file("keystore.properties").path)
    .let { file(it) }
val keyProps = Properties().apply { if (keyPropsFile.exists()) keyPropsFile.inputStream().use { load(it) } }

android {
    namespace = "io.github.littleopa.yuvomi"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "io.github.littleopa.yuvomi"
        minSdk = 24
        targetSdk = 36
        versionCode = 7
        versionName = "1.3.3"
    }

    signingConfigs {
        if (keyProps.isNotEmpty()) create("release") {
            storeFile = file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            vcsInfo.include = false // reproducible builds
        }
    }

    // F-Droid: no encrypted dependency blob in the APK signing block
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // foss: UnifiedPush only (F-Droid). full: plus Google FCM fallback when no
    // UnifiedPush distributor is installed (GitHub releases). Same applicationId,
    // so both can update each other when signed with the same key.
    flavorDimensions += "push"
    productFlavors {
        create("foss") { dimension = "push" }
        create("full") { dimension = "push" }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation("org.unifiedpush.android:connector:3.3.6")
    implementation("androidx.webkit:webkit:1.14.0")
    // No Firebase SDK: talks to Play Services directly, Web Push with VAPID → fcm.googleapis.com
    "fullImplementation"("org.unifiedpush.android:embedded-fcm-distributor:3.1.0")
}
