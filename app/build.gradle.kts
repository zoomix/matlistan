plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "se.kvrgic.matlistan"
    compileSdk = 35

    defaultConfig {
        applicationId = "se.kvrgic.carrot"
        minSdk = 30
        targetSdk = 35
        versionCode = 4
        versionName = "0.9.0"
    }

    signingConfigs {
        // The key and its passwords stay out of the repository, in ~/.gradle/gradle.properties.
        val storePath = providers.gradleProperty("carrot.storeFile").orNull
        if (storePath != null) {
            create("upload") {
                storeFile = file(storePath)
                storePassword = providers.gradleProperty("carrot.storePassword").get()
                keyAlias = providers.gradleProperty("carrot.keyAlias").get()
                keyPassword = providers.gradleProperty("carrot.keyPassword").get()
            }
        }
    }

    buildTypes {
        // Compose is too slow to judge in a debug build on a watch. Without an upload key, the debug key is good enough for sideloading.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.wear.compose:compose-foundation:1.5.0")
    implementation("androidx.wear.compose:compose-material3:1.5.0")
    implementation("androidx.wear.compose:compose-navigation:1.5.0")
    implementation("androidx.wear:wear-phone-interactions:1.0.1")
    implementation("androidx.wear:wear:1.3.0")
    implementation("androidx.wear:wear-ongoing:1.0.0")
    implementation("androidx.wear:wear-input:1.1.0")
    implementation("androidx.compose.material:material-icons-core:1.7.5")
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
