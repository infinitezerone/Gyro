pluginManagement {
    // Aliyun mirrors accelerate downloads from China but are unreliable from GitHub Actions'
    // overseas runners (2026-11-15: KSP resolution failed on CI while the same cold-cache
    // resolution succeeded locally). GitHub Actions sets CI=true; local builds keep the mirrors.
    val useAliyunMirror = System.getenv("CI") != "true"
    includeBuild("build-logic")
    repositories {
        if (useAliyunMirror) {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/public")
        }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    val useAliyunMirror = System.getenv("CI") != "true"
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    url = uri(settingsDir.resolve("third-party/maven"))
                }
            }
            filter {
                includeGroup("com.k2fsa")
            }
        }
        if (useAliyunMirror) {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/public")
        }
        google()
        mavenCentral()
    }
}

plugins {
    id("com.android.settings") version "9.3.2"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

android {
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    minSdk = 29
    targetSdk = 37
}

rootProject.name = "Gyro"

include(":app")
include(":baselineprofile")
include(":core:common")
include(":core:model")
include(":core:database")
include(":core:datastore")
include(":core:network")
include(":core:data")
include(":core:navigation")
include(":core:domain")
include(":core:playback")
include(":core:aisubtitle")
include(":core:engine-api")
include(":core:engine")
include(":core:ai-runtime")
include(":core:designsystem")
include(":core:ui")
include(":core:testing")
include(":feature:settings")
include(":feature:player")
include(":feature:remote")
include(":feature:library")
include(":feature:playlist")
include(":feature:history")
include(":feature:search")
include(":feature:downloads")
include(":feature:browser")
