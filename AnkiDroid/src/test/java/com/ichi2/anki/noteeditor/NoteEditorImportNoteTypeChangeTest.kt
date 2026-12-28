// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.noteeditor

import android.widget.Spinner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.NoteEditorFragment
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.NoteEditorDestination
import com.ichi2.anki.multimedia.MultimediaResult
import com.ichi2.anki.multimediacard.fields.AudioRecordingField
import kotlinx.coroutines.asCoroutineDispatcher
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.startsWith
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.android.controller.ActivityController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NoteEditorImportNoteTypeChangeTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Test
    fun `changing type during audio insertion retains the attachment`() {
        addStandardNoteType("Three fields", arrayOf("Front", "Back", "Extra"), "{{Front}}", "{{Back}}")
        col.notetypes.setCurrent(col.notetypes.byName("Three fields")!!)
        val editor = startNoteEditor().noteEditor
        val field = audioField("type-change-audio.3gp")
        val spinner = editor.noteTypeSpinner!!
        val basicPosition = (0 until spinner.count).first { spinner.getItemAtPosition(it) == "Basic" }
        val mediaDirectory = col.media.dir
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val gate = CountDownLatch(1)
        val blocker = executor.submit { check(gate.await(60, TimeUnit.SECONDS)) }
        val previous = CollectionManager.setTestDispatcher(dispatcher, useReentrantLock = false)
        try {
            assertThat("the import queue is blocked", blocker.isDone, equalTo(false))
            editor.multimediaController.handleResult(MultimediaResult.Success(2, field))
            gate.countDown()
            spinner.setSelection(basicPosition)
            val drained = executor.submit { }
            drained.get(10, TimeUnit.SECONDS)
            advanceRobolectricLooper()
            editor.selectNoteType("Three fields")

            assertThat(
                "the recording was imported",
                mediaDirectory.listFiles()!!.any { it.name.startsWith("type-change-audio") },
                equalTo(true),
            )
            assertThat("the requested recording remains in its field", editor.fieldText(2), startsWith("[sound:type-change-audio"))
        } finally {
            gate.countDown()
            CollectionManager.setTestDispatcher(previous)
            dispatcher.close()
        }
    }

    @Test
    fun `restored attachment is an unsaved change`() {
        addStandardNoteType("Three fields", arrayOf("Front", "Back", "Extra"), "{{Front}}", "{{Back}}")
        col.notetypes.setCurrent(col.notetypes.byName("Three fields")!!)
        val editor = startNoteEditor().noteEditor
        val field = audioField("unsaved-audio.3gp")
        val spinner = editor.noteTypeSpinner!!
        val basicPosition = (0 until spinner.count).first { spinner.getItemAtPosition(it) == "Basic" }
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val gate = CountDownLatch(1)
        val blocker = executor.submit { check(gate.await(60, TimeUnit.SECONDS)) }
        val previous = CollectionManager.setTestDispatcher(dispatcher, useReentrantLock = false)
        try {
            assertThat("the import queue is blocked", blocker.isDone, equalTo(false))
            editor.multimediaController.handleResult(MultimediaResult.Success(2, field))
            gate.countDown()
            spinner.setSelection(basicPosition)
            val drained = executor.submit { }
            drained.get(10, TimeUnit.SECONDS)
            advanceRobolectricLooper()
            editor.selectNoteType("Three fields")

            assertThat("the recording is back in its field", editor.fieldText(2), startsWith("[sound:unsaved-audio"))
            assertThat("closing the editor would discard the recording", editor.hasUnsavedChanges(), equalTo(true))
        } finally {
            gate.countDown()
            CollectionManager.setTestDispatcher(previous)
            dispatcher.close()
        }
    }

    private fun audioField(name: String) =
        AudioRecordingField().apply {
            mediaFile = tempFolder.newFile(name).apply { writeBytes(ByteArray(256)) }
            hasTemporaryMedia = true
        }

    private fun startNoteEditor(): ActivityController<NoteEditorActivity> {
        ensureCollectionLoadIsSynchronous()
        return startActivityControllerNormallyOpenCollectionWithIntent(
            NoteEditorActivity::class.java,
            NoteEditorDestination.AddNote().toIntent(targetContext),
        )
    }

    private val ActivityController<NoteEditorActivity>.noteEditor: NoteEditorFragment
        get() = get().getNoteEditorFragment()

    private fun NoteEditorFragment.selectNoteType(name: String) {
        val spinner: Spinner = noteTypeSpinner!!
        val position = (0 until spinner.count).first { spinner.getItemAtPosition(it) == name }
        spinner.setSelection(position)
        advanceRobolectricLooper()
    }

    private fun NoteEditorFragment.fieldText(index: Int) = editFieldAt(index)!!.text.toString()
}
