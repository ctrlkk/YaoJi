package io.github.ctrlkk.yaoji

import android.content.Context
import android.text.format.DateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// Match the selected translation even when the primary system language is unsupported.
private fun Context.displayLocale(): Locale {
    val language = getString(R.string.language_tag)
    val locales = resources.configuration.locales
    for (i in 0 until locales.size()) if (locales[i].language == language) return locales[i]
    return Locale.forLanguageTag(language)
}

internal fun Context.weekday(day: Int, style: TextStyle = TextStyle.SHORT) =
    DayOfWeek.of(day).getDisplayName(style, displayLocale())

internal fun Context.displayDate(date: LocalDate, skeleton: String): String {
    val locale = displayLocale()
    val pattern = DateFormat.getBestDateTimePattern(locale, skeleton)
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}
