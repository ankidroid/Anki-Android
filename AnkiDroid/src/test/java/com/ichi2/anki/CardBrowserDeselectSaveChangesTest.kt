// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.DialogInterface
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.testutils.withSplitPaneUi
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog

@RunWith(AndroidJUnit4::class)
class CardBrowserDeselectSaveChangesTest : RobolectricTest() {
    @Test
    fun `cancel after a deselect keeps the edited row highlighted`() =
        withSplitPaneUi {
            val browser = openSplitBrowser("First", "Second").get()
            browser.longClickRowAtPosition(0)
            advanceRobolectricLooper()
            browser.tapRow(1)
            advanceRobolectricLooper()
            // deselecting loads the remaining selection in the pane
            browser.tapRow(0)
            advanceRobolectricLooper()
            val selectedFront = col.getCard(browser.viewModel.cards[1].cardOrNoteId).note(col).fields[0]
            assertThat("precondition: pane shows the selected row", browser.paneFront(), equalTo(selectedFront))
            browser.editPaneNote()
            browser.tapRow(0)
            advanceRobolectricLooper()
            browser.tapRow(1)
            advanceRobolectricLooperUntil { ShadowDialog.getLatestDialog()?.isShowing == true }

            cancelSaveChanges()

            assertThat("the highlighted row matches the editor", browser.highlightedFront(), equalTo(browser.paneFront()))
        }

    private fun openSplitBrowser(vararg fronts: String): ActivityController<CardBrowser> {
        setCardBrowserFragmented(true)
        fronts.forEach { addBasicNote(it, "Note") }
        ensureCollectionLoadIsSynchronous()
        val controller = startActivityControllerNormallyOpenCollectionWithIntent(CardBrowser::class.java, Intent())
        controller.get().viewModel.setQuery("deck:Default", forceRefresh = true)
        controller.get().waitForSearchResults()
        advanceRobolectricLooper()
        return controller
    }

    /** Taps a row and waits for the tap to be handled */
    private fun CardBrowser.tapRow(pos: Int) {
        val job = clickRowAtPosition(pos)
        advanceRobolectricLooperUntil { job.isCompleted }
    }

    private fun CardBrowser.editPaneNote() = requireNotNull(fragment).editFieldAt(1)!!.setText("edited")

    private fun cancelSaveChanges() {
        advanceRobolectricLooper()
        while (true) {
            val dialog = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing } ?: break
            (dialog as AlertDialog).getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            advanceRobolectricLooper()
        }
    }

    /** The first field of the note in the highlighted row */
    private fun CardBrowser.highlightedFront(): String? = viewModel.paneRow?.let { col.getCard(it.cardOrNoteId).note(col).fields[0] }

    /** The first field of the note the pane displays */
    private fun CardBrowser.paneFront(): String =
        requireNotNull(fragment)
            .editFieldAt(0)!!
            .text
            .toString()
}
