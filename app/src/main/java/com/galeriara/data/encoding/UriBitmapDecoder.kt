package com.galeriara.data.encoding

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

/** Full-resolution sRGB PNG/JPEG only; bounded before pixel allocation. No implicit sampling. */
class UriBitmapDecoder(private val resolver: ContentResolver,
    private val maxPixels: Long = 12_000_000, private val maxBytes: Int = 32 * 1024 * 1024) {
    init { require(maxPixels > 0 && maxBytes > 0) }
    fun decode(uri: Uri): Bitmap {
        require(uri.scheme == "content") { "Expected a content URI" }
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                if (output.size().toLong() + n > maxBytes) throw UnsupportedPhotoException(UnsupportedPhotoReason.SIZE)
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        } ?: error("Image could not be opened")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid image data" }
        if (bounds.outWidth.toLong() * bounds.outHeight > maxPixels ||
            maxOf(bounds.outWidth, bounds.outHeight).toLong() > minOf(bounds.outWidth, bounds.outHeight).toLong() * 100) {
            throw UnsupportedPhotoException(UnsupportedPhotoReason.SIZE)
        }
        if (bounds.outMimeType !in setOf("image/png", "image/jpeg")) {
            throw UnsupportedPhotoException(UnsupportedPhotoReason.FORMAT)
        }
        if (bounds.outColorSpace != null && bounds.outColorSpace != ColorSpace.get(ColorSpace.Named.SRGB)) {
            throw UnsupportedPhotoException(UnsupportedPhotoReason.COLOR)
        }
        val orientation = bytes.inputStream().use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inScaled = false; inSampleSize = 1; inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }) ?: error("Image decoding failed")
        try {
            if (Build.VERSION.SDK_INT >= 34 && bitmap.hasGainmap()) throw UnsupportedPhotoException(UnsupportedPhotoReason.HDR)
            val matrix = Matrix().apply {
                when (orientation) {
                    0, 1 -> Unit
                    2 -> setScale(-1f, 1f)
                    3 -> setRotate(180f)
                    4 -> setScale(1f, -1f)
                    5 -> { setRotate(90f); postScale(-1f, 1f) }
                    6 -> setRotate(90f)
                    7 -> { setRotate(90f); postScale(1f, -1f) }
                    8 -> setRotate(270f)
                    else -> error("Invalid EXIF orientation")
                }
            }
            if (matrix.isIdentity) return bitmap
            val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
            if (oriented !== bitmap) bitmap.recycle()
            return oriented
        } catch (failure: Throwable) { bitmap.recycle(); throw failure }
    }
}
