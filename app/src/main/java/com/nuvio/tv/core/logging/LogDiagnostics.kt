package com.nuvio.tv.core.logging

import java.net.URI

/** Diagnostics never need playable locations, account credentials, or HTTP header values. */
fun redactDiagnosticText(value: String): String {
    val normalized = value.replace("\\/", "/")
    val withoutHeaders = normalized.lineSequence().joinToString("\n") { line ->
        if (Regex("(?i)\\b(?:headers|https?-headers?|http-header-fields|requestheaders|responseheaders|headersjson|authorization|proxy-authorization|cookie|set-cookie)\\b\\s*[\"']?\\s*[:=]").containsMatchIn(line)) {
            "[redacted HTTP headers]"
        } else line
    }
    return withoutHeaders
        .replace(Regex("(?i)[a-z][a-z0-9+.-]*://[^\\s<>\"']+"), "[redacted-url]")
        .replace(Regex("(?i)https?(?:%3a|%253a)(?:(?:%2f|%252f)){2}[^\\s<>\"']+"), "[redacted-url]")
        .replace(Regex("(?i)/(?:live|movie|series)/[^\\s<>\"']+"), "[redacted-stream-path]")
        .replace(Regex("(?i)[\"']?\\b(username|password|passwd|token|access_token|refresh_token|api[_-]?key|session[_-]?id|mac)\\b[\"']?\\s*[:=]\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s,;}]+)"), "$1=[redacted]")
        .replace(Regex("(?i)\\b(?:Bearer|Basic)\\s+[A-Za-z0-9+/=_~.%-]+"), "[redacted authorization]")
}

fun String?.rawForLog(): String =
    this?.let(::redactDiagnosticText) ?: "(null)"

fun String?.urlForLog(): String {
    if (this == null) return "(null)"
    return runCatching { URI(this).host?.takeIf(String::isNotBlank) }.getOrNull()
        ?.let { "host=$it" } ?: "[redacted-url]"
}

fun String?.bodySnippetForLog(maxLength: Int = Int.MAX_VALUE): String {
    val value = this?.let(::redactDiagnosticText) ?: return "(null)"
    if (value.isBlank()) return value
    return if (value.length <= maxLength) value else "${value.take(maxLength)}..."
}

fun Throwable.diagnosticSummary(): String {
    val parts = mutableListOf<String>()
    var current: Throwable? = this
    while (current != null && parts.size < 6) {
        val name = current.javaClass.simpleName.ifBlank { current.javaClass.name }
        val message = current.message.bodySnippetForLog()
        parts.add("$name: $message")
        current = current.cause
    }
    return parts.joinToString(" <- ")
}
