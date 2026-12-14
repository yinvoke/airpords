package com.yin.podsdroid.feedback

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream

const val MAX_IMAGES = 3
private const val LONG_EDGE = 1600
private const val MAX_BYTES = 1024 * 1024

/** 只保留选中图片的像素。文件名、原图 EXIF 和 URI 均不进入请求。 */
class FeedbackImage(val uri: Uri, val jpeg: ByteArray, val thumbnail: Bitmap)

fun readFeedbackImage(resolver: ContentResolver, uri: Uri): FeedbackImage {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val source = ImageDecoder.createSource(resolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width
        val h = info.size.height
        val edge = maxOf(w, h)
        if (edge > LONG_EDGE) {
            fun scaled(n: Int) = (n.toLong() * LONG_EDGE / edge).toInt().coerceAtLeast(1)
            decoder.setTargetSize(scaled(w), scaled(h))
        }
    }
    val flat = createBitmap(bitmap.width, bitmap.height)
    Canvas(flat).apply {
        drawColor(Color.WHITE)
        drawBitmap(bitmap, 0f, 0f, null)
    }
    bitmap.recycle()
    val output = ByteArrayOutputStream()
    try {
        for (quality in listOf(88, 72, 52, 35)) {
            output.reset()
            check(flat.compress(Bitmap.CompressFormat.JPEG, quality, output))
            if (output.size() <= MAX_BYTES) break
        }
        require(output.size() in 1..MAX_BYTES)
    } finally {
        flat.recycle()
    }
    val bytes = output.toByteArray()
    val options = BitmapFactory.Options().apply { inSampleSize = 4 }
    return FeedbackImage(uri, bytes, checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)))
}
