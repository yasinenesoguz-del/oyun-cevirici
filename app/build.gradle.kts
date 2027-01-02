plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

val ciRevision = providers.gradleProperty("ciRevision").orNull?.toInt()
val preview = providers.gradleProperty("installPreview").isPresent
val universal = providers.gradleProperty("universalApk").isPresent
val emulator = providers.gradleProperty("emulatorTest").isPresent

android {
    namespace = "com.ceviri.oyun"
    compileSdk = 34

    defaultConfig {
        applicationId = if (preview) "com.ceviri.oyun.preview" else "com.ceviri.oyun"
        minSdk = 26
        targetSdk = 34
        versionCode = ciRevision ?: 1
        versionName = if (ciRevision != null) "1.1.$ciRevision" else "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += when {
                universal -> listOf("arm64-v8a", "x86_64")
                emulator -> listOf("x86_64")
                else -> listOf("arm64-v8a")
            }
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA"
            )
        }
    }

    buildFeatures {
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

chaquopy {
    defaultConfig {
        version = "3.11"
        extractPackages("gamet_mobile")
        pip {
            install("deep-translator")
            install("beautifulsoup4")
        }
    }
}

dependencies {
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.android.tools.build:apksig:8.5.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
    implementation("io.github.eix128:sentencepiece4j:1.0.2")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}

