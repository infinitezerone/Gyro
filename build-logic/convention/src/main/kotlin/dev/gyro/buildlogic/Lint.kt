package dev.gyro.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.dsl.Lint
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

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
            checkDependencies = true
            enable += "UnusedResources"
            error += "UnusedResources"
            configureCommonLint(this)
        }
    }
}

internal fun Project.configureAndroidLint(extension: LibraryExtension) {
    extension.apply {
        lint {
            configureCommonLint(this)
        }
    }
}

internal fun Project.configureJvmLint() {
    extensions.configure<Lint> {
        configureCommonLint(this)
    }
}

private fun configureCommonLint(lint: Lint) {
    // Dependency and toolchain freshness is a deliberate, separate decision: the version
    // catalog owns every dependency, and moving AGP or Gradle is a migration of its own,
    // so neither belongs in a check that is expected to stay green on every change.
    lint.disable += "GradleDependency"
    lint.disable += "AndroidGradlePluginVersion"
    // ABI filters come from a Gradle property provider (gyro.nativeAbis), which lint cannot
    // resolve; x86_64 is in that list, so the ChromeOS check only ever reports the gap it
    // cannot see.
    lint.disable += "ChromeOsAbiSupport"

    // Curated Slack compose-lint-checks policy (high-signal correctness & layout rules stay
    // enforced as errors so regressions fail CI immediately):
    val enforcedComposeRules = listOf(
        "ModifierParameter",
        "LocalContextResourcesRead",
        "UseOfNonLambdaOffsetOverload",
        "ComposeRememberMissing",
        "ComposeRememberContentMissing",
        "ComposeModifierReused",
        "ComposeModifierNotUsedAtRoot",
        "ComposeModifierMissing",
        "ComposeModifierWithoutDefault",
        "ComposeMultipleContentEmitters",
        "ComposeMutableParameters",
        "ComposeSlotReused",
        "ComposeContentSlotReused",
        "ComposeLambdaParameterInEffect",
        "ComposeNaming",
        "ComposeM2Api",
    )
    lint.error += enforcedComposeRules
    // Disable pure style/ergonomic checks that clash with Gyro's screen/preview conventions:
    lint.disable += "ComposePreviewPublic"
    lint.disable += "ComposeParameterOrder"
    lint.disable += "ComposeReadOnlyComposable"
    lint.disable += "ComposeViewModelForwarding"
    lint.disable += "ComposeViewModelInjection"
    lint.disable += "ComposeCompositionLocalUsage"
    lint.disable += "ComposeNonRestartableComposable"
}
