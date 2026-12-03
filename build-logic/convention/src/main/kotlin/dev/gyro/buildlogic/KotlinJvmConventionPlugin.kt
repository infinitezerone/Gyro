package dev.gyro.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project

class KotlinJvmConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        with(pluginManager) {
            apply("java-library")
            apply("org.jetbrains.kotlin.jvm")
            apply("com.android.lint")
        }
        configureKotlinJvm()
        configureJvmLint()
        configureDetekt()
    }
}
