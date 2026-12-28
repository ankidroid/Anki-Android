// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.protobuf.ByteString
import com.ichi2.anki.dialogs.DeckPickerConfirmDeleteDeckDialog
import com.ichi2.anki.dialogs.DeckPickerContextMenu.DeckPickerContextMenuOption.SCHEDULE_REMINDERS
import com.ichi2.anki.reviewreminders.ScheduleRemindersFragment
import com.ichi2.anki.settings.Prefs
import com.ichi2.testutils.rules.BackendOverrideRule
import kotlinx.coroutines.Dispatchers
import net.ankiweb.rsdroid.Backend
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "xlarge")
class DeckPickerPendingRemindersShortcutTest : RobolectricTest() {
    @get:Rule
    val backendOverride = BackendOverrideRule()

    @Test
    fun `Shift Delete waits for confirmation while reminder deck name is loading`() {
        val blockDeckLookup = AtomicLong(0)
        val lookupStarted = CountDownLatch(1)
        val releaseLookup = CountDownLatch(1)
        backendOverride.replaceWith {
            object : Backend() {
                override fun getDeckLegacy(did: Long): ByteString {
                    if (blockDeckLookup.compareAndSet(did, 0L)) {
                        lookupStarted.countDown()
                        check(releaseLookup.await(30, TimeUnit.SECONDS))
                    }
                    return super.getDeckLegacy(did)
                }
            }
        }
        val target = addDeck("Selected deck", setAsSelected = true)
        addNoteToDeck(target)
        Prefs.newReviewRemindersEnabled = true
        val previousDispatcher = CollectionManager.setTestDispatcher(Dispatchers.IO.limitedParallelism(1), useReentrantLock = false)
        try {
            withDeckPicker(deckCount = 0) { picker ->
                advanceRobolectricLooperUntil {
                    picker.fragment?.shownDeckId == target && picker.viewModel.loadDeckCounts?.isCompleted == true
                }
                throwOnShowError = false
                blockDeckLookup.set(target)

                fun reminders() = picker.supportFragmentManager.findFragmentById(R.id.studyoptions_fragment) as? ScheduleRemindersFragment
                picker.selectContextMenuOptionAndAwait(SCHEDULE_REMINDERS, target) { reminders() != null }
                assertTrue(lookupStarted.await(10, TimeUnit.SECONDS))
                assertNull(assertNotNull(reminders()).binding.nonCollapsibleToolbar.subtitle)
                picker.onKeyUp(
                    KeyEvent.KEYCODE_DEL,
                    KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0, KeyEvent.META_SHIFT_ON),
                )
                releaseLookup.countDown()

                fun confirmation() =
                    picker.supportFragmentManager.fragments
                        .filterIsInstance<DeckPickerConfirmDeleteDeckDialog>()
                        .firstOrNull { it.dialog?.isShowing == true }
                advanceRobolectricLooperUntil { confirmation() != null || col.decks.getLegacy(target) == null }
                assertNotNull(col.decks.getLegacy(target), "Shift Delete deleted the deck when pressed while its name was loading")
                assertNotNull(confirmation())
            }
        } finally {
            releaseLookup.countDown()
            CollectionManager.setTestDispatcher(previousDispatcher)
        }
    }
}
