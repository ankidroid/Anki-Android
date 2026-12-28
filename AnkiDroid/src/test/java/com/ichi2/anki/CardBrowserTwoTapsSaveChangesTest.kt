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
class CardBrowserTwoTapsSaveChangesTest : RobolectricTest() {
    @Test
    fun `cancel after two quick taps keeps the edited row highlighted`() =
        withSplitPaneUi {
            val browser = openSplitBrowser("First", "Second", "Third").get()
            val editedFront = browser.paneFront()
            browser.editPaneNote()
            val others =
                browser.viewModel.cards.indices
                    .filter { browser.viewModel.cards[it] != browser.viewModel.paneRow }
            browser.tapRow(others[0])
            browser.tapRow(others[1])
            advanceRobolectricLooperUntil { ShadowDialog.getLatestDialog()?.isShowing == true }

            cancelSaveChanges()

            assertThat("the pane kept the edited note", browser.paneFront(), equalTo(editedFront))
            assertThat("the highlighted row matches the editor", browser.highlightedFront(), equalTo(editedFront))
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

    /** Taps a row and waits for the tap to be handled, without running the main looper */
    private fun CardBrowser.tapRow(pos: Int) {
        val job = clickRowAtPosition(pos)
        while (!job.isCompleted) Thread.sleep(1)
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
