// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.dialogs.DeckPickerConfirmDeleteDeckDialog
import com.ichi2.anki.dialogs.DeckPickerContextMenu.DeckPickerContextMenuOption.SCHEDULE_REMINDERS
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.reviewreminders.ScheduleRemindersFragment
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.widgets.DeckAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "xlarge")
class DeckPickerBusyTapShortcutTest : RobolectricTest() {
    @Test
    fun `Shift Delete asks after a deck tap waits on a busy collection`() {
        val tapped = addDeck("Tapped deck")
        addNoteToDeck(tapped)
        val shown = addDeck("Shown deck", setAsSelected = true)
        addNoteToDeck(shown)
        Prefs.newReviewRemindersEnabled = true
        val release = CountDownLatch(1)
        val previousDispatcher = CollectionManager.setTestDispatcher(Dispatchers.IO.limitedParallelism(1), useReentrantLock = false)
        try {
            withDeckPicker(deckCount = 0) { picker ->
                advanceRobolectricLooperUntil {
                    picker.fragment?.shownDeckId == shown && picker.viewModel.loadDeckCounts?.isCompleted == true
                }
                throwOnShowError = false

                fun reminders() = picker.supportFragmentManager.findFragmentById(R.id.studyoptions_fragment) as? ScheduleRemindersFragment
                picker.selectContextMenuOptionAndAwait(SCHEDULE_REMINDERS, shown) {
                    reminders()?.view != null && reminders()?.binding?.nonCollapsibleToolbar?.subtitle == "Shown deck"
                }
                val row = picker.deckRow(tapped)

                val parked = CountDownLatch(1)
                CoroutineScope(Dispatchers.Default).launch {
                    CollectionManager.withCol {
                        parked.countDown()
                        release.await(30, TimeUnit.SECONDS)
                    }
                }
                assertTrue(parked.await(10, TimeUnit.SECONDS))
                row.performClick()
                advanceRobolectricLooper()
                assertTrue(reminders()?.binding?.nonCollapsibleToolbar?.subtitle == "Shown deck")

                picker.onKeyUp(
                    KeyEvent.KEYCODE_DEL,
                    KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0, KeyEvent.META_SHIFT_ON),
                )
                advanceRobolectricLooper()
                release.countDown()

                fun confirmation() =
                    picker.supportFragmentManager.fragments
                        .filterIsInstance<DeckPickerConfirmDeleteDeckDialog>()
                        .firstOrNull { it.dialog?.isShowing == true }
                advanceRobolectricLooperUntil { confirmation() != null || col.decks.getLegacy(tapped) == null }
                assertNotNull(col.decks.getLegacy(tapped), "Shift Delete deleted the tapped deck while the pane named another")
            }
        } finally {
            release.countDown()
            CollectionManager.setTestDispatcher(previousDispatcher)
        }
    }

    private fun DeckPicker.deckRow(deckId: DeckId): android.view.View {
        val decks = deckPickerBinding.decks
        val position = { deckAdapter.currentList.indexOfFirst { it.did == deckId } }
        advanceRobolectricLooperUntil { position() >= 0 && decks.findViewHolderForAdapterPosition(position()) != null }
        return (decks.findViewHolderForAdapterPosition(position()) as DeckAdapter.ViewHolder).binding.deckLayout
    }
}
