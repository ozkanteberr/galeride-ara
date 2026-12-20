package com.galeriara.core

import org.junit.Assert.*
import org.junit.Test

class ConceptsTest {
    private val model = ModelIdentity("test", "r1", 3)
    private val vocabulary = ConceptVocabulary(
        model,
        listOf(
            Concept("köpek", listOf("köpek", "köpekler")), Concept("kitap", listOf("kitap")),
            Concept("iskele", listOf("iskele")), Concept("kar", listOf("kar", "karlı")),
            Concept("gün batımı", listOf("gün batımı")), Concept("ağaç", listOf("ağaç")),
        ),
        floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0.6f, 0.8f, 0f, 0f, 0.6f, 0.8f, 0.8f, 0f, 0.6f),
        version = "v1",
    )

    @Test fun turkishInflectionsMatchButLongerWordsDoNot() {
        assertEquals(listOf("köpek"), vocabulary.match("Köpeğim parkta"))
        assertEquals(listOf("kitap"), vocabulary.match("masadaki KİTABI"))
        assertEquals(listOf("köpek", "ağaç"), vocabulary.match("ağaçların önünde köpekler"))
        assertEquals(emptyList<String>(), vocabulary.match("insan iskeleti"))
        assertEquals(emptyList<String>(), vocabulary.match("kardeşim"))
        assertEquals(listOf("kar"), vocabulary.match("karlı dağ"))
        assertEquals(listOf("gün batımı"), vocabulary.match("sahilde gün batımı"))
        assertEquals(emptyList<String>(), vocabulary.match("   "))
    }

    @Test fun groupsAddTheirMembersWithoutBeingTagsThemselves() {
        val grouped = ConceptVocabulary(
            model, listOf(Concept("köpek", listOf("köpek")), Concept("kedi", listOf("kedi")), Concept("ağaç", listOf("ağaç"))),
            floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), version = "v2",
            groups = listOf(ConceptGroup("hayvan", listOf("hayvan", "hayvanlar"), listOf("köpek", "kedi"))),
        )
        assertEquals(listOf("köpek", "kedi"), grouped.match("parktaki hayvanlar"))
        assertEquals("A concept named directly is not repeated", listOf("köpek", "kedi"), grouped.match("köpek ve hayvanlar"))
        assertEquals(listOf("ağaç"), grouped.match("ağaç"))
        assertTrue(grouped.tag(Embedding(model, floatArrayOf(1f, 0f, 0f))).none { it.label == "hayvan" })
        assertEquals(setOf("köpek", "kedi"), grouped.groupMembers("hayvanlar"))
        assertEquals(emptySet<String>(), grouped.groupMembers("köpek"))
        assertThrows(IllegalArgumentException::class.java) {
            ConceptVocabulary(model, listOf(Concept("köpek", listOf("köpek"))), floatArrayOf(1f, 0f, 0f), version = "v2",
                groups = listOf(ConceptGroup("hayvan", listOf("hayvan"), listOf("kedi"))))
        }
    }

    @Test fun groupQueriesShowPhotosWhoseStrongTagsIncludeAMember() {
        val animals = setOf("köpek", "kedi", "at")
        assertTrue("Second strongest tag", GroupMembership.belongs(mapOf("aile" to .40f, "kedi" to .17f, "masa" to .05f), animals))
        assertFalse("Too weak", GroupMembership.belongs(mapOf("aile" to .40f, "kedi" to .08f), animals))
        assertFalse("Third strongest tag", GroupMembership.belongs(mapOf("aile" to .4f, "masa" to .3f, "kedi" to .2f), animals))
        assertFalse(GroupMembership.belongs(mapOf("kedi" to .9f), emptySet()))

        fun photo(uri: String, score: Float) = RankedPhoto(uri, score, score, emptyList())
        val split = RelevanceFilter(.31f, .13f).split(listOf(photo("koyun", .39f), photo("ağaç", .30f), photo("at", .26f)))
        assertEquals(listOf("koyun"), split.best.map { it.uri })
        val withAnimals = split.withMembers { it.uri == "at" }
        assertEquals(listOf("koyun", "at"), withAnimals.best.map { it.uri })
        assertEquals(listOf("ağaç"), withAnimals.more.map { it.uri })
        assertSame(split, split.withMembers { false })
    }

    @Test fun shortQueriesAreWrappedInASentenceAndLongerOnesAreNot() {
        assertEquals("bir çorba resmi", QueryPrompt.wrap("çorba"))
        assertEquals("bir kırmızı araba resmi", QueryPrompt.wrap("  kırmızı araba "))
        assertEquals("sahilde koşan köpek", QueryPrompt.wrap("sahilde koşan köpek"))
    }

    @Test fun tagsAreSoftmaxScoresSortedBestFirst() {
        val tags = vocabulary.tag(Embedding(model, floatArrayOf(1f, 0f, 0f)))
        assertEquals(5, tags.size)
        assertEquals("köpek", tags.first().label)
        assertTrue(tags.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertTrue(tags.sumOf { it.score.toDouble() } <= 1.0 + 1e-6)
    }

    @Test fun hybridBonusOnlyReordersCloseCandidates() {
        val query = Embedding(model, floatArrayOf(1f, 0f, 0f))
        val close = TaggedPhoto("close", Embedding(model, floatArrayOf(0.95f, 0.31f, 0f)), mapOf("köpek" to 0.9f))
        val best = TaggedPhoto("best", Embedding(model, floatArrayOf(1f, 0.05f, 0f)))
        val far = TaggedPhoto("far", Embedding(model, floatArrayOf(0.3f, 0.95f, 0f)), mapOf("köpek" to 1f))
        val ranked = HybridRanker.rank(query, listOf(far, best, close), listOf("köpek"), limit = 3)
        assertEquals(listOf("close", "best", "far"), ranked.map { it.uri })
        assertEquals(listOf("köpek"), ranked.first().matchedTags)
        assertEquals(listOf("best", "close", "far"),
            HybridRanker.rank(query, listOf(far, best, close), emptyList(), limit = 3).map { it.uri })
    }

    @Test fun similarPhotosUseTheStoredVectorAndSkipThePhotoItself() {
        val source = TaggedPhoto("source", Embedding(model, floatArrayOf(1f, 0f, 0f)), mapOf("köpek" to 0.8f, "ağaç" to 0.2f))
        val twin = TaggedPhoto("twin", Embedding(model, floatArrayOf(0.98f, 0.2f, 0f)), mapOf("köpek" to 0.9f))
        val near = TaggedPhoto("near", Embedding(model, floatArrayOf(0.85f, 0.53f, 0f)), mapOf("kitap" to 0.5f))
        val far = TaggedPhoto("far", Embedding(model, floatArrayOf(0f, 0f, 1f)), mapOf("köpek" to 1f))
        val ranked = SimilarPhotos.rank(source, listOf(far, source, near, twin), limit = 10)
        assertEquals(listOf("twin", "near", "far"), ranked.map { it.uri })
        assertEquals("Shared tags are reported but do not add to the score", listOf("köpek"), ranked.first().matchedTags)
        assertEquals(ranked.first().similarity, ranked.first().score, 0f)
        val split = SimilarPhotos.FILTER.split(ranked)
        assertEquals(listOf("twin"), split.best.map { it.uri })
        assertEquals(listOf("near", "far"), split.more.map { it.uri })
    }

    @Test fun filterSplitKeepsEveryCandidate() {
        val ranked = listOf(RankedPhoto("a", .5f, .5f, emptyList()), RankedPhoto("b", .47f, .47f, emptyList()),
            RankedPhoto("c", .3f, .3f, emptyList()))
        val split = RelevanceFilter(.25f, .04f).split(ranked)
        assertEquals(listOf("a", "b"), split.best.map { it.uri })
        assertEquals(listOf("c"), split.more.map { it.uri })
    }

    @Test
    fun tagGuessesAreShownStrongestFirstWithTheirProbability() {
        val text = TagGuesses.describe(listOf(TagGuess("helikopter", 0.19f), TagGuess("uçak", 0.514f)))
        assertEquals("Modelin tahmini: uçak %51, helikopter %19", text)
        assertNull(TagGuesses.describe(emptyList()))
    }
}
