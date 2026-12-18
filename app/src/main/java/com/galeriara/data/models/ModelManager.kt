package com.galeriara.data.models

import android.content.Context
import android.os.Build
import com.galeriara.data.encoding.ClipTextSources
import com.galeriara.data.encoding.MultilingualClipProfile
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed interface ModelState {
    data object Checking : ModelState
    data class Verifying(val doneBytes: Long, val totalBytes: Long) : ModelState {
        val fraction: Float get() = if (totalBytes > 0) doneBytes.toFloat() / totalBytes else 0f
    }
    data object Ready : ModelState
    /** The APK carries no model package and no verified copy exists on the device. */
    data object Missing : ModelState
    data class Failed(val message: String) : ModelState
}

/**
 * Provides the pinned model files without copying them: the APK stores them uncompressed (assets/models),
 * so they are memory-mapped straight from the installed APK and handed to ONNX Runtime. This avoids a
 * second ~314 MB copy in app storage and a first-launch install step.
 *
 * Every component's SHA-256 is checked once per installed APK version (a build that packaged a wrong file
 * fails here instead of silently producing incompatible vectors); later launches only read a small receipt.
 * Developer builds without bundled models fall back to files installed by tools/a11_install_model.py.
 */
class ModelManager(private val context: Context) {
    private class Component(val name: String, val accepted: Set<String>)

    private val components = listOf(
        Component(VISUAL, MultilingualClipProfile.VISUAL_ACCEPTED_SHA256),
        Component(TEXT, setOf(MultilingualClipProfile.TEXT_SHA256)),
        Component(DENSE, setOf(MultilingualClipProfile.DENSE_SHA256)),
        Component(VOCAB, setOf(MultilingualClipProfile.VOCAB_SHA256)),
    )
    private val installed = File(context.filesDir, "models")
    private val receipt = File(context.noBackupFilesDir, "models-verified.json")
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<ModelState>(ModelState.Checking)
    val state: StateFlow<ModelState> = mutableState.asStateFlow()
    @Volatile private var buffers: Map<String, ByteBuffer>? = null

    /** Idempotent and cheap after the first successful call. */
    suspend fun ensureReady(): ModelState = mutex.withLock {
        if (buffers != null) return@withLock ModelState.Ready
        withContext(Dispatchers.IO) {
            val result = try {
                prepare()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("ModelManager", "Model verification failed", failure)
                ModelState.Failed("Model dosyaları doğrulanamadı: ${failure.message ?: failure.javaClass.simpleName}")
            }
            mutableState.value = result
            result
        }
    }

    /** Throws when the models are not ready; used by the indexing worker and the search engine. */
    suspend fun requireReady() {
        if (ensureReady() != ModelState.Ready) throw FileNotFoundException("Model dosyaları hazır değil.")
    }

    /** Mapped visual graph (read-only, direct). Call after [requireReady]. */
    fun visualModel(): ByteBuffer = buffer(VISUAL)

    fun textSources(): ClipTextSources {
        val vocabulary = buffer(VOCAB)
        return ClipTextSources(buffer(TEXT), buffer(DENSE), ByteArray(vocabulary.remaining()).also { vocabulary.get(it) })
    }

    private fun buffer(name: String): ByteBuffer =
        (buffers ?: error("Models are not ready")).getValue(name).duplicate()

    private suspend fun prepare(): ModelState {
        val bundled = context.assets.list("models")?.toSet().orEmpty()
        val mapped = when {
            components.all { it.name in bundled } -> components.associate { it.name to mapAsset(it.name) }
            components.all { File(installed, it.name).isFile } ->
                components.associate { it.name to mapFile(File(installed, it.name)) }
            else -> return ModelState.Missing
        }
        val stamp = installStamp(mapped, fromApk = components.all { it.name in bundled })
        val previous = runCatching { JSONObject(receipt.readText()) }.getOrNull()
        if (previous?.optString("stamp") != stamp) {
            val total = mapped.values.sumOf { it.remaining().toLong() }
            var done = 0L
            val digests = JSONObject()
            for (component in components) {
                val bytes = mapped.getValue(component.name)
                val digest = sha256(bytes) { read -> mutableState.value = ModelState.Verifying(done + read, total) }
                require(digest in component.accepted) { "${component.name} checksum mismatch" }
                done += bytes.remaining()
                digests.put(component.name, digest)
            }
            receipt.writeText(JSONObject().put("stamp", stamp).put("sha256", digests).toString())
        }
        buffers = mapped
        return ModelState.Ready
    }

    /** Identifies the exact model bytes cheaply: APK version and update time, or file sizes and times. */
    private fun installStamp(mapped: Map<String, ByteBuffer>, fromApk: Boolean): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val files = components.joinToString(",") { component ->
            val size = mapped.getValue(component.name).remaining()
            if (fromApk) "apk:$size" else "file:$size@${File(installed, component.name).lastModified()}"
        }
        return "$version/${info.lastUpdateTime}/$files"
    }

    /** Uncompressed assets (androidResources.noCompress) are byte ranges of the APK and can be mapped. */
    private fun mapAsset(name: String): ByteBuffer = context.assets.openFd("models/$name").use { descriptor ->
        FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
            channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.declaredLength)
        }
    }

    private fun mapFile(file: File): ByteBuffer = FileInputStream(file).channel.use { channel ->
        channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
    }

    private suspend fun sha256(source: ByteBuffer, progress: (Long) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = source.duplicate()
        val start = buffer.position()
        val chunk = 8 shl 20
        while (buffer.hasRemaining()) {
            currentCoroutineContext().ensureActive()
            val end = minOf(buffer.limit(), buffer.position() + chunk)
            digest.update(buffer.duplicate().apply { limit(end) })
            buffer.position(end)
            progress((end - start).toLong())
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        const val VISUAL = "visual.onnx"
        const val TEXT = "text.onnx"
        const val DENSE = "dense.f32"
        const val VOCAB = "vocab.txt"
    }
}
