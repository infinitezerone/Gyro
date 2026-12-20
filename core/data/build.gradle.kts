plugins {
    id("gyro.android.library")
    id("gyro.android.hilt")
}

android {
    namespace = "dev.gyro.core.data"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    api(project(":core:common"))
    api(project(":core:model"))
    api(libs.coil.video)
    implementation(libs.apache.commons.compress)
    implementation(libs.coil.network.core)
    // Persistence stays an implementation detail: consumers observe repository interfaces, they
    // must not reach for GyroDatabase/DAO/DataStore factories directly.
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    // Remote source clients live here; the resolver contract lives in :core:model — the only
    // layer that both the engine (consumer) and this module (implementation) may see.

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.mockwebserver)
    testImplementation(project(":core:testing"))
}
