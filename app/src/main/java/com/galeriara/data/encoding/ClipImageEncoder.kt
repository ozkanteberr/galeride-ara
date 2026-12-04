package com.galeriara.data.encoding

import android.content.ContentResolver
import android.net.Uri
import com.galeriara.core.Embedding
import com.galeriara.core.ImageEncoder
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns one visual session. File loading/close are blocking and must run off main. */
class ClipImageEncoder private constructor(modelFile: File, resolver: ContentResolver) : ImageEncoder, Closeable {
    override val model = MultilingualClipProfile.identity
    private val native = ClipVisualModel(modelFile, MultilingualClipProfile.VISUAL_SHA256)
    private val decoder = UriBitmapDecoder(resolver)
    private val gate = Mutex()
    override suspend fun encodeImage(uri: String): Embedding = gate.withLock {
        var decoded: android.graphics.Bitmap? = null
        try {
            val bitmap = withContext(Dispatchers.IO) { decoder.decode(Uri.parse(uri)).also { decoded = it } }
            withContext(Dispatchers.Default) {
                currentCoroutineContext().ensureActive()
                val tensor = ClipImagePreprocessor.toTensor(bitmap)
                currentCoroutineContext().ensureActive()
                val raw = native.encodeTensor(tensor)
                currentCoroutineContext().ensureActive()
                Embedding(model, raw)
            }
        } finally { decoded?.recycle() }
    }
    override fun close() = native.close()
    companion object {
        suspend fun open(modelFile: File, resolver: ContentResolver): ClipImageEncoder {
            var owned: ClipImageEncoder? = null
            try {
                return withContext(Dispatchers.IO) { ClipImageEncoder(modelFile, resolver).also { owned = it } }
            } catch (failure: Throwable) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    withContext(Dispatchers.IO) { owned?.close() }
                }
                throw failure
            }
        }
    }
}
