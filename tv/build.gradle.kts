plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mahmoudadel.masbrowser.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mahmoudadel.masbrowser.tv"
        minSdk = 23
        targetSdk = 34
        versionCode = 17
        versionName = "0.1.16"
    }

    val keystoreFile = rootProject.file(providers.gradleProperty("MAS_KEYSTORE_FILE").get())
    signingConfigs {
        create("shared") {
            storeFile = keystoreFile
            storePassword = providers.gradleProperty("MAS_KEYSTORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("MAS_KEY_ALIAS").get()
            keyPassword = providers.gradleProperty("MAS_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    applicationVariants.all {
        outputs.all {
            val out = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            out.outputFileName = "MasBrowser-TV-${versionName}-${buildType.name}.apk"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-stdlib:1.9.24")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.core:core:1.13.1")
}
