package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nuvio.tv.core.logging.diagnosticSummary
import com.nuvio.tv.core.logging.redactDiagnosticText
import java.util.concurrent.ConcurrentLinkedDeque

@OptIn(UnstableApi::class)
class LoggingDataSource(
    private val upstream: DataSource,
    private val site: String
) : DataSource by upstream, androidx.media3.common.ByteBufferDataReader {

    // Interface delegation only covers DataSource, so without these the cache sees an upstream that
    // cannot do buffer reads and throws once a read crosses from a cached span back to the network.
    override fun supportsByteBufferRead(): Boolean =
        upstream is androidx.media3.common.ByteBufferDataReader && upstream.supportsByteBufferRead()

    override fun read(buffer: java.nio.ByteBuffer, length: Int): Int =
        (upstream as androidx.media3.common.ByteBufferDataReader).read(buffer, length)

    override fun open(dataSpec: DataSpec): Long {
        val t0 = SystemClock.elapsedRealtime()
        val host = dataSpec.uri.host ?: "local"
        return try {
            val len = upstream.open(dataSpec)
            val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
            val line = "[$site] host=$host pos=${dataSpec.position} reqLen=${dataSpec.length} -> len=$len ms=$elapsed"
            Log.i("DS_OPEN", line)
            recordEvent(line)
            len
        } catch (e: Exception) {
            val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
            val line = "[$site] host=$host pos=${dataSpec.position} FAILED ${e.diagnosticSummary()} ms=$elapsed"
            Log.w("DS_OPEN", line)
            recordEvent(line)
            throw e
        }
    }
    override fun close() = upstream.close()

    companion object {
        private val recentLogs = ConcurrentLinkedDeque<String>()
        private const val MAX_RECENT_LOGS = 50

        fun recordEvent(msg: String) {
            recentLogs.addLast(redactDiagnosticText(msg))
            while (recentLogs.size > MAX_RECENT_LOGS) {
                recentLogs.pollFirst()
            }
        }

        fun recentEvents(): List<String> = recentLogs.toList()
        fun clear() = recentLogs.clear()
    }
}

@OptIn(UnstableApi::class)
class LoggingDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val site: String
) : DataSource.Factory {
    override fun createDataSource(): DataSource = LoggingDataSource(upstream.createDataSource(), site)
}
