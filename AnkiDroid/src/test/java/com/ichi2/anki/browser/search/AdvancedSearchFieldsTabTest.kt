// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.browser.search

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.model.ResultType
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals

/**
 * Tests search strings built by AdvancedSearchFieldsTab.
 *
 * `field:*text*` must keep its asterisks working as wildcards including for field name
 * containing a space where backend quotes whole term
 */
@RunWith(AndroidJUnit4::class)
class AdvancedSearchFieldsTabTest : RobolectricTest() {
    @Test
    fun `wildcard search matches a field whose name contains a space`() =
        runTest {
            val matching = addNoteUsingNoteTypeName(NOTE_TYPE, "Front", "Back", "texting")
            // the same word in another field must not match
            addNoteUsingNoteTypeName(NOTE_TYPE, "texting", "Back", "no match here")

            val search = wildcardSearchFor("Add Reverse")

            assertEquals(listOf(matching.id), col.findNotes(search), "search was: $search")
        }

    @Test
    fun `wildcard search matches a field whose name has no space`() =
        runTest {
            val matching = addNoteUsingNoteTypeName(NOTE_TYPE, "texting", "Back", "y")
            // the same word in another field must not match
            addNoteUsingNoteTypeName(NOTE_TYPE, "no match here", "Back", "texting")

            val search = wildcardSearchFor("Front")

            assertEquals(listOf(matching.id), col.findNotes(search), "search was: $search")
        }

    /** The `field:*text*` option: exact field name, with search text wrapped in wildcards */
    private suspend fun wildcardSearchFor(fieldName: String): String =
        AdvancedSearchFieldsTab.options.getValue(ResultType("field")).buildSearchString(fieldName)

    companion object {
        private const val NOTE_TYPE = "Basic (optional reversed card)"
    }
}
