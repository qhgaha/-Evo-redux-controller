plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.evo.mapper"
    compileSdk = 35
    defaultConfig { applicationId = "com.evo.mapper"; minSdk = 34; targetSdk = 35; versionCode = 8; versionName = "0.3.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
