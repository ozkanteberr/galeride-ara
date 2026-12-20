package com.galeriara.data.search

import android.os.SystemClock
import androidx.room.InvalidationTracker
import com.galeriara.core.DateQueryParser
import com.galeriara.core.GroupMembership
import com.galeriara.core.HybridRanker
import com.galeriara.core.QueryPrompt
import com.galeriara.core.RelevanceFilter
import com.galeriara.core.SimilarPhotos
import com.galeriara.core.TaggedPhoto
import com.galeriara.core.TagGuess
import com.galeriara.core.split
import com.galeriara.core.withMembers
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.LabelCount
import com.galeriara.data.PhotoEntity
import com.galeriara.data.encoding.ClipQueryEncoder
import com.galeriara.data.encoding.MultilingualClipProfile
import com.galeriara.data.models.ModelManager
import com.galeriara.data.vectors.RoomVectorRepository
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The chosen photo has no stored vector yet (indexing has not reached it). */
class PhotoNotIndexedException : IllegalStateException("Photo is not indexed yet")

data class SearchResult(val photo: PhotoEntity, val score: Float?, val matchedTags: List<String> = emptyList())

data class SearchOutcome(
    val query: String,
    /** Confident matches (relevance filter calibrated on development queries). */
    val best: List<SearchResult>,
    /** Remaining top candidates, shown on request as "less similar". */
    val more: List<SearchResult>,
    val matchedConcepts: List<String>,
    val dateLabel: String?,
    /** Indexed photos that were eligible for this query (accessible, current, in the date range). */
    val searchedPhotos: Int,
    /** Accessible photos that are not indexed yet, so the user knows results may be incomplete. */
    val unindexedPhotos: Int,
    val elapsedMillis: Long,
)

/**
 * Search path: Turkish date expression -> text encoder (kept open between queries) -> in-memory index of
 * stored photo vectors and tags -> hybrid top-k -> relevance split. Photos are never re-analysed here;
 * the visual model is not loaded at all (PDF 2.1(b)).
 */
class SearchEngine(
    private val db: GalleryDatabase,
    /** Accessible photos by URI (GalleryRepository.snapshot; a fixed set in device measurements). */
    private val visiblePhotos: suspend () -> Map<String, PhotoEntity>,
    private val models: ModelManager,
    private val concepts: ConceptRepository,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val encoderLock = Mutex()
    private var encoder: ClipQueryEncoder? = null
    private val indexLock = Mutex()
    @Volatile private var index: List<TaggedPhoto>? = null
    @Volatile private var generation = 0L

    init {
        db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(arrayOf("embeddings", "photo_tags")) {
            override fun onInvalidated(tables: Set<String>) {
                generation++
                index = null
            }
        })
    }

    suspend fun search(rawQuery: String, candidateLimit: Int = CANDIDATES): SearchOutcome {
        val started = SystemClock.elapsedRealtime()
        val query = rawQuery.trim()
        require(query.isNotEmpty())
        val parsed = DateQueryParser.parse(query, today())
        val visible = visiblePhotos()
        val inRange = parsed.range?.let { range -> visible.values.filter { it.effectiveDateMillis in range } }
            ?: visible.values.toList()

        if (parsed.text.isBlank() && parsed.range != null) {
            val photos = inRange.sortedByDescending { it.effectiveDateMillis }.map { SearchResult(it, null) }
            return SearchOutcome(query, photos, emptyList(), emptyList(), parsed.label, photos.size, 0,
                SystemClock.elapsedRealtime() - started)
        }

        models.requireReady()
        val vocabulary = concepts.vocabulary()
        val queryVector = encode(QueryPrompt.wrap(parsed.text))
        val eligible = inRange.mapTo(HashSet()) { it.uri }
        val candidates = loadIndex().filter { it.uri in eligible }
        val matched = vocabulary.match(parsed.text)
        val ranked = withContext(Dispatchers.Default) {
            HybridRanker.rank(queryVector, candidates, matched, candidateLimit)
        }
        val members = vocabulary.groupMembers(parsed.text)
        val tagsByUri = if (members.isEmpty()) emptyMap() else candidates.associate { it.uri to it.tags }
        val split = FILTER.split(ranked).withMembers { GroupMembership.belongs(tagsByUri[it.uri].orEmpty(), members) }
        fun results(list: List<com.galeriara.core.RankedPhoto>) =
            list.mapNotNull { hit -> visible[hit.uri]?.let { SearchResult(it, hit.similarity, hit.matchedTags) } }
        return SearchOutcome(query, results(split.best), results(split.more), matched, parsed.label,
            candidates.size, (eligible.size - candidates.size).coerceAtLeast(0), SystemClock.elapsedRealtime() - started)
    }

    /**
     * Photos that look like [photo], found with its stored vector: no model runs and nothing is analysed
     * again. Only accessible, indexed photos take part.
     */
    suspend fun similarTo(photo: PhotoEntity, candidateLimit: Int = CANDIDATES): SearchOutcome {
        val started = SystemClock.elapsedRealtime()
        val visible = visiblePhotos()
        val indexed = loadIndex()
        val target = indexed.firstOrNull { it.uri == photo.uri } ?: throw PhotoNotIndexedException()
        val candidates = indexed.filter { it.uri in visible && it.uri != photo.uri }
        val ranked = withContext(Dispatchers.Default) { SimilarPhotos.rank(target, candidates, candidateLimit) }
        val split = SimilarPhotos.FILTER.split(ranked)
        fun results(list: List<com.galeriara.core.RankedPhoto>) =
            list.mapNotNull { hit -> visible[hit.uri]?.let { SearchResult(it, hit.similarity, hit.matchedTags) } }
        val others = (visible.size - 1).coerceAtLeast(0)
        return SearchOutcome(photo.name, results(split.best), results(split.more), emptyList(), null, candidates.size,
            (others - candidates.size).coerceAtLeast(0), SystemClock.elapsedRealtime() - started)
    }

    /** Plain list API kept for the A13/A15 device measurements: confident matches only. */
    suspend fun searchPhotos(query: String): List<PhotoEntity> = search(query).best.map { it.photo }

    suspend fun tagsFor(uri: String): List<TagGuess> {
        val vocabulary = concepts.vocabulary()
        return db.tags().forPhoto(uri, vocabulary.version).filter { it.score >= TAG_DISPLAY_SCORE }
            .map { TagGuess(it.label, it.score) }
    }

    /** Most common confident tags in the gallery, for one-tap browsing. */
    suspend fun topTags(limit: Int = 12): List<LabelCount> =
        db.tags().topLabels(concepts.vocabulary().version, TAG_DISPLAY_SCORE, limit)

    /** Opens the text model in the background so the first search does not pay the ~1 s load. */
    fun warmUp() {
        scope.launch {
            runCatching {
                models.requireReady()
                concepts.vocabulary()
                encoderLock.withLock { openEncoder() }
                loadIndex()
            }
        }
    }

    /** Frees the ~150 MB text session when the app is backgrounded; it reopens on the next search. */
    fun release() {
        scope.launch(NonCancellable + Dispatchers.IO) {
            encoderLock.withLock {
                encoder?.close()
                encoder = null
            }
            index = null
        }
    }

    /** Encoding holds the lock, so [release] cannot close the session in the middle of a query. */
    private suspend fun encode(text: String) = encoderLock.withLock { openEncoder().encodeTurkish(text) }

    private suspend fun openEncoder(): ClipQueryEncoder =
        encoder ?: ClipQueryEncoder.open(models.textSources()).also { encoder = it }

    /**
     * Vectors and tags stay in memory between searches (200 photos: ~0.4 MB). Room's invalidation tracker
     * drops the cache after writes; the row count check also covers writes not yet reported by the tracker.
     */
    private suspend fun loadIndex(): List<TaggedPhoto> {
        val model = MultilingualClipProfile.identity
        val rows = db.embeddings().count(model.id, model.revision)
        index?.takeIf { it.size == rows }?.let { return it }
        return indexLock.withLock {
            index?.takeIf { it.size == rows } ?: withContext(Dispatchers.IO) {
                val startedAt = generation
                val version = concepts.vocabulary().version
                val tags = db.tags().forVersion(version).groupBy({ it.photoUri }, { it.label to it.score })
                    .mapValues { (_, pairs) -> pairs.toMap() }
                val loaded = RoomVectorRepository(db).load(model).map { TaggedPhoto(it.uri, it.embedding, tags[it.uri].orEmpty()) }
                if (generation == startedAt) index = loaded
                loaded
            }
        }
    }

    companion object {
        /**
         * F0.5 on 159 single-concept queries over held-out XM3600 photos (evaluation/short_queries.json). Queries
         * with no confident match still show their closest photos.
         */
        val FILTER = RelevanceFilter(minimumSimilarity = 0.31f, maximumDropFromBest = 0.13f)
        const val CANDIDATES = 30
        const val TAG_DISPLAY_SCORE = 0.15f
    }
}
