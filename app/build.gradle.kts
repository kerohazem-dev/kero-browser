plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val abi = (project.findProperty("abi") as String?) ?: "arm64-v8a"
val geckoVersion = "145.0.20251124145406"

android {
    namespace = "com.kerohazem.kerobrowser"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.kerohazem.kerobrowser"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "1.4.1"
        ndk { abiFilters += listOf(abi) }
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview-$abi:$geckoVersion")
}
