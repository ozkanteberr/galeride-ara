package com.galeriara.core

/**
 * Score cutoffs for displayed results, independent of exact ranking and model embeddings.
 * Scores are cosines, optionally plus the bounded tag bonus of [HybridRanker].
 */
class RelevanceFilter(val minimumSimilarity: Float, val maximumDropFromBest: Float) {
    init {
        require(minimumSimilarity.isFinite() && minimumSimilarity in -1f..1f)
        require(maximumDropFromBest.isFinite() && maximumDropFromBest in 0f..2f)
    }

    fun select(hits: List<SearchHit>): List<SearchHit> {
        if (hits.isEmpty()) return emptyList()
        require(hits.all { it.similarity.isFinite() && it.similarity in -1f..2f })
        val cutoff = maxOf(minimumSimilarity, hits.maxOf { it.similarity } - maximumDropFromBest)
        return hits.filter { it.similarity >= cutoff }
    }
}
