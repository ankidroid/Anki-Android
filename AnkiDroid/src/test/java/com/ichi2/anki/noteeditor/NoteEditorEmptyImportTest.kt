// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.noteeditor

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.NoteEditorDestination
import com.ichi2.anki.multimedia.MultimediaResult
import com.ichi2.anki.multimediacard.fields.AudioRecordingField
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoteEditorEmptyImportTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Test
    fun `an empty recording is not inserted`() {
        ensureCollectionLoadIsSynchronous()
        val note = addBasicNote("Front", "Back")
        val activity =
            startActivityNormallyOpenCollectionWithIntent(
                NoteEditorActivity::class.java,
                NoteEditorDestination.EditNoteFromPreviewer(note.firstCard().id).toIntent(targetContext),
            )
        val editor = activity.getNoteEditorFragment()
        val field =
            AudioRecordingField().apply {
                mediaFile = tempFolder.newFile("empty-audio.3gp")
                hasTemporaryMedia = true
            }

        editor.multimediaController.handleResult(MultimediaResult.Success(1, field))
        advanceRobolectricLooper()

        assertThat("nothing was imported", col.media.dir.listFiles()!!.map { it.name }, equalTo(emptyList()))
        assertThat("the field does not reference a missing file", editor.editFieldAt(1)!!.text.toString(), equalTo("Back"))
    }
}
