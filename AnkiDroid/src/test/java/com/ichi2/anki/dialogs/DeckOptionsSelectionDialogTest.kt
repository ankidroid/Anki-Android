// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.dialogs

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.DeckOptionsEntry
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals
import com.ichi2.anki.common.android.R as CommonR

@RunWith(AndroidJUnit4::class)
class DeckOptionsSelectionDialogTest : RobolectricTest() {
    @Test
    fun `null deck name is displayed as null`() {
        Robolectric.buildActivity(FragmentActivity::class.java).use { controller ->
            controller.get().setTheme(CommonR.style.Theme_AnkiDroid)
            val activity = controller.setup().get()

            val options =
                listOf(
                    DeckOptionsEntry(
                        deckId = 1L,
                        name = "Biology",
                        isFiltered = false,
                    ),
                    DeckOptionsEntry(
                        deckId = 2L,
                        name = null,
                        isFiltered = false,
                    ),
                )

            activity.showDeckOptionsSelectionDialog(options) {}

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog

            try {
                val list =
                    dialog.findViewById<android.widget.ListView>(
                        R.id.deck_options_list,
                    )!!
                val adapter = list.adapter

                assertEquals(2, adapter.count)
                assertEquals("Biology", adapter.getItem(0))
                assertEquals("null", adapter.getItem(1))
            } finally {
                dialog.dismiss()
            }
        }
    }
}
