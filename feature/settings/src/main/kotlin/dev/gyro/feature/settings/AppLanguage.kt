package dev.gyro.feature.settings

import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import dev.gyro.core.designsystem.R

/**
 * 应用内语言（AppCompat per-app locale）。
 *
 * 资源只有 `values`（简体中文）与 `values-en` 两套，可选项固定为「跟随系统 / 简体中文 /
 * English」；实际持久化交给 AppCompat 的 autoStoreLocales（见 AndroidManifest 里的
 * AppLocalesMetadataHolderService），进程被杀后依然生效。
 */
internal data class AppLanguageOption(
    /** BCP 47 语言标签；空串表示跟随系统。 */
    val tag: String,
    @StringRes val labelRes: Int,
)

internal val AppLanguageOptions: List<AppLanguageOption> = listOf(
    AppLanguageOption(tag = "", labelRes = R.string.settings_language_system),
    AppLanguageOption(tag = "zh-CN", labelRes = R.string.settings_language_zh),
    AppLanguageOption(tag = "en", labelRes = R.string.settings_language_en),
)

/** 当前应用内语言标签；空串表示跟随系统。 */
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
