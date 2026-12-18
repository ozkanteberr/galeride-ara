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
class ClipImageEncoder private constructor(private val native: ClipVisualModel, resolver: ContentResolver) :
    ImageEncoder, Closeable {
    override val model = MultilingualClipProfile.identity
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
        suspend fun open(modelFile: File, resolver: ContentResolver, verifyChecksum: Boolean = true): ClipImageEncoder =
            open(resolver) { ClipVisualModel(modelFile, MultilingualClipProfile.VISUAL_ACCEPTED_SHA256, verifyChecksum) }

        /** [model] was verified by ModelManager (mapped APK asset or installed file). */
        suspend fun open(model: java.nio.ByteBuffer, resolver: ContentResolver): ClipImageEncoder =
            open(resolver) { ClipVisualModel(model) }

        private suspend fun open(resolver: ContentResolver, load: () -> ClipVisualModel): ClipImageEncoder {
            var owned: ClipVisualModel? = null
            try {
                return withContext(Dispatchers.IO) { ClipImageEncoder(load().also { owned = it }, resolver) }
            } catch (failure: Throwable) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    withContext(Dispatchers.IO) { owned?.close() }
                }
                throw failure
            }
        }
    }
}
