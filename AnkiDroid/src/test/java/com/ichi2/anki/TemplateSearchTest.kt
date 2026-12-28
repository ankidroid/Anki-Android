// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemplateSearchTest {
    @Test
    fun `an empty query matches nothing`() {
        val search = TemplateSearch.search("{{Front}}", "")

        assertEquals(emptyList(), search.matches)
        assertNull(search.currentMatch)
        assertFalse(search.hasPrevious)
        assertFalse(search.hasNext)
    }

    @Test
    fun `a missing query matches nothing`() {
        val search = TemplateSearch.search("{{Front}}", "Back")

        assertEquals(emptyList(), search.matches)
        assertNull(search.currentIndex)
    }

    @Test
    fun `matches ignore case`() {
        val search = TemplateSearch.search("{{Front}} front FRONT", "front")

        assertEquals(listOf(2..6, 10..14, 16..20), search.matches)
    }

    @Test
    fun `matches do not overlap`() {
        val search = TemplateSearch.search("aaaa", "aa")

        assertEquals(listOf(0..1, 2..3), search.matches)
    }

    @Test
    fun `selects the first match by default`() {
        val search = TemplateSearch.search("ab ab ab", "ab")

        assertEquals(0, search.currentIndex)
        assertEquals(0..1, search.currentMatch)
    }

    @Test
    fun `selects the first match at or after the given position`() {
        assertEquals(1, TemplateSearch.search("ab ab ab", "ab", from = 3).currentIndex)
        assertEquals(2, TemplateSearch.search("ab ab ab", "ab", from = 4).currentIndex)
    }

    @Test
    fun `selects the last match if none comes after the given position`() {
        assertEquals(2, TemplateSearch.search("ab ab ab", "ab", from = 7).currentIndex)
    }

    @Test
    fun `next and previous move between matches`() {
        val first = TemplateSearch.search("ab ab ab", "ab")

        val second = first.next()
        assertEquals(1, second.currentIndex)
        assertEquals(3..4, second.currentMatch)

        assertEquals(0, second.previous().currentIndex)
    }

    @Test
    fun `previous is unavailable on the first match`() {
        val first = TemplateSearch.search("ab ab", "ab")

        assertFalse(first.hasPrevious)
        assertTrue(first.hasNext)
        assertEquals(first, first.previous())
    }

    @Test
    fun `next is unavailable on the last match`() {
        val last = TemplateSearch.search("ab ab", "ab").next()

        assertTrue(last.hasPrevious)
        assertFalse(last.hasNext)
        assertEquals(last, last.next())
    }

    @Test
    fun `a single match has no previous or next`() {
        val search = TemplateSearch.search("{{Front}}", "Front")

        assertFalse(search.hasPrevious)
        assertFalse(search.hasNext)
    }
}
