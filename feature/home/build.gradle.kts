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
    // 首页壳只负责装配三个 Tab 业务模块；具体页面与 ViewModel 都住在各自的 Feature 里。
    implementation(project(":feature:library"))
    implementation(project(":feature:remote"))
    implementation(project(":feature:playlist"))
    implementation(project(":core:domain"))
    implementation(project(":core:navigation"))
    implementation(project(":core:ui"))
}
