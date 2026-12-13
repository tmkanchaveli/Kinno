package com.nuvio.tv.core.util

private val HOURS_PATTERN = Regex("(\\d+)\\s*h")
private val MINUTES_PATTERN = Regex("(\\d+)\\s*m(?:in)?")

fun parseRuntimeMinutes(runtime: String?): Int? {
    val normalized = runtime?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val hours = HOURS_PATTERN.find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val minutes = MINUTES_PATTERN.find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (hours != null || minutes != null) return (hours ?: 0) * 60 + (minutes ?: 0)
    return normalized.filter(Char::isDigit).toIntOrNull()
}
