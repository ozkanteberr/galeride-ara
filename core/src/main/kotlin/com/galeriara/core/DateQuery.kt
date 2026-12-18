package com.galeriara.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** A query split into its visual description and an optional capture-date range (inclusive millis). */
data class DateQuery(val text: String, val range: LongRange?, val label: String?)

/**
 * Rule-based Turkish time expressions: "dün", "geçen hafta", "bu ay", "geçen yaz", "ağustosta",
 * "2023 yazı", "mart 2024", "2022'de". The visual part of the query is returned without them.
 */
object DateQueryParser {
    // Matching is done on ASCII-folded words, so "gecen agustos" works like "geçen ağustos".
    private val months = listOf("ocak", "şubat", "mart", "nisan", "mayıs", "haziran", "temmuz", "ağustos",
        "eylül", "ekim", "kasım", "aralık")
    private val foldedMonths = months.map(TurkishText::fold)
    private val seasons = mapOf("kis" to 12, "ilkbahar" to 3, "bahar" to 3, "yaz" to 6, "sonbahar" to 9, "guz" to 9)
    private val seasonNames = mapOf(12 to "Kış", 3 to "İlkbahar", 6 to "Yaz", 9 to "Sonbahar")
    private val fillers = setOf("yili", "yilinda", "yil", "senesi", "senesinde", "ayi", "ayinda", "tarihinde", "icinde")
    private val yearPattern = Regex("^(19[7-9]\\d|20\\d\\d)([a-z]{0,4})$")

    fun parse(query: String, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DateQuery {
        val original = TurkishText.tokens(query)
        val words = original.map(TurkishText::fold)
        val used = BooleanArray(words.size)
        var start: LocalDate? = null
        var end: LocalDate? = null
        var label: String? = null

        fun set(from: LocalDate, to: LocalDate, name: String, vararg indices: Int) {
            if (start != null) return
            start = from; end = to; label = name
            indices.forEach { used[it] = true }
        }

        val year = words.indices.firstNotNullOfOrNull { i -> yearPattern.find(words[i])?.let { i to it.groupValues[1].toInt() } }

        for (i in words.indices) {
            val word = words[i]
            val next = words.getOrNull(i + 1)
            val relative = word == "bu" || word == "gecen" || word == "gectigimiz"
            when {
                word == "bugun" -> set(today, today, "Bugün", i)
                word == "dun" -> set(today.minusDays(1), today.minusDays(1), "Dün", i)
                relative && next != null && (next.startsWith("hafta")) -> {
                    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    val from = if (word == "bu") monday else monday.minusWeeks(1)
                    set(from, from.plusDays(6), if (word == "bu") "Bu hafta" else "Geçen hafta", i, i + 1)
                }
                relative && next != null && next.startsWith("ay") && next.length <= 5 -> {
                    val month = if (word == "bu") today.withDayOfMonth(1) else today.withDayOfMonth(1).minusMonths(1)
                    set(month, month.plusMonths(1).minusDays(1), if (word == "bu") "Bu ay" else "Geçen ay", i, i + 1)
                }
                relative && next != null && (next.startsWith("yil") || next.startsWith("sene")) -> {
                    val y = if (word == "bu") today.year else today.year - 1
                    set(LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31), "$y", i, i + 1)
                }
                relative && next != null && seasonOf(next) != null -> {
                    val startMonth = seasonOf(next)!!
                    val from = if (word == "bu") seasonStart(today.year, startMonth, today) else lastCompletedSeason(today, startMonth)
                    set(from, from.plusMonths(3).minusDays(1), "${seasonNames.getValue(startMonth)} ${seasonYear(from)}", i, i + 1)
                }
                monthOf(word) != null -> {
                    val month = monthOf(word)!!
                    val y = year?.second ?: if (month <= today.monthValue) today.year else today.year - 1
                    val from = LocalDate.of(y, month, 1)
                    val indices = listOfNotNull(i, year?.first).toIntArray()
                    set(from, from.plusMonths(1).minusDays(1), "${months[month - 1].replaceFirstChar { it.titlecase() }} $y", *indices)
                }
                year != null && i == year.first && next != null && seasonOf(next) != null -> {
                    val startMonth = seasonOf(next)!!
                    val from = if (startMonth == 12) LocalDate.of(year.second - 1, 12, 1) else LocalDate.of(year.second, startMonth, 1)
                    set(from, from.plusMonths(3).minusDays(1), "${seasonNames.getValue(startMonth)} ${year.second}", i, i + 1)
                }
            }
        }
        if (start == null && year != null) {
            set(LocalDate.of(year.second, 1, 1), LocalDate.of(year.second, 12, 31), "${year.second}", year.first)
        }
        if (start != null) {
            words.indices.filter { used[it] }.maxOrNull()?.let { last ->
                if (words.getOrNull(last + 1) in fillers) used[last + 1] = true
            }
        }
        val text = original.filterIndexed { index, _ -> !used[index] }.joinToString(" ")
        val range = start?.let { from ->
            val first = from.atStartOfDay(zone).toInstant().toEpochMilli()
            val last = end!!.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
            first..last
        }
        return DateQuery(if (range == null) query.trim() else text, range, label)
    }

    private fun monthOf(word: String): Int? = foldedMonths.indexOfFirst { name ->
        word == name || (word.startsWith(name) && word.length - name.length <= 3 &&
            word.substring(name.length) in setOf("ta", "te", "da", "de", "in", "un", "i", "u"))
    }.takeIf { it >= 0 }?.plus(1)

    private fun seasonOf(word: String): Int? = seasons.entries.firstOrNull { (name, _) ->
        word == name || (word.startsWith(name) && word.length - name.length <= 3 &&
            word.substring(name.length).all { it in "iudntaes" })
    }?.value

    private fun seasonStart(year: Int, startMonth: Int, today: LocalDate): LocalDate =
        if (startMonth == 12) {
            // "Bu kış" in January-February refers to the winter that began last December.
            if (today.monthValue <= 2) LocalDate.of(year - 1, 12, 1) else LocalDate.of(year, 12, 1)
        } else LocalDate.of(year, startMonth, 1)

    private fun lastCompletedSeason(today: LocalDate, startMonth: Int): LocalDate {
        var from = seasonStart(today.year, startMonth, today)
        while (!from.plusMonths(3).isBefore(today.plusDays(1)) || from.isAfter(today)) from = from.minusYears(1)
        return from
    }

    private fun seasonYear(from: LocalDate) = if (from.monthValue == 12) from.year + 1 else from.year
}
