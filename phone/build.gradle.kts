plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mahmoudadel.masbrowser.phone"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mahmoudadel.masbrowser.phone"
        minSdk = 23
        targetSdk = 34
        versionCode = 26
        versionName = "0.1.25"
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
            out.outputFileName = "MasBrowser-Phone-${versionName}-${buildType.name}.apk"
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
}
