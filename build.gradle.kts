plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.baselineprofile) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kover)
    id("gyro.verify.boundaries")
}

dependencies {
    kover(project(":core:engine"))
    kover(project(":core:domain"))
}

allprojects {
    plugins.withId("org.jetbrains.kotlinx.kover") {
        extensions.configure<kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension> {
            reports {
                filters {
                    excludes {
                        classes(
                            "*.BuildConfig",
                            "*_Factory*",
                            "*_MembersInjector*",
                            "*Hilt_*",
                            "*_HiltModules*",
                            "dagger.hilt.*",
                        )
                    }
                }
                verify {
                    rule {
                        minBound(75)
                    }
                }
            }
        }
    }
}
