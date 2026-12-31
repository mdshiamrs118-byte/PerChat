plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.perchat.app"
    compileSdk = 34
    defaultConfig { applicationId = "com.perchat.app"; minSdk = 29; targetSdk = 34; versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: ((System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0) + 10); versionName = "3.1.1"; ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } }
    signingConfigs {
        create("fixed") {
            storeFile = file("perchat.keystore")
            storePassword = "perchat123"
            keyAlias = "perchat"
            keyPassword = "perchat123"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("fixed") }
        getByName("release") {
            signingConfig = signingConfigs.getByName("fixed")
            // R8 shrinks unused library code. If a release build ever misbehaves, set this back to false.
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")   // real org.json for local tests (Android's is a stub there)
}
