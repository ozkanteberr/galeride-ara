package com.galeriara.core

import org.junit.Assert.*
import org.junit.Test

class RelevanceFilterTest {
    @Test fun weakBestResultDoesNotForceAMatch() {
        assertTrue(RelevanceFilter(.25f, .03f).select(listOf(SearchHit("weak", .24f))).isEmpty())
    }
    @Test fun absoluteFloorAndDistanceFromBestAreBothApplied() {
        val hits = listOf(SearchHit("best", .5f), SearchHit("close", .48f), SearchHit("distant", .4f), SearchHit("weak", .2f))
        assertEquals(listOf("best", "close"), RelevanceFilter(.25f, .03f).select(hits).map { it.uri })
        assertEquals(listOf("best", "close", "distant"), RelevanceFilter(.25f, .5f).select(hits).map { it.uri })
    }
    @Test fun inclusiveBoundariesAndTiesPreserveRankOrder() {
        val hits = listOf(SearchHit("a", .5f), SearchHit("b", .5f), SearchHit("c", .25f), SearchHit("d", .249f))
        assertEquals(hits.take(3), RelevanceFilter(.25f, .25f).select(hits))
        assertEquals(hits.take(2), RelevanceFilter(.25f, 0f).select(hits))
    }
    @Test fun emptyInputAndInvalidValues() {
        assertTrue(RelevanceFilter(.25f, .03f).select(emptyList()).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { RelevanceFilter(Float.NaN, .03f) }
        assertThrows(IllegalArgumentException::class.java) { RelevanceFilter(.25f, -1f) }
        assertThrows(IllegalArgumentException::class.java) { RelevanceFilter(.25f, .03f).select(listOf(SearchHit("invalid", Float.NaN))) }
    }
}
