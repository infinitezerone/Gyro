plugins {
    id("gyro.android.library")
    id("gyro.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.gyro.core.network"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))

    // The module owns the app-wide HTTP surface: the base client and Retrofit builder live here,
    // per-source clients derive from the base via newBuilder() and share its connection pool.
    api(libs.okhttp)
    api(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.kotlinx.serialization.json)
    api(libs.okhttp.digest)
    implementation(libs.smbj)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.mockwebserver)
    testImplementation(project(":core:testing"))
}
