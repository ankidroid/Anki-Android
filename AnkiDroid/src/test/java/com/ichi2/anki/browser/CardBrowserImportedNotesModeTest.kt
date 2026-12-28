// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.browser

import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.model.CardsOrNotes
import com.ichi2.testutils.BackupManagerTestUtilities
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Browse uses the Cards/Notes mode of an imported collection (#23781) */
@RunWith(AndroidJUnit4::class)
class CardBrowserImportedNotesModeTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Before
    fun setCollectionPath() {
        getPreferences().edit {
            putString(CollectionHelper.PREF_COLLECTION_PATH, tempFolder.newFolder("collection").absolutePath)
        }
    }

    @After
    fun resetBackupSpace() {
        BackupManagerTestUtilities.reset()
    }

    @Test
    fun `rows render after importing a notes mode collection`() =
        runCardBrowserViewModelTest {
            addBasicAndReversedNote()
            CardsOrNotes.NOTES.saveToCollection(col)
            val backup = createBackup()
            CardsOrNotes.CARDS.saveToCollection(col)

            CollectionManager.importColpkg(backup.path)
            launchSearchForCards()
            searchJob?.join()

            assertEquals(CardsOrNotes.NOTES, cardsOrNotes, "mode of the imported collection")
            assertEquals(1, cards.size, "one row for the note")
            cards.forEach { transformBrowserRow(it) }
        }

    private fun createBackup(): File {
        val backupDirectory = tempFolder.newFolder("backups")
        assertTrue(col.createBackup(backupDirectory.path, force = true, waitForCompletion = true))
        val files = assertNotNull(backupDirectory.listFiles())
        return files.single { it.extension == "colpkg" }
    }
}
