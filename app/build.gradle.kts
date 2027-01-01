plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.alnil.birthdays"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.alnil.birthdays"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        versionName = "1.0.14"

        resourceConfigurations += listOf(
            "ar", "en", "fil", "ur", "fr", "es", "de", "tr", "hi", "in", "ru", "zh"
        )
    }

    signingConfigs {
        create("release") {
            storeFile = file("alnil-birthdays.jks")
            storePassword = System.getenv("ALNIL_STORE_PASS") ?: "AlNil@2026"
            keyAlias = "alnil_key"
            keyPassword = System.getenv("ALNIL_KEY_PASS") ?: "AlNil@2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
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
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
}
