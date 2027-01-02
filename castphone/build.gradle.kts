plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mahmoudadel.mascast.phone"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mahmoudadel.mascast.phone"
        minSdk = 23
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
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
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("shared")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    applicationVariants.all {
        outputs.all {
            val out = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            out.outputFileName = "MasCast-Phone-${versionName}-${buildType.name}.apk"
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
}
