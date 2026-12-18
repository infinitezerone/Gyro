package dev.gyro.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

internal fun Project.configureAndroidCompose(extension: ApplicationExtension) {
    configureCommonCompose(extension)
}

internal fun Project.configureAndroidCompose(extension: LibraryExtension) {
    configureCommonCompose(extension)
}

private fun Project.configureCommonCompose(extension: CommonExtension) {
    extension.buildFeatures.compose = true
    extension.testOptions.unitTests.isIncludeAndroidResources = true
    extension.testOptions.unitTests.all { test ->
        if (System.getenv("CI") != "true") {
            test.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven.aliyun.com/repository/public",
            )
        }
    }

    // Opt-in diagnostics:
    //   ./gradlew :feature:player:compileDebugKotlin -Pgyro.compose.metrics=true
    // Output: <module>/build/compose-metrics and <module>/build/compose-reports.
    extensions.configure<ComposeCompilerGradlePluginExtension> {
        stabilityConfigurationFiles.add(
            rootProject.layout.projectDirectory.file("config/compose/compose_compiler_config.conf"),
        )
        if (providers.gradleProperty("gyro.compose.metrics").orNull == "true") {
            metricsDestination.set(project.layout.buildDirectory.dir("compose-metrics"))
            reportsDestination.set(project.layout.buildDirectory.dir("compose-reports"))
        }
    }

    dependencies {
        val composeBom = platform(libs.findLibrary("androidx-compose-bom").get())
        add("implementation", composeBom)
        add("androidTestImplementation", composeBom)
        add("androidTestImplementation", libs.findLibrary("androidx-compose-ui-test-junit4").get())

        add("testImplementation", libs.findLibrary("androidx-compose-ui-test-junit4").get())
        add("testImplementation", libs.findLibrary("androidx-test-ext-junit").get())
        add("testImplementation", libs.findLibrary("robolectric").get())
        add("debugImplementation", libs.findLibrary("androidx-compose-ui-test-manifest").get())
        add("lintChecks", libs.findLibrary("compose-lint-checks").get())
    }
}
