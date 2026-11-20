package dev.gyro.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Project

/*
 * Shared Android Lint policy.
 *
 * Lint only ever ran in its `lintVitalRelease` form before this, which reports fatal issues and
 * silently drops every warning tier check, so nothing in the warning tier (UnusedResources
 * included) could ever surface. Both machine readable reports are on so a CI run can publish
 * findings without parsing console output.
 *
 * `checkDependencies` and `UnusedResources` are applied to the application module only: an unused
 * resource can only be proven against the whole app graph, and a library analysed on its own sees
 * its own resources with no knowledge of the dependents that may be the only users. Analysing the
 * app with its dependencies in scope is what makes that check trustworthy instead of noisy.
 */
internal fun Project.configureAndroidLint(extension: ApplicationExtension) {
    extension.apply {
        lint {
            xmlReport = true
            sarifReport = true
            checkDependencies = true
            enable += "UnusedResources"
            disable += "GradleDependency"
        }
    }
}

internal fun Project.configureAndroidLint(extension: LibraryExtension) {
    extension.apply {
        lint {
            xmlReport = true
            sarifReport = true
            disable += "GradleDependency"
        }
    }
}
