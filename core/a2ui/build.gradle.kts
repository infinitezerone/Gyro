plugins {
    id("gyro.android.library")
    id("gyro.android.compose")
}

android {
    namespace = "dev.gyro.core.a2ui"

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

// a2ui is 1.0.0-alpha: every artifact must stay on one version, because a2ui-engine pins
// a2ui-model with an exact range. material3-a2ui:1.0.0-alpha03 depends on material3 1.5.0,
// which is the version the compose BOM already resolves, so it no longer conflicts.
dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.a2ui.model)
    implementation(libs.androidx.a2ui.engine)
    implementation(libs.androidx.a2ui.compose.runtime)
    implementation(libs.androidx.a2ui.compose.ui)
    // A2uiSurface and the ready-made Material 3 Basic Catalog.
    implementation(libs.androidx.material3.a2ui)
    implementation(libs.androidx.compose.material3)

    // v1.0 -> v0.9.1 message rewriting works on a JSON tree, so it needs no plugin.
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.a2ui.compose.ui.testing)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
