package com.nuvio.tv.ui.screens.player

import okhttp3.HttpUrl
import kotlin.math.roundToLong

internal data class SeekImageTile(
    val url: HttpUrl,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
)

/** Maps the JPEG renditions advertised by an HLS VOD source to its own media timeline. */
internal class HlsSeekImageIndex private constructor(private val segments: List<Segment>) {
    private data class Grid(val width: Int, val height: Int, val columns: Int, val rows: Int, val tileUs: Long)
    private data class Segment(val startUs: Long, val endUs: Long, val url: HttpUrl?, val grid: Grid?)

    fun tileAt(positionMs: Long): SeekImageTile? {
        val end = segments.last().endUs
        if (positionMs < 0 || positionMs > (end + 999) / 1000) return null
        val timeUs = (positionMs * 1000).coerceAtMost(end - 1)
        val found = segments.binarySearchBy(timeUs) { it.startUs }
        val segment = segments[if (found >= 0) found else -found - 2]
        val url = segment.url ?: return null
        val grid = segment.grid ?: return SeekImageTile(url)
        val tile = ((timeUs - segment.startUs) / grid.tileUs).coerceAtMost(grid.rows.toLong() * grid.columns - 1)
        return SeekImageTile(url, tile.toInt() % grid.columns * grid.width,
            tile.toInt() / grid.columns * grid.height, grid.width, grid.height)
    }

    companion object {
        private val attribute = Regex("""(?:^|,)([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
        private fun attributes(line: String) = attribute.findAll(line.substringAfter(':')).associate {
            it.groupValues[1] to it.groupValues[2].removeSurrounding("\"")
        }

        private fun durationUs(value: String?): Long? = value?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0 && it <= 604_800 }
            ?.let { (it * 1_000_000).roundToLong().takeIf { us -> us > 0 } }

        private fun dimensions(value: String?): Pair<Int, Int>? {
            val parts = value?.split('x', limit = 2) ?: return null
            val w = parts.first().toIntOrNull()?.takeIf { it in 1..8192 } ?: return null
            val h = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..8192 } ?: return null
            return w to h
        }

        private fun grid(line: String): Grid? {
            val attrs = attributes(line)
            val (width, height) = dimensions(attrs["RESOLUTION"]) ?: return null
            val (columns, rows) = dimensions(attrs["LAYOUT"]) ?: return null
            val tileUs = durationUs(attrs["DURATION"]) ?: return null
            if (width * columns > 8192 || height * rows > 8192) return null
            return Grid(width, height, columns, rows, tileUs)
        }

        fun rendition(masterUrl: HttpUrl, master: String): HttpUrl? {
            if (!master.trimStart().startsWith("#EXTM3U")) return null
            return master.lineSequence().map { it.trim() }.filter { it.startsWith("#EXT-X-IMAGE-STREAM-INF:") }
                .map(::attributes).filter { attrs -> attrs["CODECS"]?.equals("jpeg", true) != false }
                .mapNotNull { attrs ->
                    val url = attrs["URI"]?.let(masterUrl::resolve) ?: return@mapNotNull null
                    val width = dimensions(attrs["RESOLUTION"])?.first ?: 320
                    // A small rendition near the displayed preview width avoids large sprite sheets.
                    url to kotlin.math.abs(width - 240)
                }.minByOrNull { it.second }?.first
        }

        fun parse(playlistUrl: HttpUrl, playlist: String): HlsSeekImageIndex? {
            val lines = playlist.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.firstOrNull() != "#EXTM3U" || "#EXT-X-IMAGES-ONLY" !in lines || "#EXT-X-ENDLIST" !in lines) return null
            val segments = mutableListOf<Segment>()
            var start = 0L
            var duration: Long? = null
            var tiles: Grid? = null
            var unavailable = false
            var encrypted = false
            for (line in lines) {
                when {
                    line.startsWith("#EXTINF:") -> duration = durationUs(line.substringAfter(':').substringBefore(',')) ?: return null
                    line.startsWith("#EXT-X-TILES:") -> {
                        tiles = grid(line)
                        if (tiles == null) unavailable = true
                    }
                    line.startsWith("#EXT-X-KEY:") -> encrypted = attributes(line)["METHOD"] != "NONE"
                    line == "#EXT-X-GAP" || line.startsWith("#EXT-X-BYTERANGE:") -> unavailable = true
                    !line.startsWith('#') -> {
                        val end = start + (duration ?: return null)
                        val url = if (unavailable || encrypted) null else playlistUrl.resolve(line)
                        segments += Segment(start, end, url, tiles)
                        start = end
                        duration = null
                        tiles = null
                        unavailable = false
                    }
                }
            }
            return if (segments.isEmpty()) null else HlsSeekImageIndex(segments)
        }
    }
}
