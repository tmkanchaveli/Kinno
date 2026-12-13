package com.nuvio.tv.core.tmdb

import java.time.LocalDate

private val NETWORK_DATE_PATTERN = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

/** A full, valid first-air date is required; a year or popularity is not evidence of release. */
internal fun isReleasedNetworkDate(date: String?, today: String = LocalDate.now().toString()): Boolean {
    if (date == null || !NETWORK_DATE_PATTERN.matches(date)) return false
    return runCatching { !LocalDate.parse(date).isAfter(LocalDate.parse(today)) }.getOrDefault(false)
}
