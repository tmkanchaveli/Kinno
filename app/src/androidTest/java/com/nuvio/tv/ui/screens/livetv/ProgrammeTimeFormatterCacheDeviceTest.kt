package com.nuvio.tv.ui.screens.livetv

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgrammeTimeFormatterCacheDeviceTest {
    private fun platform(millis: Long, dateOnly: Boolean, locale: Locale, zone: TimeZone) =
        (if (dateOnly) DateFormat.getDateInstance(DateFormat.SHORT, locale)
        else DateFormat.getTimeInstance(DateFormat.SHORT, locale)).apply { timeZone = zone }.format(Date(millis))

    @Test fun realAndroidFormattersPreserveLocaleTimeZoneAndDaylightSavingOutput() {
        val cache = ProgrammeTimeFormatterCache()
        val instants = listOf("2026-03-08T06:59:00Z", "2026-03-08T07:01:00Z",
            "2026-11-01T05:59:00Z", "2026-11-01T06:01:00Z")
        for (locale in listOf(Locale.US, Locale.UK, Locale.forLanguageTag("ka-GE"), Locale.forLanguageTag("ar-EG"))) {
            for (zoneId in listOf("UTC", "Asia/Tbilisi", "America/New_York")) {
                val zone = TimeZone.getTimeZone(zoneId)
                for (dateOnly in listOf(false, true)) for (instant in instants) {
                    val millis = Instant.parse(instant).toEpochMilli()
                    assertEquals("$locale/$zoneId/$dateOnly/$instant", platform(millis, dateOnly, locale, zone),
                        cache.format(millis, dateOnly, locale, zone))
                }
            }
        }
    }

    @Test fun sharedFormattingReusesObjectsForDistinctVisibleProgrammeTimes() {
        val millis = Instant.parse("2026-11-16T12:00:00Z").toEpochMilli()
        val zone = TimeZone.getTimeZone("Asia/Tbilisi")
        // Warm the platform formatting implementation before either measured synthetic loop.
        repeat(8) { platform(millis, false, Locale.UK, zone); platform(millis, true, Locale.UK, zone) }
        var created = 0
        val cache = ProgrammeTimeFormatterCache { dateOnly, locale ->
            created++
            if (dateOnly) DateFormat.getDateInstance(DateFormat.SHORT, locale) else DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        }
        val start = SystemClock.elapsedRealtimeNanos()
        val expected = (0 until 64).flatMap { index ->
            listOf(false, true).map { platform(millis + index * 1_800_000L, it, Locale.UK, zone) }
        }
        val oldNanos = SystemClock.elapsedRealtimeNanos() - start
        val sharedStart = SystemClock.elapsedRealtimeNanos()
        val actual = (0 until 64).flatMap { index ->
            listOf(false, true).map { cache.format(millis + index * 1_800_000L, it, Locale.UK, zone) }
        }
        val sharedNanos = SystemClock.elapsedRealtimeNanos() - sharedStart
        assertEquals(expected, actual)
        assertEquals("Two styles must create two formatters, not one per timestamp", 2, created)
        // Diagnostic only: debug synthetic throughput is not navigation/optimized-TV acceptance.
        Log.i("KinnoTimeFormat", "synthetic_values=128 old_formatters=128 cached_formatters=$created old_us=${oldNanos / 1000} cached_us=${sharedNanos / 1000}")
    }
}
