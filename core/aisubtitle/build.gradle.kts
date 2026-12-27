plugins {
    id("gyro.android.library")
    id("gyro.android.hilt")
    alias(libs.plugins.kover)
}

android {
    namespace = "dev.gyro.core.aisubtitle"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    api(project(":core:engine-api"))
    implementation(project(":core:data"))
    implementation(project(":core:common"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(project(":core:testing"))
}
