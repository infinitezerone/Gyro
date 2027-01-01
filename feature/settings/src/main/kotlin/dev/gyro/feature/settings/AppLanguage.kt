package dev.gyro.feature.settings

import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import dev.gyro.core.designsystem.R

/**
 * In-app language (AppCompat per-app locale).
 *
 * Resources only have `values` (Simplified Chinese) and `values-en`, and options are fixed to 'follow system / Simplified Chinese /
 * English'; persistence is handled by AppCompat's autoStoreLocales (see AppLocalesMetadataHolderService in AndroidManifest),
 * which survives process death.
 */
internal data class AppLanguageOption(
    /** BCP 47 language tag; empty string means follow system. */
    val tag: String,
    @StringRes val labelRes: Int,
)

internal val AppLanguageOptions: List<AppLanguageOption> = listOf(
    AppLanguageOption(tag = "", labelRes = R.string.settings_language_system),
    AppLanguageOption(tag = "zh-CN", labelRes = R.string.settings_language_zh),
    AppLanguageOption(tag = "en", labelRes = R.string.settings_language_en),
)

/** Current in-app language tag; empty string means follow system. */
internal fun currentAppLanguageTag(): String =
    AppCompatDelegate.getApplicationLocales().toLanguageTags()

internal fun applyAppLanguage(tag: String) {
    val locales = if (tag.isBlank()) {
        LocaleListCompat.getEmptyLocaleList()
    } else {
        LocaleListCompat.forLanguageTags(tag)
    }
    AppCompatDelegate.setApplicationLocales(locales)
}
