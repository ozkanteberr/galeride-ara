package com.galeriara.data.indexing

import androidx.room.withTransaction
import com.galeriara.data.encoding.UnsupportedPhotoException
import com.galeriara.data.encoding.UnsupportedPhotoReason
import com.galeriara.core.ConceptVocabulary
import com.galeriara.core.ImageEncoder
import com.galeriara.core.ModelIdentity
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.PhotoEntity
import com.galeriara.data.vectors.Float32VectorCodec
import com.galeriara.data.vectors.RoomVectorRepository
import com.galeriara.data.vectors.VectorIntegrityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class IndexReason { NEW_PHOTO, CONTENT_METADATA_CHANGED, CURRENT_VECTOR_MISSING }
data class PendingPhoto(val photo: PhotoEntity, val reason: IndexReason)
data class IndexPlan(val model: ModelIdentity, val pending: List<PendingPhoto>, val skippedUris: List<String>)
data class UnsupportedPhoto(val uri: String, val reason: UnsupportedPhotoReason)
data class IndexRunResult(val model: ModelIdentity, val indexedUris: List<String>, val skippedUris: List<String>,
    val unsupportedPhotos: List<UnsupportedPhoto> = emptyList())

/** Read-only planning from a caller-supplied accessible snapshot. No durable queue or deletions. */
class IncrementalIndexPlanner(private val db: GalleryDatabase) {
    suspend fun plan(current: List<PhotoEntity>, model: ModelIdentity): IndexPlan = withContext(Dispatchers.Default) {
        val snapshot = current.toList()
        require(snapshot.map { it.uri }.toSet().size == snapshot.size) { "Duplicate photo URI" }
        snapshot.forEach { require(it.uri.isNotBlank() && it.modifiedSeconds >= 0 && it.sizeBytes >= 0) }
        db.withTransaction {
            val catalog = db.photos().all().associateBy { it.uri }
            // Preserve A08's fail-and-keep policy, including invalid values beyond byte-length checks.
            val indexed = RoomVectorRepository(db).load(model).mapTo(HashSet()) { it.uri }
            val pending = mutableListOf<PendingPhoto>(); val skipped = mutableListOf<String>()
            for (photo in snapshot.sortedBy { it.uri }) {
                currentCoroutineContext().ensureActive()
                val old = catalog[photo.uri]
                val reason = when {
                    old == null -> IndexReason.NEW_PHOTO
                    !sameContent(old, photo) -> IndexReason.CONTENT_METADATA_CHANGED
                    photo.uri !in indexed -> IndexReason.CURRENT_VECTOR_MISSING
                    else -> null
                }
                if (reason == null) skipped.add(photo.uri) else pending.add(PendingPhoto(photo, reason))
            }
            IndexPlan(model, pending.toList(), skipped.toList())
        }
    }

    internal suspend fun isCurrent(photo: PhotoEntity, model: ModelIdentity): Boolean = withContext(Dispatchers.Default) {
        db.withTransaction {
            val old = db.photos().find(photo.uri)
            val row = db.embeddings().find(photo.uri, model.id, model.revision)
            if (row != null) {
                if (row.dimensions != model.dimensions) throw VectorIntegrityException(photo.uri, model, "Stored dimensions mismatch")
                try { Float32VectorCodec.decode(model, row.vector) }
                catch (failure: IllegalArgumentException) {
                    throw VectorIntegrityException(photo.uri, model, "Stored vector is invalid", failure)
                }
            }
            old != null && sameContent(old, photo) && row != null
        }
    }
    private fun sameContent(a: PhotoEntity, b: PhotoEntity) =
        a.modifiedSeconds == b.modifiedSeconds && a.sizeBytes == b.sizeBytes
}

/** Unsupported inputs are reported separately; other errors/cancellation propagate and committed work remains saved. */
class IncrementalPhotoIndexer(private val db: GalleryDatabase, private val encoder: ImageEncoder,
    private val metadata: PhotoMetadataReader, private val vocabulary: ConceptVocabulary? = null) {
    private val mutex = Mutex()

    /** [onProgress] receives (processed, total pending) after each photo; it runs on the indexing coroutine. */
    suspend fun run(
        current: List<PhotoEntity>,
        precomputed: IndexPlan? = null,
        onProgress: suspend (Int, Int) -> Unit = { _, _ -> },
    ): IndexRunResult = mutex.withLock {
        val model = encoder.model
        val planner = IncrementalIndexPlanner(db)
        val plan = precomputed?.takeIf { it.model == model } ?: planner.plan(current, model)
        val indexed = mutableListOf<String>(); val skipped = plan.skippedUris.toMutableList()
        val unsupported = mutableListOf<UnsupportedPhoto>()
        val single = SinglePhotoIndexer(db, encoder, metadata, vocabulary)
        for ((done, job) in plan.pending.withIndex()) {
            onProgress(done, plan.pending.size)
            currentCoroutineContext().ensureActive()
            check(encoder.model == model) { "Model changed during indexing" }
            val fresh = metadata.read(job.photo.uri)
            require(fresh.uri == job.photo.uri && fresh.modifiedSeconds >= 0 && fresh.sizeBytes >= 0)
            if (planner.isCurrent(fresh, model)) skipped.add(fresh.uri)
            else {
                try {
                    single.index(fresh.uri)
                    indexed.add(fresh.uri)
                } catch (failure: UnsupportedPhotoException) {
                    currentCoroutineContext().ensureActive()
                    unsupported.add(UnsupportedPhoto(fresh.uri, failure.reason))
                }
            }
        }
        onProgress(plan.pending.size, plan.pending.size)
        IndexRunResult(model, indexed.toList(), skipped.sorted(), unsupported.toList())
    }
}
