// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.browser

import android.content.Intent
import androidx.core.content.edit
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.BottomNavController.NavigationItem
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.DeckPicker
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.backend.createDatabaseUsingRustBackend
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.libanki.importCollectionPackage
import com.ichi2.anki.model.SelectableDeck
import com.ichi2.anki.setIntroductionSlidesShown
import com.ichi2.anki.settings.Prefs
import com.ichi2.testutils.BackupManagerTestUtilities
import com.ichi2.testutils.withPref
import kotlinx.coroutines.runBlocking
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

    /**
     * Regression test: returning to Browse after an import showed the old collection's rows,
     * rendered as errors, until the user searched again.
     *
     * The home screen's Browse tab is only hidden while the user imports from the deck list, so its
     * ViewModel keeps the rows of the replaced collection and no search runs when the tab is shown
     * again. The backend also dropped its active columns when the collection was closed, so
     * rendering any of those rows threw "Active browser columns not set.".
     *
     * Correct behavior: when the browser is shown again ([CardBrowserFragment.onStart] or
     * `onHiddenChanged`), [CardBrowserViewModel.refreshIfCollectionReplaced] searches again, so the
     * imported collection's rows are listed and render.
     */
    @Test
    fun `showing Browse after an import lists the imported rows without a new search`() =
        runCardBrowserViewModelTest {
            // The package holds one note; a second note exists only in the local collection, so
            // the rows before and after the import differ.
            val imported = addBasicNote()
            val backup = createBackup()
            addBasicNote()
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()
            assertEquals(2, cards.size)

            CollectionManager.importColpkg(backup.path)
            // DeckPicker.onImportColpkg reopens the collection to refresh the deck list.
            CollectionManager.withCol { }

            // The user returns to Browse without submitting a search: this is the fragment's call.
            refreshIfCollectionReplaced().join()
            searchJob?.join()

            // Fails before the fix: the two old rows were still listed, and rendering threw
            // "Active browser columns not set.".
            assertEquals(listOf(CardOrNoteId(imported.firstCard().id)), cards.toList())
            val (row, _) = transformBrowserRow(cards.single())
            assertEquals(activeColumns.size, row.cellsCount)
        }

    /** Showing Browse without a replaced collection must not discard the rows with a new search. */
    @Test
    fun `showing Browse without an import keeps the current search`() =
        runCardBrowserViewModelTest {
            addBasicNote()
            setSelectedDeck(SelectableDeck.AllDecks)
            searchJob?.join()
            val searchBefore = searchJob

            refreshIfCollectionReplaced().join()

            // No new search was launched, so the same job is still the latest one.
            assertSame(searchBefore, searchJob)
            assertEquals(1, cards.size)
        }

    /**
     * Regression test: switching back to the home screen's Browse tab after an import kept the old
     * collection's rows, which rendered as errors.
     *
     * Bottom navigation hides the Browse fragment rather than stopping it, so neither a search nor
     * [CardBrowserFragment.onStart] runs when the tab is shown again; only `onHiddenChanged` does.
     *
     * Correct behavior: showing the tab searches again on the imported collection.
     */
    @Test
    fun `selecting the Browse tab after an import lists the imported rows`() =
        withBottomNavigation {
            // The package holds one note; a second note exists only in the local collection.
            val imported = addBasicNote()
            val backup = createBackup()
            addBasicNote()
            // Both tests start from two listed rows; launchOn waits for them.
            val deckPicker = launchOn(NavigationItem.BROWSER)
            val browser = deckPicker.browserViewModel()
            assertEquals(2, browser.cards.size)

            // Import from the deck list: the Browse fragment is hidden, not stopped.
            deckPicker.select(NavigationItem.HOME)
            runBlocking { CollectionManager.importColpkg(backup.path) }
            // DeckPicker.onImportColpkg reopens the collection; called directly so only the tab
            // switch below can refresh the browser.
            runBlocking { CollectionManager.withCol { } }

            // Fires onHiddenChanged(false) on the Browse fragment.
            deckPicker.select(NavigationItem.BROWSER)
            browser.awaitRows(1)

            // Fails before the fix: the two old rows were kept and rendering them threw
            // "Active browser columns not set.".
            browser.assertListsRenderedRow(CardOrNoteId(imported.firstCard().id))
        }

    /**
     * Regression test: restoring a backup while the Browse tab is on screen (Ctrl+B from the deck
     * picker opens the restore dialog over it) kept the old collection's rows.
     *
     * The tab is neither hidden nor stopped, so no fragment callback fires; only
     * [com.ichi2.anki.DeckPicker.onImportColpkg] runs once the import completes.
     *
     * Correct behavior: completing the import refreshes the Browse tab.
     */
    @Test
    fun `restoring a backup while Browse is shown lists the imported rows`() =
        withBottomNavigation {
            val imported = addBasicNote()
            val backup = createBackup()
            addBasicNote()
            // Both tests start from two listed rows; launchOn waits for them.
            val deckPicker = launchOn(NavigationItem.BROWSER)
            val browser = deckPicker.browserViewModel()
            assertEquals(2, browser.cards.size)

            // What DeckPicker.importColpkg does, without the progress dialog: import, then notify.
            runBlocking { CollectionManager.importColpkg(backup.path) }
            deckPicker.onImportColpkg(backup.path)
            advanceRobolectricLooper()
            browser.awaitRows(1)

            // Fails before the fix: no search ran, so the two old rows were kept.
            browser.assertListsRenderedRow(CardOrNoteId(imported.firstCard().id))
        }

    private fun withBottomNavigation(test: () -> Unit) =
        withPref(Prefs::devBottomNavEnabled, true) {
            setIntroductionSlidesShown(true)
            test()
        }

    /** Opens [tab]; the Browse tab is opened with the two local rows listed. */
    private fun launchOn(tab: NavigationItem): DeckPicker =
        startActivityNormallyOpenCollectionWithIntent(DeckPicker::class.java, Intent()).also { deckPicker ->
            deckPicker.select(tab)
            // Wait for the browser's first search, so the rows before the import are listed.
            if (tab == NavigationItem.BROWSER) deckPicker.browserViewModel().awaitRows(2)
        }

    private fun DeckPicker.select(tab: NavigationItem) {
        binding.bottomNavigation!!.selectedItemId = tab.id
        advanceRobolectricLooper()
    }

    /** The Browse tab's ViewModel, which lives in DeckPicker's ViewModelStore. */
    private fun DeckPicker.browserViewModel() = ViewModelProvider(this)[CardBrowserViewModel::class.java]

    /**
     * Runs the main looper until [cards] has [count] rows, or a timeout passes.
     *
     * The refresh and search hop between the collection queue and the main thread, so joining
     * [CardBrowserViewModel.searchJob] with runBlocking on the main thread could deadlock.
     */
    private fun CardBrowserViewModel.awaitRows(count: Int) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            advanceRobolectricLooper()
            if (searchJob?.isActive != true && cards.size == count) return
            Thread.sleep(10)
        }
    }

    private fun CardBrowserViewModel.assertListsRenderedRow(expected: CardOrNoteId) {
        assertEquals(listOf(expected), cards.toList())
        val (row, _) = transformBrowserRow(expected)
        assertEquals(activeColumns.size, row.cellsCount)
    }

    private fun createBackup(): File {
        val backupDirectory = tempFolder.newFolder("backups")
        assertTrue(col.createBackup(backupDirectory.path, force = true, waitForCompletion = true))
        val files = assertNotNull(backupDirectory.listFiles())
        return files.single { it.extension == "colpkg" }
    }
}
