package com.galeriara.data.encoding

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Decodes a gallery photo straight to model scale: power-of-two decoder sampling keeps the shortest edge at
 * least [targetShortEdge] (2 x the 224-pixel model input), so a 50 MP photo needs a few MB instead of 200 MB.
 * The result is an EXIF-oriented, sRGB ARGB_8888 bitmap; ClipImagePreprocessor then applies the exact
 * Pillow-compatible BICUBIC resize. On the A14 set sampled decoding keeps every vector at cosine >= 0.992
 * to full-resolution decoding (tools/model_variants.py).
 *
 * API 28+: ImageDecoder (JPEG, PNG, WebP, HEIF/HEIC, AVIF where the device supports it); wide-gamut photos such
 * as Display P3 are converted to sRGB. API 26-27: BitmapFactory (JPEG, PNG, WebP) with manual EXIF handling.
 */
class UriBitmapDecoder(
    private val resolver: ContentResolver,
    private val maxPixels: Long = 250_000_000,
    private val maxBytes: Int = 64 * 1024 * 1024,
    private val targetShortEdge: Int = 448,
) {
    init { require(maxPixels > 0 && maxBytes > 0 && targetShortEdge >= 224) }

    fun decode(uri: Uri): Bitmap {
        require(uri.scheme == "content") { "Expected a content URI" }
        val bytes = read(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val decodable = bounds.outWidth > 0 && bounds.outHeight > 0
        if (decodable) checkSize(bounds.outWidth, bounds.outHeight)
        return if (Build.VERSION.SDK_INT >= 28) decodeModern(bytes, decodable)
        else decodeLegacy(bytes, bounds)
    }

    private fun read(uri: Uri): ByteArray = resolver.openInputStream(uri)?.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer); if (n < 0) break
            if (output.size().toLong() + n > maxBytes) throw UnsupportedPhotoException(UnsupportedPhotoReason.SIZE)
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    } ?: error("Image could not be opened")

    private fun checkSize(width: Int, height: Int) {
        if (width.toLong() * height > maxPixels ||
            maxOf(width, height).toLong() > minOf(width, height).toLong() * 100) {
            throw UnsupportedPhotoException(UnsupportedPhotoReason.SIZE)
        }
    }

    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (minOf(width, height) / (sample * 2) >= targetShortEdge) sample *= 2
        return sample
    }

    @androidx.annotation.RequiresApi(28)
    private fun decodeModern(bytes: ByteArray, knownByBitmapFactory: Boolean): Bitmap {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        val bitmap = try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val size = info.size
                if (!knownByBitmapFactory) checkSize(size.width, size.height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                decoder.setTargetSampleSize(sampleSize(size.width, size.height))
            }
        } catch (failure: UnsupportedPhotoException) {
            throw failure
        } catch (failure: ImageDecoder.DecodeException) {
            if (knownByBitmapFactory) throw IllegalArgumentException("Image decoding failed", failure)
            throw if (looksLikeImage(bytes)) UnsupportedPhotoException(UnsupportedPhotoReason.FORMAT)
            else IllegalArgumentException("Invalid image data", failure)
        } catch (failure: IllegalArgumentException) {
            // Raised for colour spaces that cannot be converted to sRGB (for example HDR transfer functions).
            throw UnsupportedPhotoException(UnsupportedPhotoReason.COLOR)
        }
        // Hardware-free ARGB_8888 is required by Bitmap.getPixels in the preprocessor.
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        val converted = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        bitmap.recycle()
        return converted ?: throw UnsupportedPhotoException(UnsupportedPhotoReason.COLOR)
    }

    private fun decodeLegacy(bytes: ByteArray, bounds: BitmapFactory.Options): Bitmap {
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw if (looksLikeImage(bytes)) UnsupportedPhotoException(UnsupportedPhotoReason.FORMAT)
            else IllegalArgumentException("Invalid image data")
        }
        val orientation = bytes.inputStream().use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inScaled = false; inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }) ?: throw IllegalArgumentException("Image decoding failed")
        try {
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
                    else -> throw IllegalArgumentException("Invalid EXIF orientation")
                }
            }
            if (matrix.isIdentity) return bitmap
            val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
            if (oriented !== bitmap) bitmap.recycle()
            return oriented
        } catch (failure: Throwable) { bitmap.recycle(); throw failure }
    }

    /** Container signatures of formats this device may not decode (HEIF/AVIF "ftyp", RIFF/WebP, TIFF/RAW). */
    private fun looksLikeImage(bytes: ByteArray): Boolean {
        fun at(offset: Int, text: String) = bytes.size >= offset + text.length &&
            text.indices.all { bytes[offset + it] == text[it].code.toByte() }
        return at(4, "ftyp") || (at(0, "RIFF") && at(8, "WEBP")) || at(0, "II*") || at(0, "MM")
    }
}
