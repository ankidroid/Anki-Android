// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.os.Bundle
import android.os.Looper
import android.text.style.BackgroundColorSpan
import android.view.MenuItem
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.dialogs.InsertFieldDialog
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests the search bar of the [CardTemplateEditor]: issue #10843 */
@RunWith(AndroidJUnit4::class)
class CardTemplateEditorSearchTest : RobolectricTest() {
    @Test
    fun `typing a query selects and highlights the first match`() =
        withTemplate("<div>{{Front}}</div>\n<div>{{Front}}</div>") {
            searchFor("front")

            assertEquals(7..11, editText.selectedRange)
            assertEquals(listOf(7..11), editText.highlightedRanges)
        }

    @Test
    fun `typing a longer query stays on the same match`() =
        withTemplate("{{Front}} {{Front}}") {
            editText.setSelection(5)
            searchFor("fr")
            searchFor("fro")

            assertEquals(12..14, editText.selectedRange)
        }

    @Test
    fun `the search starts from the cursor`() =
        withTemplate("{{Front}} {{Front}}") {
            editText.setSelection(5)

            searchFor("front")

            assertEquals(12..16, editText.selectedRange)
        }

    @Test
    fun `a query which does not match highlights nothing`() =
        withTemplate("{{Front}}") {
            searchFor("back")

            assertEquals(emptyList(), editText.highlightedRanges)
        }

    @Test
    fun `the search scrolls to a match which is out of view`() =
        withTemplate("line\n".repeat(500) + "{{Front}}") {
            searchFor("front")

            assertTrue(currentFragment!!.binding.scrollView.scrollY > 0, "scrolled to the match")
        }

    @Test
    fun `closing the search removes the highlight and keeps the match selected`() =
        withTemplate("<div>{{Front}}</div>") {
            searchFor("front")

            searchItem.collapseActionView()
            advanceRobolectricLooper()

            assertEquals(emptyList(), editText.highlightedRanges)
            assertEquals(7..11, editText.selectedRange)
            assertNull(currentFragment!!.search)
        }

    @Test
    fun `opening the search focuses the query`() =
        withTemplate("{{Front}}") {
            searchItem.expandActionView()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

            assertEquals(searchBar.queryField, window.decorView.findFocus())
        }

    @Test
    fun `reopening the search clears the previous query`() =
        withTemplate("<div>{{Front}}</div>") {
            searchFor("front")
            searchItem.collapseActionView()
            advanceRobolectricLooper()

            searchItem.expandActionView()
            advanceRobolectricLooper()

            assertEquals("", searchBar.queryField.text.toString())
        }

    @Test
    fun `the highlight is not saved in the template`() =
        withTemplate("<div>{{Front}}</div>") {
            searchFor("front")

            assertEquals("<div>{{Front}}</div>", tempNoteType!!.getTemplate(0).qfmt)
        }

    @Test
    fun `back closes the search before confirming discarding edits`() =
        withTemplate("<div>{{Front}}</div>") {
            searchFor("front")

            onBackPressedDispatcher.onBackPressed()
            advanceRobolectricLooper()

            assertFalse(searchItem.isActionViewExpanded, "search closed")
            assertNull(ShadowDialog.getLatestDialog(), "no discard dialog")
            assertFalse(isFinishing)
        }

    /**
     * The search selects its match in the editor so the user can type over it, but that selection
     * isn't drawn while the search bar has the focus: only the search highlight is visible.
     *
     * 'Insert field' replaces the editor's selection, so while the search bar was open it deleted
     * the matched text, which the user never selected and can't see is selected. Inserting a field
     * must keep the text of the match and add the field after it.
     */
    @Test
    fun `inserting a field while searching keeps the matched text`() =
        withTemplate("<div>{{Front}}</div>") {
            // selects and highlights 'div', which stays selected while the query has the focus
            searchFor("div")
            assertEquals(1..3, editText.selectedRange, "the match is selected")

            insertField("{{Back}}")

            // before the fix the selected match was replaced, giving '<{{Back}}>{{Front}}</div>'
            assertEquals("<div{{Back}}>{{Front}}</div>", editText.text.toString())
        }

    /**
     * Closing the search bar gives the editor the focus back and leaves the match selected, which
     * is now drawn. Replacing a visible selection is what an editor does, so this is unchanged.
     */
    @Test
    fun `inserting a field after closing the search replaces the selected match`() =
        withTemplate("<div>{{Front}}</div>") {
            searchFor("div")

            searchItem.collapseActionView()
            advanceRobolectricLooper()
            insertField("{{Back}}")

            assertEquals("<{{Back}}>{{Front}}</div>", editText.text.toString())
        }

    /**
     * The user can tap into the editor while the search bar is open. The editor then has the focus
     * and draws its selection, so a selection made there is replaced as it is when the bar is shut:
     * only the search's own hidden selection of its match is kept.
     */
    @Test
    fun `inserting a field replaces a selection made while the search is open`() =
        withTemplate("<div>{{Front}}</div>") {
            searchFor("front")
            // the user taps into the editor, which takes the focus and draws what it selects
            editText.requestFocus()
            editText.setSelection(1, 4)

            insertField("{{Back}}")

            assertEquals("<{{Back}}>{{Front}}</div>", editText.text.toString())
        }

    /** Delivers the field chosen in [InsertFieldDialog], as the dialog does when it is dismissed */
    private fun CardTemplateEditor.insertField(field: String) {
        val fragment = currentFragment!!
        fragment.parentFragmentManager.setFragmentResult(
            fragment.insertFieldRequestKey,
            Bundle().apply { putString(InsertFieldDialog.RESULT_INSERTED_FIELD, field) },
        )
        advanceRobolectricLooper()
    }

    @Test
    fun `the count is hidden until a query is typed`() =
        withTemplate("{{Front}}") {
            searchFor("")

            assertFalse(searchBar.countView.isVisible)
            assertFalse(searchBar.previousButton.isEnabled)
            assertFalse(searchBar.nextButton.isEnabled)
        }

    @Test
    fun `shows the position of the selected match`() =
        withTemplate("ab ab ab") {
            searchFor("ab")

            assertTrue(searchBar.countView.isVisible)
            assertEquals(matchCount(1, 3), searchBar.countView.text)
        }

    @Test
    fun `shows when nothing matches`() =
        withTemplate("{{Front}}") {
            searchFor("back")

            assertEquals(getResourceString(CommonString.card_template_editor_search_no_results), searchBar.countView.text)
            assertFalse(searchBar.previousButton.isEnabled)
            assertFalse(searchBar.nextButton.isEnabled)
        }

    @Test
    fun `next and previous select the other matches`() =
        withTemplate("ab ab ab") {
            searchFor("ab")

            searchBar.nextButton.performClick()
            assertEquals(3..4, editText.selectedRange)
            assertEquals(listOf(3..4), editText.highlightedRanges)
            assertEquals(matchCount(2, 3), searchBar.countView.text)

            searchBar.previousButton.performClick()
            assertEquals(0..1, editText.selectedRange)
            assertEquals(matchCount(1, 3), searchBar.countView.text)
        }

    @Test
    fun `previous is disabled on the first match and next on the last`() =
        withTemplate("ab ab") {
            searchFor("ab")
            assertFalse(searchBar.previousButton.isEnabled, "previous on the first match")
            assertTrue(searchBar.nextButton.isEnabled, "next on the first match")

            searchBar.nextButton.performClick()
            assertTrue(searchBar.previousButton.isEnabled, "previous on the last match")
            assertFalse(searchBar.nextButton.isEnabled, "next on the last match")
        }

    @Test
    fun `the keyboard's search key selects the next match`() =
        withTemplate("ab ab") {
            searchFor("ab")

            searchBar.queryField.onEditorAction(EditorInfo.IME_ACTION_SEARCH)

            assertEquals(3..4, editText.selectedRange)
        }

    @Test
    fun `reopening the search hides the previous count`() =
        withTemplate("ab ab") {
            searchFor("ab")
            searchItem.collapseActionView()
            advanceRobolectricLooper()

            searchItem.expandActionView()
            advanceRobolectricLooper()

            assertFalse(searchBar.countView.isVisible)
            assertFalse(searchBar.nextButton.isEnabled)
        }

    @Test
    fun `the app bar icons are hidden while searching`() =
        withTemplate("{{Front}}") {
            val icons = listOf(R.id.action_confirm, R.id.action_preview, R.id.action_card_browser_appearance)
            searchFor("front")
            for (id in icons) assertFalse(toolbarItem(id).isVisible, "${toolbarItem(id).title} hidden")

            searchItem.collapseActionView()
            advanceRobolectricLooper()
            for (id in icons) assertTrue(toolbarItem(id).isVisible, "${toolbarItem(id).title} restored")
        }

    private fun matchCount(
        position: Int,
        count: Int,
    ) = targetContext.getString(CommonString.card_template_editor_search_match_count, position, count)

    /** Opens the editor for the Basic note type, with [front] as its front template */
    private fun withTemplate(
        front: String,
        block: CardTemplateEditor.() -> Unit,
    ) = withCardTemplateEditor {
        advanceRobolectricLooper()
        editText.setText(front)
        editText.setSelection(0)
        advanceRobolectricLooper()
        block()
    }

    private fun CardTemplateEditor.searchFor(query: String) {
        if (!searchItem.isActionViewExpanded) {
            searchItem.expandActionView()
            advanceRobolectricLooper()
        }
        searchBar.queryField.setText(query)
        advanceRobolectricLooper()
    }
}

private fun CardTemplateEditor.toolbarItem(id: Int): MenuItem = findViewById<Toolbar>(R.id.toolbar).menu.findItem(id)

val CardTemplateEditor.searchItem: MenuItem
    get() = toolbarItem(R.id.action_search)

val CardTemplateEditor.searchBar: TemplateSearchBar
    get() = searchItem.actionView as TemplateSearchBar

private val CardTemplateEditor.editText: EditText
    get() = currentFragment!!.binding.editText

private val EditText.selectedRange: IntRange
    get() = selectionStart until selectionEnd

private val EditText.highlightedRanges: List<IntRange>
    get() {
        val text = text!!
        return text
            .getSpans(0, text.length, BackgroundColorSpan::class.java)
            .map { text.getSpanStart(it) until text.getSpanEnd(it) }
    }
