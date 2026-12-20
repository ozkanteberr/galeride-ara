package com.galeriara.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.exp

private val TURKISH = Locale.forLanguageTag("tr-TR")
private const val VOWELS = "aeıioöuü"

/** Turkish-aware normalization shared by concept matching and date parsing. */
object TurkishText {
    fun normalize(text: String): String {
        val composed = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(TURKISH)
        return buildString(composed.length) {
            // Apostrophes join Turkish suffixes to names and numbers: "2022'de" -> "2022de".
            composed.forEach { if (it !in "'’`") append(if (it.isLetterOrDigit()) it else ' ') }
        }.trim().replace(Regex("\\s+"), " ")
    }

    fun tokens(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

    /** ASCII folding for keyboards without Turkish letters: "geçen ağustos" -> "gecen agustos". */
    fun fold(word: String): String = buildString(word.length) {
        word.forEach {
            append(when (it) { 'ç' -> 'c'; 'ğ' -> 'g'; 'ı' -> 'i'; 'ö' -> 'o'; 'ş' -> 's'; 'ü' -> 'u'; else -> it })
        }
    }

    /** Final consonant softening before a vowel suffix: kitap -> kitabı, köpek -> köpeği, renk -> rengi. */
    fun soften(stem: String): String = when {
        stem.endsWith("nk") -> stem.dropLast(1) + "g"
        stem.isEmpty() -> stem
        else -> when (stem.last()) {
            'p' -> stem.dropLast(1) + "b"
            'ç' -> stem.dropLast(1) + "c"
            't' -> stem.dropLast(1) + "d"
            'k' -> stem.dropLast(1) + "ğ"
            else -> stem
        }
    }

    /**
     * True when [word] is [stem] itself or [stem] followed by a plausible inflection.
     * "köpekler", "köpeği", "plajda" match; "iskeleti" does not match "iskele", "kardeş" does not match "kar".
     */
    fun inflects(stem: String, word: String): Boolean {
        if (stem == word) return true
        if (stem.length < 3) return false
        if (word.length > stem.length && word.startsWith(stem) && suffixAllowed(stem, word[stem.length], false)) return true
        val soft = soften(stem)
        return soft != stem && word.length > soft.length && word.startsWith(soft) && suffixAllowed(soft, word[soft.length], true)
    }

    private fun suffixAllowed(stem: String, first: Char, softened: Boolean): Boolean = when {
        softened -> first in VOWELS
        stem.length == 3 -> first == 'l'
        stem.last() in VOWELS -> first in "ylsndmc"
        else -> first in VOWELS || first in "ldtmnsçc"
    }
}

data class Concept(val label: String, val aliases: List<String>) {
    init { require(label.isNotBlank() && aliases.isNotEmpty()) }
    internal val aliasTokens: List<List<String>> = aliases.map(TurkishText::tokens).filter { it.isNotEmpty() }
}

data class ConceptTag(val label: String, val score: Float)

/**
 * A query-side group ("hayvan" -> köpek, kedi, ...): naming the group in a query also matches its member
 * concepts. Groups are never tagged, so they do not change any photo's tags.
 */
data class ConceptGroup(val label: String, val aliases: List<String>, val members: List<String>) {
    init { require(label.isNotBlank() && aliases.isNotEmpty() && members.isNotEmpty()) }
    internal val aliasTokens: List<List<String>> = aliases.map(TurkishText::tokens).filter { it.isNotEmpty() }
}

/**
 * Short queries are wrapped in a sentence before encoding. The multilingual text model was distilled on
 * sentences, so a bare word ("çorba") lands far from its photos while "bir çorba resmi" does not
 * (measured on held-out XM3600 photos: tools/short_queries.py). Mirrors concept_index.query_prompt.
 */
object QueryPrompt {
    const val MAX_WORDS = 2

    fun wrap(query: String): String {
        val text = query.trim()
        return if (TurkishText.tokens(text).size in 1..MAX_WORDS) "bir $text resmi" else text
    }
}

/**
 * Turkish concept vocabulary encoded once with the text model (vectors are L2-normalized rows).
 * Photos are tagged by a softmax over all concepts, so a tag score is comparable across photos.
 */
class ConceptVocabulary(
    val model: ModelIdentity,
    val concepts: List<Concept>,
    vectors: FloatArray,
    val version: String,
    private val logitScale: Float = 100f,
    private val topTags: Int = 5,
    val groups: List<ConceptGroup> = emptyList(),
) {
    private val matrix = vectors.copyOf()
    private val byLabel = concepts.withIndex().associate { it.value.label to it.index }

    init {
        require(concepts.isNotEmpty() && byLabel.size == concepts.size) { "Concept labels must be unique" }
        require(matrix.size == concepts.size * model.dimensions) { "Concept vector size mismatch" }
        require(matrix.all { it.isFinite() } && logitScale > 0f && topTags > 0 && version.isNotBlank())
        require(groups.all { group -> group.members.all { it in byLabel } }) { "Group member is not a concept" }
    }

    /**
     * Concepts named in the query, allowing Turkish inflections ("köpeğim", "plajda", "ağaçların"), followed by
     * the members of any group the query names ("hayvanlar" -> köpek, kedi, ...).
     */
    fun match(query: String): List<String> {
        val words = TurkishText.tokens(query)
        if (words.isEmpty()) return emptyList()
        fun named(aliases: List<List<String>>) =
            aliases.any { alias -> alias.all { part -> words.any { TurkishText.inflects(part, it) } } }
        val direct = concepts.filter { named(it.aliasTokens) }.map { it.label }
        val grouped = groups.filter { named(it.aliasTokens) }.flatMap { it.members }
        return (direct + grouped).distinct()
    }

    /** Members of the groups the query names ("hayvanlar" -> köpek, kedi, ...); empty when it names none. */
    fun groupMembers(query: String): Set<String> {
        val words = TurkishText.tokens(query)
        return groups.filter { group -> group.aliasTokens.any { alias -> alias.all { part -> words.any { TurkishText.inflects(part, it) } } } }
            .flatMapTo(LinkedHashSet()) { it.members }
    }

    fun tag(embedding: Embedding): List<ConceptTag> {
        require(embedding.model == model) { "Concept vocabulary belongs to another model" }
        val values = embedding.values()
        val dimensions = model.dimensions
        val logits = DoubleArray(concepts.size) { row ->
            var dot = 0.0
            val offset = row * dimensions
            for (i in 0 until dimensions) dot += values[i].toDouble() * matrix[offset + i]
            logitScale * dot
        }
        val max = logits.max()
        val weights = DoubleArray(logits.size) { exp(logits[it] - max) }
        val total = weights.sum()
        return weights.indices.sortedByDescending { weights[it] }.take(topTags)
            .map { ConceptTag(concepts[it].label, (weights[it] / total).toFloat()) }
    }

    fun contains(label: String) = label in byLabel
}

/** One of the visual model's stored guesses for a photo: a concept and its probability (0..1). */
data class TagGuess(val label: String, val score: Float)

object TagGuesses {
    /**
     * Preview text: tags are the model's guesses, not facts, so they are shown with their probability
     * ("Modelin tahmini: uçak %51, helikopter %19"). Strongest first; null when there is nothing to show.
     */
    fun describe(guesses: List<TagGuess>): String? =
        guesses.sortedByDescending { it.score }
            .joinToString(", ") { "${it.label} %${Math.round(it.score * 100)}" }
            .takeIf { it.isNotEmpty() }
            ?.let { "Modelin tahmini: $it" }
}
