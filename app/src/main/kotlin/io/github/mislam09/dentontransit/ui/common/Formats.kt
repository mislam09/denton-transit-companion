package io.github.mislam09.dentontransit.ui.common

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.mislam09.dentontransit.R
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formats times in the agency's time zone, whatever zone the phone is in, following the phone's 12/24-hour setting. */
class Formats(private val zone: ZoneId, val is24Hour: Boolean, locale: Locale) {
    private fun formatter(skeleton: String, locale: Locale) =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    private val timeFormat = formatter(if (is24Hour) "Hm" else "hma", locale)
    private val dateFormat = formatter("EEEMMMd", locale)
    private val fullDateFormat = formatter("yMMMd", locale)

    fun time(instant: Instant): String = time(instant.atZone(zone).toLocalTime())

    fun time(time: LocalTime): String = timeFormat.format(time)

    fun date(date: LocalDate): String = dateFormat.format(date)

    fun date(instant: Instant): String = date(instant.atZone(zone).toLocalDate())

    fun fullDate(date: LocalDate): String = fullDateFormat.format(date)

    fun dateAndTime(instant: Instant): String = "${fullDate(instant.atZone(zone).toLocalDate())}, ${time(instant)}"
}

val LocalFormats = compositionLocalOf<Formats> { error("No Formats provided") }

@Composable
fun rememberFormats(zone: ZoneId): Formats {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(zone, locale, is24Hour) { Formats(zone, is24Hour, locale) }
}

/** Whole minutes, rounded up so that a walk or ride is never shown shorter than it is. */
@Composable
fun durationText(duration: Duration): String {
    val minutes = (duration.seconds + 59) / 60
    return if (minutes < 60) {
        stringResource(R.string.duration_minutes, minutes)
    } else {
        stringResource(R.string.duration_hours_minutes, minutes / 60, minutes % 60)
    }
}
