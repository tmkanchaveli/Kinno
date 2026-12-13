package com.nuvio.tv.ui.screens.sports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import com.nuvio.tv.core.sports.SportsFixture
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal class SportsHubDateLabels(locale: Locale, private val zone: ZoneId) {
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    private val date = DateTimeFormatter.ofPattern("EEE, d MMM", locale)
    private val month = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
    fun time(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).format(time)
    fun day(value: LocalDate): String = value.format(date)
    fun month(value: YearMonth): String = value.format(month)
    fun fixtureDay(fixture: SportsFixture): LocalDate? {
        val suppliedDate = fixture.date?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
        // A date-only fixture has no instant: timezone conversion must not move it to yesterday.
        if (!fixture.timeConfirmed && suppliedDate != null) return suppliedDate
        return fixture.startMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: suppliedDate
    }
}

@Composable
internal fun rememberSportsHubDateLabels(): SportsHubDateLabels {
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0] ?: Locale.getDefault()
    val zone = ZoneId.systemDefault()
    return remember(locale, zone) { SportsHubDateLabels(locale, zone) }
}
