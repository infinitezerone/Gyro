plugins {
    id("gyro.android.feature")
    id("gyro.android.hilt")
}

android {
    namespace = "dev.gyro.feature.home"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    implementation(project(":feature:library"))
    implementation(project(":feature:remote"))
    implementation(project(":feature:playlist"))
    implementation(project(":core:domain"))
    // Still needed by the old HomeScreen sources until the next commit moves them out.
    implementation(libs.coil.compose)
}
