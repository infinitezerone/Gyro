plugins {
    id("gyro.android.library")
    id("gyro.android.compose")
}

android {
    namespace = "dev.gyro.core.designsystem"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // ACCESS_LOCAL_NETWORK 权限包装（rememberLocalNetworkPermissionRunner）需要 ActivityResult API。
    implementation(libs.androidx.activity.compose)

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(project(":core:testing"))
}
