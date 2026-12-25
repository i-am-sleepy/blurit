import java.util.Properties

plugins { id("com.android.application") }
val ks = Properties().apply { rootProject.file("keystore.properties").inputStream().use { load(it) } }
android {
    namespace = "lite"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.blurit.lite"; minSdk = 34; targetSdk = 36; versionCode = 4; versionName = "lite4"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs { create("r") {
        storeFile = rootProject.file(ks.getProperty("storeFile")); storePassword = ks.getProperty("storePassword")
        keyAlias = ks.getProperty("keyAlias"); keyPassword = ks.getProperty("keyPassword")
    } }
    buildTypes { release { signingConfig = signingConfigs.getByName("r") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies { implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2") }
