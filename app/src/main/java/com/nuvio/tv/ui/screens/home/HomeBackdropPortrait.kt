package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.os.Build
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import kotlin.math.roundToInt
import okio.FileSystem

/** Read the center landscape crop of a real title poster before resizing. A thumbnail
 * must have enough native pixels for the crop; enlarging a small image cannot qualify it. */
internal fun homePortraitDecoder(source: ImageSource, quality: HomeHeroArtworkQuality): Decoder = object : Decoder {
    override suspend fun decode(): DecodeResult? {
        if (quality.widthPx <= quality.heightPx) return null
        return try {
            decodePosterRegion(source, quality)?.let { DecodeResult(it.asImage(), isSampled = true) }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

@Suppress("DEPRECATION")
private suspend fun decodePosterRegion(source: ImageSource, quality: HomeHeroArtworkQuality): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    source.source().peek().inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
    val jpeg = bounds.outMimeType == "image/jpeg"
    val png = bounds.outMimeType == "image/png"
    val webp = bounds.outMimeType == "image/webp"
    if (!jpeg && !png && !webp) return null
    if (minOf(bounds.outWidth, bounds.outHeight) < minOf(quality.widthPx, 1280)) return null

    val header = source.source()
    val webpFlags = if (webp && header.request(21) && header.peek().use { it.skip(12); it.readUtf8(4) == "VP8X" }) {
        header.peek().use { it.skip(20); it.readByte().toInt() }
    } else 0
    if (webpFlags and 0x02 != 0) return null // animated WebP
    val hasExif = !webp || webpFlags and 0x08 != 0
    if (!hasExif && bounds.outWidth >= bounds.outHeight) return null
    // Platform EXIF supports JPEG on every supported TV, and PNG/WebP from Android 11.
    if (png && Build.VERSION.SDK_INT < 30) return null
    if (webp && hasExif && Build.VERSION.SDK_INT < 30) return null
    if (source.fileSystem != FileSystem.SYSTEM) return null
    // The region reader and EXIF parser can seek in the same encoded file without copying an
    // entire compressed response into memory. Coil owns the file's lifetime.
    val file = source.file().toFile()
    val orientation = if (hasExif) ExifInterface(file.path)
        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) else ExifInterface.ORIENTATION_NORMAL
    if (orientation !in 0..8) return null
    val swapped = orientation in 5..8
    val uprightWidth = if (swapped) bounds.outHeight else bounds.outWidth
    val uprightHeight = if (swapped) bounds.outWidth else bounds.outHeight
    if (uprightWidth >= uprightHeight) return null
    val width = minOf(quality.widthPx, uprightWidth)
    val height = (width.toDouble() * quality.heightPx / quality.widthPx).roundToInt().coerceAtLeast(1)
    if (height < minOf(quality.heightPx, 480)) return null
    val cropHeight = (uprightWidth.toDouble() * quality.heightPx / quality.widthPx).roundToInt().coerceAtLeast(1)
    val inset = (uprightHeight - cropHeight) / 2
    val crop = if (swapped) Rect(inset, 0, inset + cropHeight, uprightWidth)
        else Rect(0, inset, uprightWidth, inset + cropHeight)
    var sample = 1
    while (uprightWidth / (sample * 2L) >= width) sample *= 2
    currentCoroutineContext().ensureActive()
    val reader = BitmapRegionDecoder.newInstance(file.path, false) ?: return null
    return try {
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        if (orientation <= 1 && crop.width() == width * sample && crop.height() == height * sample) {
            reader.decodeRegion(crop, options)
        } else {
            drawPosterTiles(reader, crop, options, orientation, width, height)
        }
    } finally { reader.recycle() }
}

/** Apply the EXIF transform while sampling bounded tiles directly into the final texture. */
private suspend fun drawPosterTiles(reader: BitmapRegionDecoder, crop: Rect, options: BitmapFactory.Options,
    orientation: Int, width: Int, height: Int): Bitmap {
    val w = width.toFloat()
    val h = height.toFloat()
    // Destination coordinates of the encoded top-left, top-right and bottom-left corners.
    val corners = when (orientation) {
        2 -> floatArrayOf(w, 0f, 0f, 0f, w, h)
        3 -> floatArrayOf(w, h, 0f, h, w, 0f)
        4 -> floatArrayOf(0f, h, w, h, 0f, 0f)
        5 -> floatArrayOf(0f, 0f, 0f, h, w, 0f)
        6 -> floatArrayOf(w, 0f, w, h, 0f, 0f)
        7 -> floatArrayOf(w, h, w, 0f, 0f, h)
        8 -> floatArrayOf(0f, h, 0f, 0f, w, h)
        else -> floatArrayOf(0f, 0f, w, 0f, 0f, h)
    }
    val transform = Matrix().apply {
        setPolyToPoly(floatArrayOf(0f, 0f, crop.width().toFloat(), 0f, 0f, crop.height().toFloat()), 0, corners, 0, 3)
    }
    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    var complete = false
    try {
        val canvas = Canvas(result).apply { concat(transform) }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val sample = options.inSampleSize
        val step = 768 * sample
        for (y in crop.top until crop.bottom step step) for (x in crop.left until crop.right step step) {
            currentCoroutineContext().ensureActive()
            val region = Rect(x, y, minOf(x + step, crop.right), minOf(y + step, crop.bottom))
            val tile = reader.decodeRegion(region, options) ?: throw IOException("Unreadable poster tile")
            try {
                canvas.drawBitmap(tile, null, RectF((x - crop.left).toFloat(), (y - crop.top).toFloat(),
                    (region.right - crop.left).toFloat(), (region.bottom - crop.top).toFloat()), paint)
            } finally { tile.recycle() }
        }
        complete = true
        return result
    } finally {
        if (!complete) result.recycle()
    }
}
