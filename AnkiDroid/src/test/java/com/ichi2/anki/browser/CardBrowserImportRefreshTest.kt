// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.browser

import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.model.SelectableDeck
import com.ichi2.testutils.BackupManagerTestUtilities
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CardBrowserImportRefreshTest : RobolectricTest() {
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
    fun `All decks lists the cards of an imported collection`() =
        runCardBrowserViewModelTest {
            val note = addBasicNote()
            val importedCard = CardOrNoteId(note.firstCard().id)
            val backup = createBackup()
            col.removeNotes(noteIds = listOf(note.id))
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()

            CollectionManager.importColpkg(backup.path)
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()

            assertEquals(listOf(importedCard), cards.toList())
        }

    private fun createBackup(): File {
        val backupDirectory = tempFolder.newFolder("backups")
        assertTrue(col.createBackup(backupDirectory.path, force = true, waitForCompletion = true))
        val files = assertNotNull(backupDirectory.listFiles())
        return files.single { it.extension == "colpkg" }
    }
}
