import java.util.Properties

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

    // Fester Signierschluessel aus signing/ im (privaten) Repo, Entscheidung Christian 05.12.2026.
    // Ohne diese Dateien wird mit dem Debug-Schluessel des Bau-Rechners signiert.
    val ksDatei = rootProject.file("signing/v11-widget.jks")
    val ksProps = rootProject.file("signing/signing.properties")
    val fest = ksDatei.exists() && ksProps.exists()
    signingConfigs {
        if (fest) {
            val p = Properties()
            ksProps.inputStream().use { p.load(it) }
            create("fest") {
                storeFile = ksDatei
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (fest) signingConfigs.getByName("fest") else signingConfigs.getByName("debug")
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
