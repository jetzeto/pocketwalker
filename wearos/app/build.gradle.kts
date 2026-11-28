plugins { id("com.android.application") }
android {
    namespace = "org.jetzeto.pocketwalkerwear"
    compileSdk = 36
    ndkVersion = "28.0.13004108"
    defaultConfig {
        applicationId = "org.jetzeto.pocketwalkerwear"
        minSdk = 30
        targetSdk = 36
        versionCode = 12
        versionName = "0.12-audio-producer"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildTypes { getByName("debug") { isDebuggable = true } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies { implementation("com.google.zxing:core:3.5.3") }
