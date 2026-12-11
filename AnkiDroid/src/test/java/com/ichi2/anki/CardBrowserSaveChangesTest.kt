// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.DialogInterface
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.browser.CardOrNoteId
import com.ichi2.testutils.withSplitPaneUi
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog

/**
 * The split browser asks to save the pane's changes before loading a tapped row.
 * The highlighted row must match the pane if the tapped row is not loaded.
 */
@RunWith(AndroidJUnit4::class)
class CardBrowserSaveChangesTest : RobolectricTest() {
    @Test
    fun `recreating with save changes open keeps the edited row highlighted`() =
        withSplitPaneUi {
            val (controller, editedRow) = tapAnotherRowWithUnsavedChanges()

            controller.recreate()
            advanceRobolectricLooper()

            assertThat("the highlighted row matches the editor", controller.get().viewModel.paneRow, equalTo(editedRow))
        }

    @Test
    fun `cancelling save changes keeps the edited row highlighted`() =
        withSplitPaneUi {
            val (controller, editedRow) = tapAnotherRowWithUnsavedChanges()

            saveChangesDialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            advanceRobolectricLooper()

            assertThat("the highlighted row matches the editor", controller.get().viewModel.paneRow, equalTo(editedRow))
        }

    @Test
    fun `dismissing save changes keeps the edited row highlighted`() =
        withSplitPaneUi {
            val (controller, editedRow) = tapAnotherRowWithUnsavedChanges()

            saveChangesDialog.cancel()
            advanceRobolectricLooper()

            assertThat("the highlighted row matches the editor", controller.get().viewModel.paneRow, equalTo(editedRow))
        }

    @Test
    fun `discarding changes highlights the tapped row`() =
        withSplitPaneUi {
            val (controller, editedRow) = tapAnotherRowWithUnsavedChanges()
            val tappedRow = controller.get().viewModel.paneRow

            saveChangesDialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            advanceRobolectricLooper()
            controller.recreate()
            advanceRobolectricLooper()

            assertThat("the tapped row is highlighted", controller.get().viewModel.paneRow, equalTo(tappedRow))
            assertThat(tappedRow, not(equalTo(editedRow)))
        }

    private val saveChangesDialog: AlertDialog
        get() = ShadowDialog.getLatestDialog() as AlertDialog

    /**
     * Edits the pane's note, then taps another row, which shows the 'save changes' dialog.
     *
     * @return the controller, and the row whose note has unsaved changes
     */
    private fun tapAnotherRowWithUnsavedChanges(): Pair<ActivityController<CardBrowser>, CardOrNoteId> {
        setCardBrowserFragmented(true)
        addBasicNote("First", "Note")
        addBasicNote("Second", "Note")
        ensureCollectionLoadIsSynchronous()
        val controller = startActivityControllerNormallyOpenCollectionWithIntent(CardBrowser::class.java, Intent())
        controller.get().viewModel.setQuery("deck:Default", forceRefresh = true)
        controller.get().waitForSearchResults()
        advanceRobolectricLooper()
        val editedRow = requireNotNull(controller.get().viewModel.paneRow)
        requireNotNull(controller.get().fragment).editFieldAt(1)!!.setText("edited")
        controller.get().clickRowAtPosition(
            controller
                .get()
                .viewModel.cards
                .indexOfFirst { it != editedRow },
        )
        advanceRobolectricLooperUntil { ShadowDialog.getLatestDialog()?.isShowing == true }
        return controller to editedRow
    }
}
