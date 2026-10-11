import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signature release : les mots de passe sont lus dans keystore.properties (voir keystore.properties.example),
// jamais écrits dans ce fichier.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "fr.pilote.st2000"
    compileSdk = 34

    defaultConfig {
        applicationId = "fr.pilote.st2000"
        minSdk = 26
        targetSdk = 34
        versionCode = 15
        versionName = "1.7"
    }

    signingConfigs {
        if (keystoreProps.getProperty("storePassword") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile", "release-key.jks"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias", "key0")
                keyPassword = keystoreProps.getProperty("keyPassword", keystoreProps.getProperty("storePassword"))
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Clé release si keystore.properties existe, sinon clé de debug pour rester installable.
            // (Un outil qui injecte sa propre signature garde la priorité.)
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // Pont vers la montre Garmin (voir GarminBridge.kt et le projet séparé PiloteWatch/).
    implementation("com.garmin.connectiq:ciq-companion-app-sdk:2.3.0")

    testImplementation("junit:junit:4.13.2")
}
