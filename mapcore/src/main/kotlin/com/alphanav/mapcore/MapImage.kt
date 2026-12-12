package com.alphanav.mapcore

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.IOException

/**
 * Растровое изображение карты с декодированием только видимой области
 * (BitmapRegionDecoder + LRU-кеш). Позволяет открывать большие сканы
 * без загрузки целиком в память.
 */
class MapImage(
    private val resolver: ContentResolver,
    private val uri: Uri,
    val width: Int,
    val height: Int
) : AutoCloseable {

    private var pfd: ParcelFileDescriptor? = null
    private var decoder: BitmapRegionDecoder? = null

    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    @Synchronized
    private fun ensureDecoder(): BitmapRegionDecoder {
        decoder?.let { if (!it.isRecycled) return it }
        val descriptor = pfd ?: (resolver.openFileDescriptor(uri, "r") ?: throw IOException("Не удалось открыть изображение"))
        pfd = descriptor
        val dec = BitmapRegionDecoder.newInstance(descriptor.fileDescriptor, false)
            ?: throw IOException("Формат изображения не поддерживается")
        decoder = dec
        return dec
    }

    /** Декодировать прямоугольник исходного изображения с прореживанием sample (1,2,4...). */
    fun loadRegion(src: Rect, sample: Int): Bitmap? {
        val s = sample.coerceIn(1, 16)
        val key = "${src.left}:${src.top}:${src.width()}:${src.height()}:$s"
        cache.get(key)?.let { return it }
        return try {
            val options = BitmapFactory.Options().apply {
                inSampleSize = s
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = ensureDecoder().decodeRegion(src, options)
            if (bitmap != null) cache.put(key, bitmap)
            bitmap
        } catch (e: IOException) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    override fun close() {
        cache.evictAll()
        runCatching { decoder?.recycle() }
        decoder = null
        runCatching { pfd?.close() }
        pfd = null
    }
}
