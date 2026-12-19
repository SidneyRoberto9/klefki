plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

// CI passa -PklefkiVersion=<tag sem o v>; sem a propriedade ficam os valores de sempre.
val klefkiVersionProp = providers.gradleProperty("klefkiVersion")
val klefkiVersion = klefkiVersionProp.getOrElse("0.1.0")
val klefkiVersionCode = if (klefkiVersionProp.isPresent) {
    val (major, minor, patch) = klefkiVersion.split(".").map { it.toInt() }
    require(minor < 100 && patch < 100) { "versionCode = major*10000 + minor*100 + patch needs minor and patch below 100, got $klefkiVersion" }
    major * 10000 + minor * 100 + patch
} else {
    1
}

android {
    namespace = "dev.sid.klefki.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.sid.klefki"
        minSdk = 26
        targetSdk = 37
        versionCode = klefkiVersionCode
        versionName = klefkiVersion
        manifestPlaceholders["appLabel"] = "Klefki"
    }

    // Um APK por arquitetura: o leitor de QR do ML Kit traz ~5 MB de biblioteca nativa por ABI. O celular instala
    // o arm64-v8a (o armeabi-v7a cobre aparelhos 32 bits); o x86_64 é só para o emulador.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    // A release (release.yml) liga KLEFKI_REQUIRE_RELEASE_KEY para não publicar um APK assinado com a chave de debug.
    androidResources {
        localeFilters += listOf("en", "pt", "pt-rBR")
    }

    signingConfigs {
        // Chave de debug própria do repositório (senha pública "android"): nunca é o certificado do release.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        check(System.getenv("KLEFKI_REQUIRE_RELEASE_KEY") != "true" || System.getenv("KLEFKI_KEYSTORE_PATH") != null) {
            "KLEFKI_REQUIRE_RELEASE_KEY=true but KLEFKI_KEYSTORE_PATH is not set"
        }
        if (System.getenv("KLEFKI_KEYSTORE_PATH") != null) {
            create("release") {
                storeFile = file(System.getenv("KLEFKI_KEYSTORE_PATH"))
                storePassword = System.getenv("KLEFKI_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KLEFKI_KEY_ALIAS")
                keyPassword = System.getenv("KLEFKI_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["appLabel"] = "Klefki Debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sem KLEFKI_KEYSTORE_PATH (só local) o release cai na chave de debug do repositório; o CI exige a de release.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(projects.shared)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
}
