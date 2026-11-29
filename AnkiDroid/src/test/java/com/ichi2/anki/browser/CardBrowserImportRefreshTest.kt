// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.browser

import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.backend.createDatabaseUsingRustBackend
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.libanki.importCollectionPackage
import com.ichi2.anki.model.SelectableDeck
import com.ichi2.testutils.BackupManagerTestUtilities
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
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

    /**
     * Regression test: Browse kept the old rows after a full sync download.
     *
     * A full download (`Sync.handleDownload`, `SyncWorker.fullSync`) closes the open collection,
     * replaces its file and reopens the *same* [com.ichi2.anki.libanki.Collection] instance. Only
     * its database is new. The browser used to skip a search that matched the previous one on the
     * same `Collection`, so choosing All decks again kept the rows of the replaced file.
     *
     * Correct behavior: a search that runs against the replaced database is never treated as a
     * duplicate, so the downloaded collection's rows are listed.
     */
    @Test
    fun `All decks lists the cards of a collection reopened after a full download`() =
        runCardBrowserViewModelTest {
            // The note exists only in the "downloaded" file: back it up, then delete it locally.
            val note = addBasicNote()
            val downloadedCard = CardOrNoteId(note.firstCard().id)
            val backup = createBackup()
            col.removeNotes(noteIds = listOf(note.id))
            // Cache a successful All decks search, which finds no cards in the local collection.
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()

            // Stand-in for a full download: replace the file under the same Collection instance,
            // as close(forFullSync = true) / fullUploadOrDownload / reopen() do. The colpkg import is
            // used because the test can't reach AnkiWeb; close() must fully close the backend
            // collection so the package can replace its file.
            val beforeDownload = CollectionManager.withCol { this }
            CollectionManager.withCol {
                close()
                importCollectionPackage(backend, collectionFiles, backup.path)
                reopen { createDatabaseUsingRustBackend(it) }
            }
            // Guards the premise: unlike CollectionManager.importColpkg, the instance is unchanged.
            assertSame(beforeDownload, CollectionManager.withCol { this })

            // Choosing the same deck submits a search equal to the cached one.
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()

            // Fails before the fix: the search was skipped as a duplicate, so `cards` stayed empty.
            assertEquals(listOf(downloadedCard), cards.toList())
        }

    /**
     * Regression test: after an import, Browse listed the imported rows but rendered each one as
     * an error.
     *
     * The backend keeps the active browser columns as state of the open collection, so they are
     * lost when the collection is closed and opened again. Rendering a row
     * ([CardBrowserViewModel.transformBrowserRow]) then threw "Active browser columns not set.",
     * which the adapter showed in every cell of a row styled as deleted.
     *
     * Correct behavior: the search sets the columns again on the new database, so each row
     * renders with one cell per active column.
     */
    @Test
    fun `rows of an imported collection render their columns`() =
        runCardBrowserViewModelTest {
            // Same setup as the import test above: the card exists only in the imported package.
            val note = addBasicNote()
            val importedCard = CardOrNoteId(note.firstCard().id)
            val backup = createBackup()
            col.removeNotes(noteIds = listOf(note.id))
            // The columns were set on the original database when the ViewModel initialised.
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()

            // Closing the collection for the import drops the backend's active columns.
            CollectionManager.importColpkg(backup.path)
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()
            assertEquals(listOf(importedCard), cards.toList())

            // Fails before the fix: browserRowForId throws "Active browser columns not set."
            val (row, _) = transformBrowserRow(cards.single())
            assertEquals(activeColumns.size, row.cellsCount)
        }

    private fun createBackup(): File {
        val backupDirectory = tempFolder.newFolder("backups")
        assertTrue(col.createBackup(backupDirectory.path, force = true, waitForCompletion = true))
        val files = assertNotNull(backupDirectory.listFiles())
        return files.single { it.extension == "colpkg" }
    }
}
