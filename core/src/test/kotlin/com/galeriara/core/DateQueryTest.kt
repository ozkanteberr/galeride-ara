package com.galeriara.core

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class DateQueryTest {
    private val today = LocalDate.of(2026, 12, 18)
    private fun parse(text: String) = DateQueryParser.parse(text, today, ZoneOffset.UTC)
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun range(from: LocalDate, to: LocalDate) =
        day(from.year, from.monthValue, from.dayOfMonth)..(day(to.year, to.monthValue, to.dayOfMonth) + 86_399_999)

    @Test fun relativeExpressionsAreRemovedFromTheVisualQuery() {
        val summer = parse("geçen yaz denizde çekilen fotoğraflar")
        assertEquals("denizde çekilen fotoğraflar", summer.text)
        assertEquals(range(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 8, 31)), summer.range)
        assertEquals("Yaz 2026", summer.label)
        assertEquals(range(today.minusDays(1), today.minusDays(1)), parse("dün kedi").range)
        assertEquals(range(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13)), parse("geçen hafta").range)
        assertEquals(range(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), parse("geçen ay pasta").range)
        assertEquals(range(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)), parse("geçen sene tatil").range)
        assertEquals(range(LocalDate.of(2025, 12, 1), LocalDate.of(2026, 2, 28)), parse("geçen kış kar").range)
    }

    @Test fun monthsYearsAndSuffixes() {
        val august = parse("ağustosta plaj")
        assertEquals("plaj", august.text)
        assertEquals(range(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)), august.range)
        assertEquals(range(LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 31)), parse("mart 2024 doğum günü").range)
        val year = parse("2022'de çekilen köpek")
        assertEquals("çekilen köpek", year.text)
        assertEquals(range(LocalDate.of(2022, 1, 1), LocalDate.of(2022, 12, 31)), year.range)
        assertEquals(range(LocalDate.of(2023, 6, 1), LocalDate.of(2023, 8, 31)), parse("2023 yazı").range)
        assertEquals("köpek", parse("2023 yılında köpek").text)
    }

    @Test fun lettersWithoutTurkishKeyboardAreUnderstood() {
        val summer = parse("gecen yaz denizde")
        assertEquals("denizde", summer.text)
        assertEquals(range(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 8, 31)), summer.range)
        assertEquals(range(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)), parse("agustosta").range)
        assertEquals(range(today, today), parse("bugun").range)
    }

    @Test fun queriesWithoutDatesAreUntouched() {
        val plain = parse("Yaz tatilinde kumsal")
        assertNull(plain.range)
        assertEquals("Yaz tatilinde kumsal", plain.text)
        assertNull(parse("kırmızı araba").range)
    }
}
