// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.noteeditor

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.NoteEditorDestination
import com.ichi2.anki.common.utils.ext.AddingDefaultsMode
import com.ichi2.anki.common.utils.ext.addingDefaultsMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.fakes.RoboMenuItem
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class NoteEditorSaveNoteTypeChangeTest : RobolectricTest() {
    @Test
    fun `changing note type while save waits for collection preserves typed note and does not add empty note`() {
        ensureCollectionLoadIsSynchronous()
        val basic = col.notetypes.byName("Basic")!!
        val reversed = col.notetypes.byName("Basic (and reversed card)")!!

        val activity =
            startActivityControllerNormallyOpenCollectionWithIntent(
                NoteEditorActivity::class.java,
                NoteEditorDestination.AddNote().toIntent(targetContext),
            ).get()
        val editor = activity.getNoteEditorFragment()
        var noteSaved = false
        editor.setDelegate(
            object : NoteEditorFragmentDelegate by activity {
                override fun onNoteSaved() {
                    noteSaved = true
                    activity.onNoteSaved()
                }
            },
        )
        editor.setField(0, "Typed Front")
        editor.setField(1, "Typed Back")
        advanceRobolectricLooper()

        withBlockedCollectionDispatcher { releaseGate ->
            editor.onMenuItemSelected(RoboMenuItem(R.id.action_save))
            editor.setCurrentlySelectedNoteType(reversed.id)
            advanceRobolectricLooper()
            releaseGate()
            advanceRobolectricLooperUntil { noteSaved }
        }

        assertEquals(1, col.noteCount(), "exactly one note should be persisted")
        val savedNote = col.getNote(col.findNotes("").single())
        assertEquals(basic.id, savedNote.noteTypeId, "saved note should keep the note type being saved")
        assertEquals(listOf("Typed Front", "Typed Back"), savedNote.fields, "saved note should keep typed fields, not an empty note")
        assertEquals(reversed.id, editor.editorNote?.noteTypeId, "editor should keep the newly selected note type")
        assertEquals("Typed Front", editor.getFieldForTest(0).text?.toString(), "editor should preserve typed field under new note type")
        assertEquals("Typed Back", editor.getFieldForTest(1).text?.toString(), "editor should preserve typed field under new note type")
    }

    @Test
    fun `changing note type with different default deck while save waits preserves original destination deck`() {
        ensureCollectionLoadIsSynchronous()
        val basic = col.notetypes.byName("Basic")!!
        val reversed = col.notetypes.byName("Basic (and reversed card)")!!
        val originalDeckId = addDeck("OriginalDeck")
        val otherDeckId = addDeck("OtherDeck")
        col.config.addingDefaultsMode = AddingDefaultsMode.DECIDE_BY_NOTE_TYPE
        val existingNote = col.newNote(reversed).apply { fields[0] = "Existing" }
        col.addNote(existingNote, otherDeckId)
        assertEquals(otherDeckId, col.defaultDeckForNoteType(reversed.id))
        col.notetypes.setCurrent(basic)

        val activity =
            startActivityControllerNormallyOpenCollectionWithIntent(
                NoteEditorActivity::class.java,
                NoteEditorDestination.AddNote(deckId = originalDeckId).toIntent(targetContext),
            ).get()
        val editor = activity.getNoteEditorFragment()
        var noteSaved = false
        editor.setDelegate(
            object : NoteEditorFragmentDelegate by activity {
                override fun onNoteSaved() {
                    noteSaved = true
                    activity.onNoteSaved()
                }
            },
        )
        editor.setField(0, "Typed Front")
        editor.setField(1, "Typed Back")
        advanceRobolectricLooper()

        withBlockedCollectionDispatcher { releaseGate ->
            editor.onMenuItemSelected(RoboMenuItem(R.id.action_save))
            editor.setCurrentlySelectedNoteType(reversed.id)
            advanceRobolectricLooper()
            assertEquals(otherDeckId, editor.deckId, "editor should switch to the new note type's default deck")
            releaseGate()
            advanceRobolectricLooperUntil { noteSaved }
        }

        assertEquals(2, col.noteCount(), "only one new note should be persisted")
        val savedNote = col.getNote(col.findNotes("").single { it != existingNote.id })
        assertEquals(basic.id, savedNote.noteTypeId)
        assertEquals(listOf("Typed Front", "Typed Back"), savedNote.fields)
        assertEquals(originalDeckId, savedNote.firstCard(col).did, "saved note should be placed in the original deck")
        assertEquals(reversed.id, editor.editorNote?.noteTypeId, "editor should keep the newly selected note type")
        assertEquals("Typed Front", editor.getFieldForTest(0).text?.toString(), "editor should preserve typed field under new note type")
        assertEquals("Typed Back", editor.getFieldForTest(1).text?.toString(), "editor should preserve typed field under new note type")
    }

    private fun withBlockedCollectionDispatcher(block: (releaseGate: () -> Unit) -> Unit) {
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val gate = CountDownLatch(1)
        var previous: CoroutineDispatcher? = null
        try {
            executor.submit { check(gate.await(10, TimeUnit.SECONDS)) }
            previous = CollectionManager.setTestDispatcher(dispatcher, useReentrantLock = false)
            block { gate.countDown() }
        } finally {
            gate.countDown()
            previous?.let { CollectionManager.setTestDispatcher(it) }
            dispatcher.close()
            executor.shutdownNow()
        }
    }
}
