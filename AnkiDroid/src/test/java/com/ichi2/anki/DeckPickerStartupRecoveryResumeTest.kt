// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.DialogInterface
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.backend.backendError
import com.ichi2.anki.InitialActivity.StartupFailure.DBError
import com.ichi2.anki.dialogs.DatabaseErrorDialog
import com.ichi2.anki.dialogs.utils.title
import com.ichi2.anki.utils.ext.DIALOG_FRAGMENT_TAG
import net.ankiweb.rsdroid.BackendException.BackendDbException.BackendDbCorruptException
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
class DeckPickerStartupRecoveryResumeTest : RobolectricTest() {
    @Test
    fun `returning during startup recovery keeps the options open`() {
        setIntroductionSlidesShown(true)
        CollectionManager.closeCollectionBlocking()
        val error = BackendDbCorruptException(backendError { message = "database disk image is malformed" })
        withStartupFailure(DBError(error)) {
            val controller = startActivityControllerNormallyOpenCollectionWithIntent(DeckPicker::class.java, Intent())
            val picker = controller.get()
            val failureTitle = picker.getString(CommonString.open_collection_failed_title)
            val optionsTitle = picker.getString(CommonString.error_handling_title)
            advanceRobolectricLooperUntil { picker.recoveryDialog?.title == failureTitle }
            assertNotNull(picker.recoveryDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            advanceRobolectricLooperUntil { picker.recoveryDialog?.title == optionsTitle }

            controller.leaveAndReturn()

            assertEquals(optionsTitle, picker.recoveryDialog?.title)
        }
    }

    private val DeckPicker.recoveryDialog: AlertDialog?
        get() = (supportFragmentManager.findFragmentByTag(DIALOG_FRAGMENT_TAG) as? DatabaseErrorDialog)?.dialog as? AlertDialog
}
