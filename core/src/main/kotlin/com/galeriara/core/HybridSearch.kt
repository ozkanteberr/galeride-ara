package com.galeriara.core

import java.util.PriorityQueue

/** A persisted photo vector with its stored Turkish concept tags (label -> softmax score). */
data class TaggedPhoto(val uri: String, val embedding: Embedding, val tags: Map<String, Float> = emptyMap())

data class RankedPhoto(val uri: String, val score: Float, val similarity: Float, val matchedTags: List<String>) {
    fun asHit() = SearchHit(uri, score)
}

/**
 * Cosine ranking with a bounded Turkish tag bonus: score = cosine + weight * max(tag score of concepts named
 * in the query). With weight 0.1 a tag can only reorder photos whose cosines are already close
 * (calibrated on the A14 development queries; see evaluation/concepts_hybrid.json).
 */
object HybridRanker {
    const val DEFAULT_TAG_WEIGHT = 0.1f

    fun rank(
        query: Embedding,
        photos: List<TaggedPhoto>,
        matchedConcepts: List<String>,
        limit: Int,
        tagWeight: Float = DEFAULT_TAG_WEIGHT,
    ): List<RankedPhoto> {
        require(limit > 0 && tagWeight.isFinite() && tagWeight >= 0f)
        val bestFirst = compareByDescending<RankedPhoto> { it.score }.thenBy { it.uri }
        val heap = PriorityQueue(bestFirst.reversed())
        for (photo in photos) {
            if (photo.embedding.model != query.model) continue
            val similarity = query.similarity(photo.embedding)
            var bonus = 0f
            val matched = ArrayList<String>(2)
            for (label in matchedConcepts) {
                val tagScore = photo.tags[label] ?: continue
                matched += label
                if (tagScore > bonus) bonus = tagScore
            }
            heap.add(RankedPhoto(photo.uri, similarity + tagWeight * bonus, similarity, matched))
            if (heap.size > limit) heap.poll()
        }
        return heap.sortedWith(bestFirst)
    }
}

/** Splits ranked candidates into confident matches and the remaining, less similar candidates. */
data class SearchSplit(val best: List<RankedPhoto>, val more: List<RankedPhoto>)

fun RelevanceFilter.split(ranked: List<RankedPhoto>): SearchSplit {
    val kept = select(ranked.map { it.asHit() }).mapTo(HashSet()) { it.uri }
    return SearchSplit(ranked.filter { it.uri in kept }, ranked.filterNot { it.uri in kept })
}
