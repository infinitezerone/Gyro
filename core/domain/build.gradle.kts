plugins {
    id("gyro.android.library")
    id("gyro.android.hilt")
    alias(libs.plugins.kover)
}

android {
    namespace = "dev.gyro.core.domain"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    api(project(":core:engine-api"))
    implementation(project(":core:data"))
    // 用例直接消费 RemoteBrowserDispatcher / SmbDiscovery 等网络契约（network 是下层契约层）。
    implementation(project(":core:network"))

    implementation(project(":core:common"))
    implementation(libs.kotlinx.coroutines.core)

    // Tests drive a real GyroPlayerEngine against FakeMpvNativeBridge and a DataStore-backed
    // SettingsRepository, so the concrete engine and persistence modules are declared explicitly.
    testImplementation(project(":core:testing"))
    testImplementation(project(":core:engine"))
    testImplementation(project(":core:database"))
    testImplementation(project(":core:datastore"))
}
