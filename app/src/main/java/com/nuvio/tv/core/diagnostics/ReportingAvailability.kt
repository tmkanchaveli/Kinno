package com.nuvio.tv.core.diagnostics

import com.nuvio.tv.BuildConfig

internal object ReportingAvailability {
    val crashReports = BuildConfig.SENTRY_DSN.isNotBlank()
    val playbackReports = BuildConfig.PLAYBACK_REPORTS_BASE_URL.isNotBlank()
}
