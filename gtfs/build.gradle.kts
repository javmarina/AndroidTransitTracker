plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.javmarina.gtfs"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.gtfs.realtime.bindings)
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
}
