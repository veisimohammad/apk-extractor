package com.example.util

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.LanguageOption
import java.text.DateFormat
import java.util.Date
import java.util.Locale

object LocaleHelper {

    fun resolveLocale(languageOption: LanguageOption): Locale = when (languageOption) {
        LanguageOption.ENGLISH -> Locale("en")
        LanguageOption.PERSIAN -> Locale("fa")
        LanguageOption.SYSTEM -> Locale.getDefault()
    }

    fun isPersianLocale(locale: Locale): Boolean =
        locale.language.equals("fa", ignoreCase = true)

    fun layoutDirectionFor(locale: Locale): LayoutDirection =
        if (isPersianLocale(locale) || locale.language in setOf("ar", "he", "ur")) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }

    fun createLocalizedContext(baseContext: Context, locale: Locale): Context {
        val config = Configuration(baseContext.resources.configuration)
        config.setLocales(LocaleList(locale))
        config.setLayoutDirection(locale)
        return baseContext.createConfigurationContext(config)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatDate(timestampMillis: Long, locale: Locale): String {
        if (timestampMillis <= 0L) return "—"
        return DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(timestampMillis))
    }

    fun isolateLtr(text: String): String = "\u2066$text\u2069"
}
