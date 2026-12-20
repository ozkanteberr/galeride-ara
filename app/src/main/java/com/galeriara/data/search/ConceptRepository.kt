package com.galeriara.data.search

import android.content.res.AssetManager
import com.galeriara.core.Concept
import com.galeriara.core.ConceptGroup
import com.galeriara.core.ConceptVocabulary
import com.galeriara.data.encoding.MultilingualClipProfile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Loads the Turkish concept vocabulary bundled in assets/concepts. The vectors were produced offline with the
 * same pinned text model (tools/concept_index.py), so tagging photos needs no text inference on the device.
 */
class ConceptRepository(private val assets: AssetManager) {
    private val mutex = Mutex()
    private var cached: ConceptVocabulary? = null

    suspend fun vocabulary(): ConceptVocabulary = mutex.withLock {
        cached ?: withContext(Dispatchers.IO) { load() }.also { cached = it }
    }

    private fun load(): ConceptVocabulary {
        val meta = JSONObject(assets.open("concepts/concepts.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        val bytes = assets.open("concepts/concepts.f32").use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        require(digest == meta.getString("vectors_sha256")) { "Concept vectors checksum mismatch" }
        val model = MultilingualClipProfile.identity
        require(meta.getInt("dimensions") == model.dimensions)
        val list = meta.getJSONArray("concepts")
        val concepts = (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            val aliases = item.getJSONArray("aliases")
            Concept(item.getString("label"), (0 until aliases.length()).map { aliases.getString(it) })
        }
        val groupList = meta.optJSONArray("categories")
        val groups = (0 until (groupList?.length() ?: 0)).map { index ->
            val item = groupList!!.getJSONObject(index)
            fun strings(name: String) = item.getJSONArray(name).let { array -> (0 until array.length()).map { array.getString(it) } }
            ConceptGroup(item.getString("label"), strings("aliases"), strings("members"))
        }
        val vectors = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vectors)
        return ConceptVocabulary(
            model = model,
            concepts = concepts,
            vectors = vectors,
            version = "${model.revision.take(12)}-${digest.take(12)}-v${meta.getInt("version")}",
            logitScale = meta.getDouble("logit_scale").toFloat(),
            topTags = meta.getInt("top_tags"),
            groups = groups,
        )
    }
}
