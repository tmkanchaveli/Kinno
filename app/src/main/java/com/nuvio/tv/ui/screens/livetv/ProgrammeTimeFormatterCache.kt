package com.nuvio.tv.ui.screens.livetv

import java.text.DateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import java.util.TimeZone

/** Formatting objects only, bounded per thread because DateFormat mutates its internal Calendar. */
internal class ProgrammeTimeFormatterCache(
    private val capacity: Int = 8,
    private val create: (Boolean, Locale) -> DateFormat = { dateOnly, locale ->
        if (dateOnly) DateFormat.getDateInstance(DateFormat.SHORT, locale)
        else DateFormat.getTimeInstance(DateFormat.SHORT, locale)
    },
) {
    private data class Key(val dateOnly: Boolean, val locale: Locale, val zoneId: String)
    private val perThread = object : ThreadLocal<LinkedHashMap<Key, DateFormat>>() {
        override fun initialValue() = LinkedHashMap<Key, DateFormat>(capacity, .75f, true)
    }

    init { require(capacity > 0) }

    fun format(millis: Long, dateOnly: Boolean, locale: Locale, zone: TimeZone): String {
        val formatters = checkNotNull(perThread.get())
        val key = Key(dateOnly, locale, zone.id)
        val formatter = formatters[key]?.takeIf { it.timeZone.hasSameRules(zone) }
            ?: create(dateOnly, locale).also {
                // Never retain a caller's mutable TimeZone instance.
                it.timeZone = zone.clone() as TimeZone
                formatters[key] = it
                if (formatters.size > capacity) formatters.remove(formatters.keys.first())
            }
        return formatter.format(Date(millis))
    }
}
