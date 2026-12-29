plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.fuoconerow.shadowmusic"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fuoconerow.shadowmusic"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.0.2"
    }

    // Conserva la firma degli APK esistenti anche compilando da un altro PC.
    val sharedKeystore = rootProject.file("signing/original-debug.keystore")
    if (!sharedKeystore.isFile) {
        throw GradleException(
            "Chiave di firma mancante: ${sharedKeystore.absolutePath}. " +
                "Copia signing/original-debug.keystore dal PC di origine. " +
                "Vedi README.md: non generare una nuova chiave."
        )
    }
    signingConfigs {
        getByName("debug") {
            storeFile = sharedKeystore
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // Peso minimo: rimuove codice e risorse non usati
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Stessa chiave condivisa per gli APK debug e release.
            signingConfig = signingConfigs.getByName("debug")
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
        buildConfig = false
    }

    // Niente metadati superflui nell'APK
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    packaging {
        resources.excludes += listOf("META-INF/*.version", "META-INF/*.kotlin_module", "kotlin/**", "DebugProbesKt.bin")
    }
}

// Nessuna dipendenza esterna: solo Kotlin + API Android di sistema.
