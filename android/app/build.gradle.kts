plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dijitalite.fiyattakip"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.dijitalite.fiyattakip"
        minSdk = 26
        targetSdk = 34
        versionCode = 42
        versionName = "5.4.3"
    }
    // Sabit imza: güncellemeler eski uygulamayı silmeden üzerine kurulabilsin.
    // (Kişisel uygulama; anahtar yalnızca bu APK'nın güncellemelerini eşleştirmek için.)
    signingConfigs {
        create("sabit") {
            storeFile = file("imza.keystore")
            storePassword = "fiyattakip"
            keyAlias = "fiyattakip"
            keyPassword = "fiyattakip"
        }
    }
    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("sabit")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
