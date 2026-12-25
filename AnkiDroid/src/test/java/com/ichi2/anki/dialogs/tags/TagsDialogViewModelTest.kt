// SPDX-License-Identifier: GPL-3.0-or-later
// SPDX-FileCopyrightText: Copyright (c) 2025 Divyansh Kushwaha <thedroiddiv@gmail.com>

package com.ichi2.anki.dialogs.tags

import android.annotation.SuppressLint
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.libanki.CardType
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.QueueType
import com.ichi2.anki.libanki.testutils.ext.newNote
import com.ichi2.testutils.JvmTest
import com.ichi2.testutils.withCollectionAccessOn
import io.mockk.every
import io.mockk.spyk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.properties.Delegates

@OptIn(ExperimentalCoroutinesApi::class)
class TagsDialogViewModelTest : JvmTest() {
    private var note1 by Delegates.notNull<NoteId>()
    private var note2 by Delegates.notNull<NoteId>()

    private val testDispatcher = StandardTestDispatcher()

    /**
     * Initialize the collections with three notes with each having some tags
     * ```
     * note1    a,b,c
     * note2    b,d
     * note3    e,f
     * ```
     */
    @Before
    fun setupNotes() {
        setupTestDispatcher(testDispatcher)

        val n1 = col.newNote()
        col.addNote(n1, 0)
        col.tags.bulkAdd(listOf(n1.id), "a b c")
        note1 = n1.id

        val n2 = col.newNote()
        col.addNote(n2, 0)
        col.tags.bulkAdd(listOf(n2.id), "b d")
        note2 = n2.id

        val n3 = col.newNote()
        col.addNote(n3, 0)
        col.tags.bulkAdd(listOf(n3.id), "e f")
    }

    @Test
    fun `restored custom study picker only offers the supplied notes tags unchecked`() =
        runTest(testDispatcher) {
            val tags = TagsDialogViewModel(noteIds = listOf(note1), isCustomStudying = true).tags.await()

            assertEquals(listOf("a", "b", "c"), tags.copyOfAllTagList().sorted())
            assertTrue(tags.copyOfCheckedTagList().isEmpty())
        }

    @Test
    fun `single note produces correct checked, indeterminate and all sets`() =
        runTest(testDispatcher) {
            val vm =
                TagsDialogViewModel(
                    noteIds = listOf(note1),
                    checkedTags = listOf("a"),
                    isCustomStudying = false,
                )
            val tags = vm.tags.await()
            // only one note, tags can either be checked or unchecked only
            // all : {a,b,c,d,e,f}
            // indeterminate: { }
            // checked: {a,b,c}
            assertEquals(listOf("a", "b", "c"), tags.copyOfCheckedTagList().sorted())
            assertTrue(tags.copyOfIndeterminateTagList().isEmpty())
            assertEquals(listOf("a", "b", "c", "d", "e", "f"), tags.copyOfAllTagList().sorted())
        }

    @SuppressLint("CheckResult")
    @Test
    fun `a sparse tagged deck does not load the fields of untagged notes`() =
        runTest(testDispatcher) {
            val untagged = col.newNote()
            col.addNote(untagged, 0)
            val original = col
            val tracked = io.mockk.spyk(original)
            com.ichi2.anki.CollectionManager
                .setColForTests(tracked)
            try {
                val tags =
                    TagsDialogViewModel(
                        noteIds = original.findNotes("-tag:none"),
                        isCustomStudying = true,
                        filterQuery = "is:new",
                    ).tags.await()

                assertTrue(tags.copyOfAllTagList().contains("a"))
                io.mockk.verify(exactly = 0) { tracked.getNote(untagged.id) }
            } finally {
                com.ichi2.anki.CollectionManager
                    .setColForTests(original)
            }
        }

    @Test
    fun `cancelling custom study tag loading stops further note reads`() =
        runTest(testDispatcher) {
            val original = col
            val noteIds = original.findNotes("is:new -tag:none")
            assertTrue(noteIds.size > 1)
            val tracked = spyk(original)
            val firstRead = CompletableDeferred<Unit>()
            val releaseRead = CountDownLatch(1)
            val reads = AtomicInteger()
            every { tracked.getNote(any()) } answers {
                if (reads.incrementAndGet() == 1) {
                    firstRead.complete(Unit)
                    check(releaseRead.await(10, TimeUnit.SECONDS))
                }
                callOriginal()
            }
            CollectionManager.setColForTests(tracked)
            try {
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
                    withCollectionAccessOn(worker) {
                        val picker =
                            TagsDialogViewModel(
                                noteIds = noteIds,
                                isCustomStudying = true,
                                filterQuery = "is:new",
                            )
                        try {
                            firstRead.await()
                            picker.tags.cancel()
                        } finally {
                            releaseRead.countDown()
                            picker.tags.join()
                        }
                        assertEquals(
                            "The remaining tagged notes must be skipped",
                            1,
                            reads.get(),
                        )
                    }
                }
            } finally {
                CollectionManager.setColForTests(original)
            }
        }

    @Test
    fun `multiple notes create indeterminate tags correctly`() =
        runTest(testDispatcher) {
            // note 1           a, b, c
            // note 2              b, d
            val vm =
                TagsDialogViewModel(
                    noteIds = listOf(note1, note2),
                    checkedTags = emptyList(),
                    isCustomStudying = false,
                )

            val tags = vm.tags.await()
            val checked = tags.copyOfCheckedTagList()
            val ind = tags.copyOfIndeterminateTagList()

            // All tags in the collection: {a,b,c,d,e,f}
            // Assuming indeterminate logic in [TagsList] is correct
            // a    [-] - indeterminate
            // b    [x] - checked
            // c    [-] - indeterminate
            // d    [-] - indeterminate
            // e    [ ] - unchecked
            // f    [ ] - unchecked
            assertEquals(listOf("b"), checked.sorted())
            assertEquals(listOf("a", "c", "d"), ind.sorted())
            assertFalse(tags.isChecked("e"))
            assertFalse(tags.isChecked("f"))
        }

    @Test
    fun `extra checkedTags is absolute checked and not indeterminate`() =
        runTest(testDispatcher) {
            val vm =
                TagsDialogViewModel(
                    noteIds = listOf(note1),
                    checkedTags = listOf("d", "x"),
                    isCustomStudying = false,
                )

            // note1.tags       {a,b}
            // extraCheckedTags {d, x}
            // allTags          {a,b,c,d,e}
            // implies inside dialog
            // checkedTags      {a, b, d, x}
            // uncheckedTags    { c, e }
            // indeterminate    { }
            val tags = vm.tags.await()
            assertTrue(tags.isChecked("d"))
            assertFalse(tags.isIndeterminate("d"))
            assertTrue(tags.isChecked("x"))
            assertFalse(tags.isIndeterminate("d"))
            assertTrue(tags.copyOfAllTagList().contains("x"))
        }

    @Test
    fun `custom study mode pre-checks previously selected tags`() =
        runTest(testDispatcher) {
            val vm =
                TagsDialogViewModel(
                    noteIds = listOf(note1, note2),
                    checkedTags = listOf("a"),
                    isCustomStudying = true,
                    filterQuery = "nid:$note1,$note2",
                )
            val tags = vm.tags.await()
            // tags from both notes = {a,b,c,d}
            val all = tags.copyOfAllTagList().sorted()
            assertEquals(listOf("a", "b", "c", "d"), all)
            // "a" was previously selected, so it should be pre-checked on re-open
            assertEquals(listOf("a"), tags.copyOfCheckedTagList())
            // custom study: indeterminate = empty
            assertTrue(tags.copyOfIndeterminateTagList().isEmpty())
            // all tags are still present in the list
            assertTrue(tags.copyOfAllTagList().isNotEmpty())
        }

    @Test
    fun `reopening custom study picker preserves a selected parent tag`() =
        runTest(testDispatcher) {
            val note = col.newNote()
            col.addNote(note, 0)
            col.tags.bulkAdd(listOf(note.id), "Parent::Child")

            val original = TagsDialogViewModel(isCustomStudying = true, filterQuery = "is:new").tags.await()
            // The picker offers this ancestor even though no note has the literal tag "Parent".
            assertTrue(original.check("Parent"))
            assertEquals(listOf("Parent"), original.copyOfCheckedTagList())

            val reopened =
                TagsDialogViewModel(
                    checkedTags = original.copyOfCheckedTagList(),
                    isCustomStudying = true,
                    filterQuery = "is:new",
                ).tags.await()

            assertEquals(listOf("Parent"), reopened.copyOfCheckedTagList())
        }

    @Test
    fun `selected ancestor remains checked when another state adds a differently cased literal tag`() =
        runTest(testDispatcher) {
            val newNote = col.newNote()
            col.addNote(newNote, 0)
            col.tags.bulkAdd(listOf(newNote.id), "Parent::Child")

            val reviewNote = col.newNote()
            col.addNote(reviewNote, 0)
            col.tags.bulkAdd(listOf(reviewNote.id), "parent")
            reviewNote.firstCard().update {
                type = CardType.Rev
                queue = QueueType.Rev
                due = col.sched.today
            }

            val original = TagsDialogViewModel(isCustomStudying = true, filterQuery = "is:new").tags.await()
            assertTrue(original.check("Parent"))
            assertEquals(listOf("Parent"), original.copyOfCheckedTagList())

            val reopened =
                TagsDialogViewModel(
                    checkedTags = original.copyOfCheckedTagList(),
                    isCustomStudying = true,
                    filterQuery = "",
                ).tags.await()

            assertEquals(listOf("Parent"), reopened.copyOfCheckedTagList())
        }

    @Test
    fun `a scope excludes tags of notes outside it`() =
        runTest(testDispatcher) {
            val scopeSearch = "tag:b"
            val tagsInScope = listOf("a", "b", "c", "d")
            val tags =
                TagsDialogViewModel(
                    scopeSearch = scopeSearch,
                ).tags.await()
            assertEquals(tagsInScope, tags.copyOfAllTagList().sorted())
        }

    @Test
    fun `a checked tag outside the scope is still listed`() =
        runTest(testDispatcher) {
            val scopeSearch = "tag:a"
            val tagOutsideScope = "d"
            val tags =
                TagsDialogViewModel(
                    checkedTags = listOf(tagOutsideScope),
                    scopeSearch = scopeSearch,
                ).tags.await()
            assertTrue(tags.copyOfAllTagList().contains(tagOutsideScope))
            assertTrue(tags.isChecked(tagOutsideScope))
        }
}
