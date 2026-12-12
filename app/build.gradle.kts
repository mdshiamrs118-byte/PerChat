plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.perchat.app"
    compileSdk = 34
    defaultConfig { applicationId = "com.perchat.app"; minSdk = 29; targetSdk = 34; versionCode = 1; versionName = "1.1"; ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources { excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES", "META-INF/versions/**", "META-INF/*.md") } }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("org.apache.commons:commons-compress:1.26.2")
}
