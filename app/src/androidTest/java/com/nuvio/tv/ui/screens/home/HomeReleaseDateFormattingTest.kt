package com.nuvio.tv.ui.screens.home

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.ContentType
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeReleaseDateFormattingTest {
    @Test fun cachedFormatterMatchesPriorAndroidOutputAcrossLocaleAndZoneChanges() {
        val date = LocalDate.of(2026, 6, 15)
        val locales = listOf(Locale.US, Locale.forLanguageTag("pl-PL"), Locale.forLanguageTag("ka-GE"), Locale.US)
        val zones = listOf(ZoneId.of("UTC"), ZoneId.of("America/Los_Angeles"), ZoneId.of("Pacific/Auckland"))
        repeat(2) {
            locales.forEach { locale -> zones.forEach { zone ->
                val prior = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale)
                    .apply { timeZone = TimeZone.getTimeZone(zone) }
                    .format(Date(date.atStartOfDay(zone).toInstant().toEpochMilli()))
                assertEquals(prior, formatModernHomeReleaseDate(date, locale, zone))
                assertEquals(prior, formatModernHomeReleaseDate(date, locale, zone))
            } }
        }
    }

    @Test fun dateOnlyAndOffsetDatesKeepCalendarSemanticsAndInvalidFallback() {
        assertEquals(LocalDate.of(2024, 2, 29), parseModernHomeReleaseDate("2024-02-29"))
        assertEquals(LocalDate.of(2026, 6, 15), parseModernHomeReleaseDate("2026-06-15T00:30:00+14:00"))
        assertNull(parseModernHomeReleaseDate("2026-02-29"))
        assertNull(parseModernHomeReleaseDate("not-a-date"))
        assertEquals("2026", extractYearText(ContentType.MOVIE, "2026", "not-a-date"))
        assertEquals("2020–2026", extractYearText(ContentType.SERIES, "2020–2026", "2026-06-15"))
    }
}
