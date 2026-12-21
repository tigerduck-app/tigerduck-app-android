package org.ntust.app.tigerduck.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A search on the device as iOS's `localizedStandardContains` makes it: case and diacritics aside. */
class SearchTextTest {

    private fun holds(text: String, query: String) = SearchText.fold(text).contains(SearchText.fold(query))

    @Test
    fun `case is set aside, either way round`() {
        assertTrue(holds("Midterm Exam", "midterm"))
        assertTrue(holds("midterm exam", "EXAM"))
        assertTrue("a dotted capital I", holds("İstanbul", "istanbul"))
        assertTrue("a final sigma", holds("ΟΔΟΣ", "οδος"))
    }

    @Test
    fun `accents are set aside, in the text and in the query`() {
        assertTrue(holds("Résumé Café", "RESUME cafe"))
        assertTrue(holds("Resume Cafe", "résumé café"))
        assertTrue(holds("Introducción", "introduccion"))
    }

    @Test
    fun `a precomposed letter and its decomposed spelling read alike`() {
        assertTrue(holds("Café", "café"))
        assertTrue(holds("café", "Café"))
    }

    @Test
    fun `a sharp s reads as the ss it capitalizes to, either way round`() {
        assertTrue(holds("Straße", "STRASSE"))
        assertTrue(holds("STRASSE", "straße"))
        assertTrue(holds("Strasse", "Straße"))
    }

    @Test
    fun `a kana's voicing marks keep it a different letter`() {
        assertFalse(holds("が", "か"))
        assertFalse(holds("か", "が"))
        assertFalse(holds("ぱ", "は"))
        assertFalse(holds("ば", "ぱ"))
        assertTrue(holds("がっこう", "が"))
        assertTrue("decomposed kana reads as composed", holds("か\u3099", "が"))
        assertTrue(holds("ヴァイオリン", "ヴァ"))
        assertFalse(holds("ヴァイオリン", "ウァ"))
    }

    @Test
    fun `Latin still sets case and accents aside beside kana`() {
        assertTrue(holds("Café がっこう", "CAFE が"))
    }

    @Test
    fun `Chinese is matched as typed`() {
        assertTrue(holds("第三週 期中考", "期中"))
        assertFalse(holds("第三週 期中考", "期末"))
        assertTrue("a title as it is", holds("計算機概論（一）", "計算機概論（一）"))
        assertTrue(holds("計算機概論（一）", "概論"))
    }

    @Test
    fun `a Hangul syllable does not match part of another`() {
        assertTrue(holds("가방", "가"))
        assertFalse(holds("각", "가"))
    }

    @Test
    fun `other letters stay apart`() {
        assertFalse(holds("lab", "lap"))
        assertFalse(holds("Resume", "resumes"))
    }
}
