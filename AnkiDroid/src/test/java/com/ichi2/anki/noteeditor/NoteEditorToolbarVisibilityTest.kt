// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.noteeditor

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.NoteEditorDestination
import com.ichi2.anki.common.destinations.toIntent
import com.ichi2.testutils.withQualifier
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Related to #23950
@RunWith(AndroidJUnit4::class)
class NoteEditorToolbarVisibilityTest : RobolectricTest() {
    companion object {
        private const val PHONE_LANDSCAPE = "sw411dp-w891dp-h411dp-land"
        private const val TABLET_PORTRAIT = "sw800dp-w800dp-h1280dp-port"
        private const val TABLET_LANDSCAPE = "sw800dp-w1280dp-h800dp-land"

        /**
         * On the widest screen (1280dp) the first row holds 27 buttons (8 of them are the default ones).
         * So 20+ custom buttons start a second row.
         */
        private const val CUSTOM_BUTTON_COUNT = 23
    }

    @Test
    fun `no button is cut off when scrolling in split view`() = checkNoButtonIsCutOff(scroll = true)

    @Test
    fun `no button is cut off when stacked in split view`() = checkNoButtonIsCutOff(scroll = false)

    @Test
    fun `a short row is centered`() =
        withQualifier(TABLET_PORTRAIT) {
            val toolbar = createToolbar(scroll = true)
            val row = toolbar.getBoundsInScrollView(toolbar.rows.single())

            val leftGap = row.left
            val rightGap = toolbar.scrollView.width - row.right
            assertTrue(leftGap > 0, "the row should not fill the toolbar")
            assertEquals(leftGap.toFloat(), rightGap.toFloat(), 1f)
        }

    @Test
    fun `stacked rows start at the same position`() =
        withQualifier(PHONE_LANDSCAPE) {
            val toolbar = createToolbar(scroll = false)
            for (number in 1..CUSTOM_BUTTON_COUNT) {
                toolbar.addCustomButton("custom $number")
            }

            val rowStarts = toolbar.rows.map { toolbar.getBoundsInScrollView(it.children.first()).left }
            assertTrue(rowStarts.size > 1, "the buttons should wrap")
            assertEquals(1, rowStarts.distinct().size, "row starts: $rowStarts")
        }

    private fun checkNoButtonIsCutOff(scroll: Boolean) {
        for (screen in listOf(TABLET_PORTRAIT, TABLET_LANDSCAPE)) {
            withQualifier(screen) {
                val toolbar = createToolbar(scroll)

                // #23950 only appears with some button counts, so check each one
                for (number in 1..CUSTOM_BUTTON_COUNT) {
                    toolbar.addCustomButton("custom $number")

                    val buttons = toolbar.rows.flatMap { it.children }
                    val cutOffButtons = // Can't scroll to a negative position, so can't be reached
                        buttons.filter {
                            toolbar.getBoundsInScrollView(it).left < 0
                        }
                    assertEquals(
                        emptyList(),
                        cutOffButtons.map { it.contentDescription },
                        "cut off with $number custom buttons on $screen",
                    )
                }
            }
        }
    }

    private fun createToolbar(scroll: Boolean): Toolbar {
        editPreferences { putBoolean("noteEditorScrollToolbar", scroll) }
        val intent = NoteEditorDestination.AddNote().toIntent()
        val editor = startRegularActivity<NoteEditorActivity>(intent).getNoteEditorFragment()
        advanceRobolectricLooper()
        return editor.binding.editorToolbar
    }

    private fun Toolbar.addCustomButton(name: String) {
        val noIcon: Drawable? = null
        insertItem(0, noIcon) { }.contentDescription = name
        advanceRobolectricLooper()
    }

    private val Toolbar.rows: List<ViewGroup>
        get() {
            val layout = findViewById<ViewGroup>(R.id.toolbar_layout)
            return layout.children.filterIsInstance<ViewGroup>().toList()
        }

    private fun Toolbar.getBoundsInScrollView(view: View) =
        Rect().also {
            view.getDrawingRect(it)
            scrollView.offsetDescendantRectToMyCoords(view, it)
        }
}
