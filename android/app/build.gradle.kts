plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Each CI build gets a higher version number so it installs over the last one.
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.vajra.agent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vajra.agent"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        // Address of the Vajra Free proxy (server/free-proxy), from the repo variable VAJRA_FREE_URL.
        buildConfigField("String", "FREE_URL", "\"${System.getenv("VAJRA_FREE_URL") ?: ""}\"")
        // Phones are ARM: the phone app carries only ARM libraries (it was 115 MB with the emulator's x86 ones, Dec 19 2026).
        // Emulator test builds pass -Pvajra.abis=x86_64 (android.yml publishes that APK to the "latest-emulator" release).
        ndk { abiFilters += ((project.findProperty("vajra.abis") as String?) ?: "arm64-v8a,armeabi-v7a").split(",").map { it.trim() } }
    }

    buildFeatures {
        buildConfig = true
    }

    // Signing: the key file below is encrypted; its password lives only in the GitHub secret
    // VAJRA_KEY_PASSWORD, so CI builds can update the installed app. Without the password
    // (anyone else's build), Android's normal debug key is used instead.
    val keyPassword = System.getenv("VAJRA_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (keyPassword != null) create("vajra") {
            storeFile = file("vajra-release.p12")
            storeType = "PKCS12"
            storePassword = keyPassword
            keyAlias = "vajra"
            this.keyPassword = keyPassword
        }
    }

    buildTypes {
        getByName("debug") {
            if (keyPassword != null) signingConfig = signingConfigs.getByName("vajra")
            // Code shrinking (R8): drops library code Vajra never calls. Rules keep the on-phone AI (LiteRT-LM), text
            // recognition (ML Kit) and all of Vajra's own classes; names aren't obfuscated, so logs stay readable.
            // OFF again (Dec 19 2026): the first shrunk build lost screen access on Harshad's phone. Keep rules in
            // proguard-rules.pro stay for a later, tested try; switch on only with a device check.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Google's on-device LLM runtime (runs Gemma 4 E2B locally).
    implementation("com.google.ai.edge.litertlm:litertlm-android:latest.release")
    // FileProvider, to share screenshots with Google Lens and other apps.
    implementation("androidx.core:core:1.15.0")
    // On-device OCR (Vajra's "eyes"): the models are bundled in the APK, nothing is sent anywhere.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")

    // Unit tests for how Vajra understands commands (src/test). org.json is real here,
    // because Android's own copy is only a stub in JVM tests.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
