plugins {
    id("gyro.android.library")
}

android {
    namespace = "dev.gyro.core.a2ui"

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

// a2ui is 1.0.0-alpha: every artifact must stay on one version, because a2ui-engine pins
// a2ui-model with an exact range. material3-a2ui is deliberately NOT used: it pins
// material3 to an alpha exact version that conflicts with the compose BOM in this repo.
dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.a2ui.model)
    implementation(libs.androidx.a2ui.engine)
    implementation(libs.androidx.a2ui.compose.ui)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
