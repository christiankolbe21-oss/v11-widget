plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.v11.widget"
    compileSdk = 34

    defaultConfig {
        applicationId = "de.v11.widget"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // Fester Signierschluessel nur, wenn er als GitHub-Secret hinterlegt ist (sonst Debug-Schluessel des Bau-Rechners).
    val ks = System.getenv("V11_KEYSTORE_DATEI")
    signingConfigs {
        if (ks != null && file(ks).exists()) {
            create("fest") {
                storeFile = file(ks)
                storePassword = System.getenv("V11_KEYSTORE_PASS")
                keyAlias = System.getenv("V11_KEY_ALIAS")
                keyPassword = System.getenv("V11_KEY_PASS")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (ks != null && file(ks).exists()) signingConfigs.getByName("fest") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
}
