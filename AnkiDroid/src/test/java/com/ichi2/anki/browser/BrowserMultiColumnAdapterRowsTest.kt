// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.browser

import android.graphics.Paint
import android.view.ContextThemeWrapper
import android.view.View.MeasureSpec
import android.widget.CheckBox
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.Test
import org.junit.runner.RunWith
import com.ichi2.anki.common.android.R as CommonR

@RunWith(AndroidJUnit4::class)
class BrowserMultiColumnAdapterRowsTest : RobolectricTest() {
    private val browserContext by lazy { ContextThemeWrapper(targetContext, CommonR.style.Theme_AnkiDroid) }

    @Test
    fun `scroll during search refresh does not crash - Issue 17759`() =
        runCardBrowserViewModelTest(notes = 20) {
            val adapter = createAdapterWithSearchResults()
            val recyclerView = adapter.createLaidOutRecyclerView()

            cards.reset()
            recyclerView.scrollBy(0, 200)
        }

    @Test
    fun `clearing search results does not change adapter rows before notification - Issue 17759`() =
        runCardBrowserViewModelTest(notes = 2) {
            val adapter = createAdapterWithSearchResults()
            val originalRows = cards.toList()
            assertThat(originalRows.size, equalTo(2))

            // A search clears the ViewModel before the fragment collects its update flow.
            // RecyclerView can lay out the previous results during that interval.
            cards.reset()

            assertThat(adapter.itemCount, equalTo(originalRows.size))
            val holder = adapter.onCreateViewHolder(FrameLayout(browserContext), 0)
            adapter.onBindViewHolder(holder, 1)
            assertThat(holder.id, equalTo(originalRows[1]))

            val notifiedCounts = adapter.recordNotifiedItemCounts()
            adapter.refreshRows()
            assertThat(adapter.itemCount, equalTo(0))
            assertThat(notifiedCounts, equalTo(listOf(0)))

            cards.replaceWith(cardsOrNotes, originalRows.reversed())
            assertThat(adapter.itemCount, equalTo(0))
            adapter.refreshRows()
            assertThat(notifiedCounts, equalTo(listOf(0, 2)))
            adapter.onBindViewHolder(holder, 0)
            assertThat(holder.id, equalTo(originalRows[1]))
        }

    @Test
    fun `deleted note row displays error text instead of empty columns - Issue 23786`() =
        runCardBrowserViewModelTest(notes = 1) {
            val adapter = createAdapterWithSearchResults()
            val rowId = cards.single()
            selectRowAtPosition(0)

            val noteId = col.getCard(rowId.cardOrNoteId).nid
            col.removeNotes(noteIds = listOf(noteId))

            val holder = adapter.onCreateViewHolder(FrameLayout(browserContext), 0)
            adapter.onBindViewHolder(holder, 0)

            assertThat("deleted row keeps its adapter position", adapter.itemCount, equalTo(1))
            assertThat(holder.id, equalTo(rowId))
            assertThat("error row creates column views", holder.columnViews, not(empty()))
            holder.columnViews.forEach { column ->
                assertThat(column.isVisible, equalTo(true))
                assertThat(column.text.toString(), equalTo("(deleted)"))
                assertThat(
                    "deleted row text has strikethrough",
                    column.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG,
                    equalTo(Paint.STRIKE_THRU_TEXT_FLAG),
                )
            }
            val checkBox = holder.itemView.findViewById<CheckBox>(R.id.row_selected_check_box)
            assertThat("deleted row is not selected", checkBox.isChecked, equalTo(false))
        }

    @Test
    fun `recycled ViewHolder renders deleted row and clears deleted state on reuse - Issue 23786`() =
        runCardBrowserViewModelTest(notes = 2) {
            val adapter = createAdapterWithSearchResults()
            val deletedRowId = cards[0]
            val validRowId = cards[1]
            selectRowAtPosition(0)

            val holder = adapter.onCreateViewHolder(FrameLayout(browserContext), 0)
            adapter.onBindViewHolder(holder, 0)
            val checkBox = holder.itemView.findViewById<CheckBox>(R.id.row_selected_check_box)
            assertThat(checkBox.isChecked, equalTo(true))

            val deletedNoteId = col.getCard(deletedRowId.cardOrNoteId).nid
            col.removeNotes(noteIds = listOf(deletedNoteId))

            adapter.onBindViewHolder(holder, 0)
            assertThat(holder.id, equalTo(deletedRowId))
            assertThat(holder.columnViews, not(empty()))
            holder.columnViews.forEach { column ->
                assertThat(column.text.toString(), equalTo("(deleted)"))
                assertThat(
                    column.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG,
                    equalTo(Paint.STRIKE_THRU_TEXT_FLAG),
                )
            }
            assertThat(checkBox.isChecked, equalTo(false))

            adapter.onBindViewHolder(holder, 1)
            assertThat(holder.id, equalTo(validRowId))
            holder.columnViews.forEach { column ->
                assertThat(column.text.toString(), not(equalTo("(deleted)")))
                assertThat(column.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG, equalTo(0))
            }
        }

    private suspend fun CardBrowserViewModel.createAdapterWithSearchResults(): BrowserMultiColumnAdapter {
        launchSearchForCards()
        searchJob?.join()
        return BrowserMultiColumnAdapter(browserContext, this, onLongPress = {}, onTap = {})
    }

    private fun BrowserMultiColumnAdapter.createLaidOutRecyclerView(): RecyclerView =
        RecyclerView(browserContext).apply {
            layoutManager = LinearLayoutManager(browserContext)
            adapter = this@createLaidOutRecyclerView
            measure(
                MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(200, MeasureSpec.EXACTLY),
            )
            layout(0, 0, 1080, 200)
        }

    private fun BrowserMultiColumnAdapter.recordNotifiedItemCounts(): List<Int> {
        val counts = mutableListOf<Int>()
        registerAdapterDataObserver(
            object : RecyclerView.AdapterDataObserver() {
                override fun onChanged() {
                    counts.add(itemCount)
                }
            },
        )
        return counts
    }
}
