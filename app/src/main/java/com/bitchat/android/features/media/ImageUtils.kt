package com.bitchat.android.features.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.collection.LruCache
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

object ImageUtils {
    fun downscaleAndSaveToAppFiles(context: Context, uri: Uri, maxDim: Int = 1600, quality: Int = 88): String? {
        var original: Bitmap? = null
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val resolver = context.contentResolver
            val exifRotation = resolver.openInputStream(uri)?.use { getRotationDegreesFromExif(it) } ?: 0

            // Pass 1: read bounds only (decodeStream ALWAYS returns null with inJustDecodeBounds=true)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = resolver.openInputStream(uri) ?: return null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)

            // Pass 2: decode sampled bitmap
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            original = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) } ?: return null
            oriented = if (exifRotation != 0) rotateBitmap(original, exifRotation) else original

            val w = oriented.width
            val h = oriented.height
            val scale = (maxOf(w, h).toFloat() / maxDim.toFloat()).coerceAtLeast(1f)
            val newW = (w / scale).toInt().coerceAtLeast(1)
            val newH = (h / scale).toInt().coerceAtLeast(1)
            scaled = if (scale > 1f) Bitmap.createScaledBitmap(oriented, newW, newH, true) else oriented
            val dir = File(context.filesDir, "images/outgoing").apply { mkdirs() }
            val outFile = File(dir, "img_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            }
            rememberImageBounds(outFile.absolutePath, scaled.width, scaled.height)
            outFile.absolutePath
        } catch (e: Exception) {
            null
        } finally {
            runCatching { if (scaled != null && scaled !== oriented) scaled.recycle() }
            runCatching { if (oriented != null && oriented !== original) oriented.recycle() }
            runCatching { original?.recycle() }
        }
    }

    fun downscalePathAndSaveToAppFiles(context: Context, path: String, maxDim: Int = 1600, quality: Int = 88): String? {
        var original: Bitmap? = null
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            original = BitmapFactory.decodeFile(path, decodeOpts) ?: return null
            val exifRotation = getRotationDegreesFromExif(path)
            oriented = if (exifRotation != 0) rotateBitmap(original, exifRotation) else original

            val w = oriented.width
            val h = oriented.height
            val scale = (maxOf(w, h).toFloat() / maxDim.toFloat()).coerceAtLeast(1f)
            val newW = (w / scale).toInt().coerceAtLeast(1)
            val newH = (h / scale).toInt().coerceAtLeast(1)
            scaled = if (scale > 1f) Bitmap.createScaledBitmap(oriented, newW, newH, true) else oriented
            val dir = File(context.filesDir, "images/outgoing").apply { mkdirs() }
            val outFile = File(dir, "img_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            }
            rememberImageBounds(outFile.absolutePath, scaled.width, scaled.height)
            outFile.absolutePath
        } catch (e: Exception) {
            null
        } finally {
            runCatching { if (scaled != null && scaled !== oriented) scaled.recycle() }
            runCatching { if (oriented != null && oriented !== original) oriented.recycle() }
            runCatching { original?.recycle() }
        }
    }

    private fun calculateInSampleSize(rawW: Int, rawH: Int, maxDim: Int): Int {
        var sample = 1
        if (rawW <= 0 || rawH <= 0) return 1
        while ((rawW / sample) > maxDim * 2 || (rawH / sample) > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    /** Cache key for decoded chat image thumbnails. `reqHeight == 0` denotes aspect-derived height. */
    data class ThumbnailCacheKey(
        val path: String,
        val reqWidth: Int,
        val reqHeight: Int = 0,
    )

    internal class ChatThumbnailCache(
        maxBytes: Int = DEFAULT_THUMBNAIL_CACHE_BYTES,
    ) {
        private val cache = object : LruCache<ThumbnailCacheKey, Bitmap>(maxBytes.coerceAtLeast(1)) {
            override fun sizeOf(key: ThumbnailCacheKey, value: Bitmap): Int =
                runCatching { value.allocationByteCount }.getOrDefault(1).coerceAtLeast(1)
        }

        fun get(key: ThumbnailCacheKey): Bitmap? {
            val bitmap = cache[key] ?: return null
            if (bitmap.isRecycled) {
                cache.remove(key)
                return null
            }
            return bitmap
        }

        fun put(key: ThumbnailCacheKey, bitmap: Bitmap) {
            if (!bitmap.isRecycled) {
                cache.put(key, bitmap)
            }
        }

        fun evictPath(path: String) {
            val keys = cache.snapshot().keys.filter { it.path == path }
            keys.forEach { cache.remove(it) }
        }

        fun clear() {
            cache.evictAll()
        }
    }

    private val DEFAULT_THUMBNAIL_CACHE_BYTES: Int =
        (Runtime.getRuntime().maxMemory() / 16L)
            .coerceIn(4L * 1024L * 1024L, 16L * 1024L * 1024L)
            .toInt()

    private val chatThumbnailCache = ChatThumbnailCache()

    /**
     * Largest power-of-two sample that still keeps both dimensions at or above the request.
     * A zero or negative request means "do not subsample".
     */
    fun bitmapInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        if (reqWidth <= 0 || reqHeight <= 0 || width <= 0 || height <= 0) return 1
        var sample = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / sample >= reqHeight && halfWidth / sample >= reqWidth) {
                sample *= 2
            }
        }
        return sample
    }

    /** Request size for a chat card: the card width, and height from the photo's aspect ratio. */
    fun chatThumbnailRequest(srcWidth: Int, srcHeight: Int, cardWidthPx: Int): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0 || cardWidthPx <= 0) return cardWidthPx to cardWidthPx
        val height = (cardWidthPx.toLong() * srcHeight / srcWidth).toInt().coerceAtLeast(1)
        return cardWidthPx to height
    }

/** Pixel dimensions of an image file, as stored (before any EXIF rotation). */
    data class ImageBounds(val width: Int, val height: Int) {
        val aspectRatio: Float get() = width.toFloat() / height.toFloat()
    }

    private val imageBoundsCache = LruCache<String, ImageBounds>(512)

    /**
     * Dimensions already known for [path], without touching the disk: safe to call while
     * composing, so a chat bubble can be laid out at its final size from its first frame.
     */
    fun cachedImageBounds(path: String): ImageBounds? =
        if (path.isBlank()) null else imageBoundsCache[path]

    /** Reads (and caches) the dimensions of [path] from its header. Does disk I/O: call off main. */
    fun readImageBounds(path: String): ImageBounds? {
        if (path.isBlank()) return null
        imageBoundsCache[path]?.let { return it }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(path, options) }
        return rememberImageBounds(path, options.outWidth, options.outHeight)
    }

    internal fun rememberImageBounds(path: String, width: Int, height: Int): ImageBounds? {
        if (path.isBlank() || width <= 0 || height <= 0) return null
        return ImageBounds(width, height).also { imageBoundsCache.put(path, it) }
    }

        fun getCachedChatThumbnail(path: String, cardWidthPx: Int, reqHeight: Int = 0): Bitmap? {
        if (path.isBlank() || cardWidthPx <= 0) return null
        return chatThumbnailCache.get(ThumbnailCacheKey(path, cardWidthPx, reqHeight))
    }

    /**
     * Decodes a chat-card thumbnail in a single bounds pass plus a single sampled decode pass,
     * caching the decoded bitmap in a bounded in-memory LRU cache to prevent scroll-back flicker.
     */
    fun decodeChatThumbnail(path: String, cardWidthPx: Int): Bitmap? {
        if (path.isBlank() || cardWidthPx <= 0) return null
        val key = ThumbnailCacheKey(path, cardWidthPx, 0)
        chatThumbnailCache.get(key)?.let { return it }
        val decoded = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            rememberImageBounds(path, bounds.outWidth, bounds.outHeight)
            val (reqWidth, reqHeight) = chatThumbnailRequest(
                bounds.outWidth,
                bounds.outHeight,
                cardWidthPx,
            )
            val options = BitmapFactory.Options().apply {
                inSampleSize = bitmapInSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
            }
            BitmapFactory.decodeFile(path, options)
        }.getOrNull() ?: return null
        chatThumbnailCache.put(key, decoded)
        return decoded
    }

    fun evictPath(path: String) {
        if (path.isBlank()) return
        chatThumbnailCache.evictPath(path)
        imageBoundsCache.remove(path)
    }

    fun clearChatThumbnailCache() {
        chatThumbnailCache.clear()
        imageBoundsCache.evictAll()
    }

    fun decodeSampledFile(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (path.isBlank()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val options = BitmapFactory.Options().apply {
                inSampleSize = bitmapInSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
            }
            BitmapFactory.decodeFile(path, options)
        }.getOrNull()
    }

    fun loadBitmapWithExifOrientation(path: String): Bitmap? {
        return try {
            val base = BitmapFactory.decodeFile(path) ?: return null
            val rotation = getRotationDegreesFromExif(path)
            if (rotation != 0) rotateBitmap(base, rotation) else base
        } catch (_: Exception) {
            null
        }
    }

    private fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
        return try {
            val m = Matrix()
            m.postRotate(degrees.toFloat())
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true).also {
                try { src.recycle() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
            src
        }
    }

    private fun getRotationDegreesFromExif(path: String): Int = try {
        val exif = ExifInterface(path)
        orientationToDegrees(exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
    } catch (_: Exception) { 0 }

    private fun getRotationDegreesFromExif(stream: InputStream): Int = try {
        val exif = ExifInterface(stream)
        orientationToDegrees(exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
    } catch (_: Exception) { 0 }

    private fun orientationToDegrees(orientation: Int): Int = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        ExifInterface.ORIENTATION_TRANSPOSE -> 90
        ExifInterface.ORIENTATION_TRANSVERSE -> 270
        else -> 0
    }
}
