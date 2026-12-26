// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.ui.windows.reviewer

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(AndroidJUnit4::class)
class RestoredChangedCardTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    fun `restoring with a different queued card shows its question`() =
        runTest {
            val previous = addBasicNote("Previous", "Answer").firstCard()
            val next = addBasicNote("Next", "Answer").firstCard()
            col.sched.suspendCards(listOf(previous.id))
            val state = SavedStateHandle(mapOf("showingAnswer" to true, "shown_card_id" to previous.id))
            val store = ViewModelStore()
            try {
                val model = ReviewerViewModel(state).also { store.put("reviewer", it) }
                model.onPageFinished(true)
                advanceUntilIdle()
                assertEquals(next.id, model.getCardId())
                assertFalse(model.showingAnswer.value, "a new card must start on its question")
            } finally {
                store.clear()
            }
        }
}
