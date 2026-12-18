// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.noteeditor

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.NoteEditorDestination
import com.ichi2.anki.multimedia.MultimediaResult
import com.ichi2.anki.multimediacard.fields.AudioRecordingField
import kotlinx.coroutines.asCoroutineDispatcher
import net.ankiweb.rsdroid.Backend
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NoteEditorLargeImportClosedTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Test
    fun `closing the editor during the size check raises no error`() {
        ensureCollectionLoadIsSynchronous()
        val note = addBasicNote("Front", "Back")
        val controller =
            startActivityControllerNormallyOpenCollectionWithIntent(
                NoteEditorActivity::class.java,
                NoteEditorDestination.EditNoteFromPreviewer(note.firstCard().id).toIntent(targetContext),
            )
        val editor = controller.get().getNoteEditorFragment()
        val field =
            AudioRecordingField().apply {
                mediaFile =
                    tempFolder.newFile("large-audio.3gp").also { file ->
                        RandomAccessFile(file, "rw").use { it.setLength(Backend.MAX_INDIVIDUAL_MEDIA_FILE_SIZE + 1L) }
                    }
                hasTemporaryMedia = true
            }
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val gate = CountDownLatch(1)
        executor.submit { check(gate.await(10, TimeUnit.SECONDS)) }
        val previous = CollectionManager.setTestDispatcher(dispatcher, useReentrantLock = false)
        try {
            editor.multimediaController.handleResult(MultimediaResult.Success(1, field))
            gate.countDown()
            // The size check has failed on the collection thread; its result waits for the main thread.
            executor.submit { }.get(10, TimeUnit.SECONDS)
            assertThat("the size check result is not handled yet", ShadowDialog.getLatestDialog(), nullValue())
            // The editor is closed before the main thread handles that result.
            controller.pause().stop().destroy()

            advanceRobolectricLooper()
        } finally {
            gate.countDown()
            CollectionManager.setTestDispatcher(previous)
            dispatcher.close()
        }
    }
}
