plugins {
    id("gyro.android.feature")
    id("gyro.android.hilt")
}

android {
    namespace = "dev.gyro.feature.settings"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    implementation(project(":core:aisubtitle"))
    implementation(project(":core:ui"))
    implementation(libs.androidx.appcompat)
    // Tests drive the real DataStore-backed SettingsRepository, so they declare the persistence
    // module explicitly instead of inheriting it from :core:data.
    testImplementation(project(":core:datastore"))
}
