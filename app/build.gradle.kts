plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("kotlin-parcelize")
}

android {
    namespace = "io.fastpix.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.fastpix.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "android.support.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // Media3 IMA 1.11+ and the IMA SDK use java.time APIs below API 26
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "11"
    }

    dataBinding {
        enable = true
    }

    // Robolectric needs the merged assets (the custom ads playlist template)
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    // The SDK tests' HLS segments and ads
    sourceSets.getByName("test").resources.srcDir("../android-data-core-sdk/src/test/resources")
}

dependencies {
    implementation(project(":android-data-core-sdk"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)

    // ExoPlayer dependencies
    api(libs.exoplayer.core)
    api(libs.exoplayer.ui)
    api(libs.exoplayer.common)
    api(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.ima)

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    // A real Media3 player against a local server
    testImplementation(libs.androidx.media3.test.utils)
    testImplementation(libs.androidx.media3.test.utils.robolectric)
    testImplementation(libs.mockwebserver)

    // Mux
    implementation("com.mux.stats.sdk.muxstats:data-media3-at_1_1:1.11.1")
}