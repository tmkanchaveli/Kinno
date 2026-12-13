package com.nuvio.tv.ui.screens.livetv

import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ProgrammeTimeFormatterCacheTest {
    private val now = Instant.parse("2026-11-16T12:34:00Z").toEpochMilli()
    private val utc = TimeZone.getTimeZone("UTC")
    private fun platform(millis: Long, dateOnly: Boolean, locale: Locale, zone: TimeZone) =
        (if (dateOnly) DateFormat.getDateInstance(DateFormat.SHORT, locale)
        else DateFormat.getTimeInstance(DateFormat.SHORT, locale)).apply { timeZone = zone }.format(Date(millis))

    @Test fun visibleProgrammeTimestampsShareOneFormatterPerStyle() {
        var created = 0
        val cache = ProgrammeTimeFormatterCache { dateOnly, locale ->
            created++
            if (dateOnly) DateFormat.getDateInstance(DateFormat.SHORT, locale) else DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        }
        repeat(64) { index ->
            val millis = now + index * 1_800_000L
            for (dateOnly in listOf(false, true)) {
                assertEquals(platform(millis, dateOnly, Locale.US, utc), cache.format(millis, dateOnly, Locale.US, utc))
            }
        }
        assertEquals("128 timestamp/style combinations need only two formatting objects", 2, created)
    }

    @Test fun localeAndTimeZoneChangesKeepPlatformFormatting() {
        val cache = ProgrammeTimeFormatterCache()
        for (locale in listOf(Locale.US, Locale.UK, Locale.forLanguageTag("ka-GE"), Locale.forLanguageTag("ar-EG"))) {
            for (id in listOf("UTC", "Asia/Tbilisi", "America/New_York")) {
                val zone = TimeZone.getTimeZone(id)
                for (dateOnly in listOf(false, true)) {
                    assertEquals(platform(now, dateOnly, locale, zone), cache.format(now, dateOnly, locale, zone))
                }
            }
        }
    }

    @Test fun daylightSavingTransitionsUseTheTimestampOffset() {
        val cache = ProgrammeTimeFormatterCache()
        val zone = TimeZone.getTimeZone("America/New_York")
        for (instant in listOf("2026-03-08T06:59:00Z", "2026-03-08T07:01:00Z",
            "2026-11-01T05:59:00Z", "2026-11-01T06:01:00Z")) {
            val millis = Instant.parse(instant).toEpochMilli()
            assertEquals(platform(millis, false, Locale.US, zone), cache.format(millis, false, Locale.US, zone))
        }
    }

    @Test fun changedRulesWithTheSameZoneIdDoNotReuseOldOffsets() {
        val cache = ProgrammeTimeFormatterCache()
        val zone = SimpleTimeZone(0, "same-id")
        val before = cache.format(now, false, Locale.US, zone)
        zone.rawOffset = 3 * 60 * 60 * 1000
        val after = cache.format(now, false, Locale.US, zone)
        assertNotEquals(before, after)
        assertEquals(platform(now, false, Locale.US, zone), after)
        assertEquals(before, cache.format(now, false, Locale.US, SimpleTimeZone(0, "same-id")))
    }

    @Test fun capacityEvictsTheLeastRecentlyUsedFormattingContext() {
        var created = 0
        val cache = ProgrammeTimeFormatterCache(capacity = 2) { _, locale ->
            created++; DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        }
        cache.format(now, false, Locale.US, utc)
        cache.format(now, false, Locale.UK, utc)
        cache.format(now, false, Locale.US, utc)
        cache.format(now, false, Locale.FRANCE, utc)
        cache.format(now, false, Locale.US, utc)
        assertEquals(3, created)
        cache.format(now, false, Locale.UK, utc)
        assertEquals(4, created)
    }

    @Test fun concurrentCallersNeverShareMutableDateFormatInstances() {
        val created = AtomicInteger()
        val cache = ProgrammeTimeFormatterCache { dateOnly, locale ->
            created.incrementAndGet()
            if (dateOnly) DateFormat.getDateInstance(DateFormat.SHORT, locale) else DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        }
        val ready = CountDownLatch(3)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val futures = (0..2).map { worker -> executor.submit {
                ready.countDown()
                check(start.await(5, TimeUnit.SECONDS))
                repeat(100) { index ->
                    val millis = now + (worker * 100 + index) * 60_000L
                    for (dateOnly in listOf(false, true)) {
                        assertEquals(platform(millis, dateOnly, Locale.US, utc), cache.format(millis, dateOnly, Locale.US, utc))
                    }
                }
            } }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals(6, created.get())
        } finally { start.countDown(); executor.shutdownNow() }
    }
}
