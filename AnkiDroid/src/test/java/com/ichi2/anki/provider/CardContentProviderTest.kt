// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.DatabaseUtils
import android.net.Uri
import android.os.Process
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.BuildConfig
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.EmptyApplicationCategory
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.libanki.Utils
import com.ichi2.testutils.EmptyApplication
import com.ichi2.testutils.grantPermissions
import io.mockk.every
import io.mockk.spyk
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Run on a parallel build to check an authority that differs from the API library's default:
 * `TEST_RELEASE_BUILD=true ./gradlew testFullReleaseUnitTest -PcustomSuffix=a --tests '*CardContentProviderTest'`
 */
@RunWith(AndroidJUnit4::class)
@Config(application = EmptyApplication::class)
@Category(EmptyApplicationCategory::class)
class CardContentProviderTest : RobolectricTest() {
    private lateinit var provider: CardContentProvider
    private val authority = "${BuildConfig.APPLICATION_ID}.flashcards"

    @Before
    fun setUpProvider() {
        CollectionManager.setColForTests(col)
        grantPermissions("${BuildConfig.APPLICATION_ID}.permission.READ_WRITE_DATABASE")
        provider = Robolectric.buildContentProvider(CardContentProvider::class.java).create(authority).get()
        // Release providers require a call from another process, even when the permission is granted.
        ShadowBinder.setCallingPid(Process.myPid() + 1)
    }

    @Test
    fun `inserted note can be queried through the returned URI`() {
        val values =
            ContentValues().apply {
                put(FlashCardsContract.Note.MID, col.notetypes.basic.id)
                put(FlashCardsContract.Note.FLDS, Utils.joinFields(arrayOf("front", "back")))
            }
        assertInsertReturnsProviderUri("notes", values)
    }

    @Test
    fun `inserted note keeps the requested guid`() {
        val insertedUri = assertNotNull(provider.insert(notesUri(), noteValues("front", "api-guid-1")))

        assertEquals("api-guid-1", guidOf(insertedUri.lastPathSegment!!.toLong()))
    }

    @Test
    fun `bulk inserted notes keep the requested guids`() {
        val values = arrayOf(noteValues("a", "api-guid-a"), noteValues("b", "api-guid-b"))

        assertEquals(2, provider.bulkInsert(notesUri(withDeck = true), values))

        assertEquals(setOf("api-guid-a", "api-guid-b"), col.db.queryStringList("select guid from notes").toSet())
    }

    @Test
    fun `inserted note without a guid still gets one`() {
        val insertedUri = assertNotNull(provider.insert(notesUri(), noteValues("front", guid = null)))

        assertTrue(guidOf(insertedUri.lastPathSegment!!.toLong()).isNotEmpty())
    }

    @Test
    fun `inserting a guid that is already in use does not store a duplicate`() {
        val guid = addBasicNote("existing", "back").guId!!

        runCatching { provider.insert(notesUri(), noteValues("copy", guid)) }

        assertEquals(1L, notesWithGuid(guid))
    }

    @Test
    fun `bulk inserting one guid twice does not store a duplicate`() {
        val values = arrayOf(noteValues("a", "shared-guid"), noteValues("b", "shared-guid"))

        runCatching { provider.bulkInsert(notesUri(withDeck = true), values) }

        assertTrue(notesWithGuid("shared-guid") <= 1, "notes stored with the shared guid")
    }

    @Test
    fun `bulk insert with a used guid stores none of the notes`() {
        val used = addBasicNote("existing", "back").guId!!
        val values = arrayOf(noteValues("new", "fresh-guid"), noteValues("copy", used))

        for (withDeck in listOf(true, false)) {
            assertFailsWith<IllegalArgumentException> { provider.bulkInsert(notesUri(withDeck), values) }
        }

        assertEquals(1L, col.db.queryLongScalar("select count() from notes"))
    }

    @Test
    fun `a blank guid is not stored`() {
        for (guid in listOf("", "  ")) {
            runCatching { provider.insert(notesUri(), noteValues("front", guid)) }
            runCatching { provider.bulkInsert(notesUri(withDeck = true), arrayOf(noteValues("front", guid))) }
        }

        assertEquals(0L, col.db.queryLongScalar("select count() from notes where trim(guid) = ''"))
    }

    @Test
    fun `concurrent inserts of one new guid store at most one note`() {
        // finish provider startup, so a call from another thread doesn't wait for the main looper
        advanceRobolectricLooper()
        val racingCol = spyk(col)
        CollectionManager.setColForTests(racingCol)
        var racer: Thread? = null
        every { racingCol.addNote(any(), any()) } answers {
            if (racer == null) {
                // another client inserts the same guid after this insert passed validation
                val other = thread { runCatching { provider.insert(notesUri(), noteValues("b", "race-guid")) } }
                racer = other
                // wait until it has finished, or is blocked behind this insert
                var waits = 0
                while (other.isAlive && other.state != Thread.State.BLOCKED && waits++ < 1_000) Thread.sleep(10)
            }
            callOriginal()
        }

        runCatching { provider.insert(notesUri(), noteValues("a", "race-guid")) }
        racer?.join(10_000)

        assertTrue(racer?.isAlive == false, "the racing insert finished")
        assertTrue(notesWithGuid("race-guid") <= 1, "notes stored with the raced guid")
    }

    @Test
    fun `a stalled media insert does not block note inserts`() {
        StalledFileProvider.entered = CountDownLatch(1)
        StalledFileProvider.release = CountDownLatch(1)
        Robolectric.buildContentProvider(StalledFileProvider::class.java).create(StalledFileProvider.AUTHORITY)
        // finish provider startup, so a call from another thread doesn't wait for the main looper
        advanceRobolectricLooper()
        val mediaValues =
            ContentValues().apply {
                put(FlashCardsContract.AnkiMedia.FILE_URI, "content://${StalledFileProvider.AUTHORITY}/a.mp3")
                put(FlashCardsContract.AnkiMedia.PREFERRED_NAME, "a")
            }
        // another client's media file is slow to read
        val media = thread { runCatching { provider.insert("content://$authority/media".toUri(), mediaValues) } }
        var note: Thread? = null
        try {
            assertTrue(StalledFileProvider.entered.await(10, TimeUnit.SECONDS), "media insert reached the file provider")
            val noteInsert = thread { runCatching { provider.insert(notesUri(), noteValues("front", null)) } }
            note = noteInsert
            noteInsert.join(5_000)
            assertFalse(noteInsert.isAlive, "note insert waited for the unrelated media insert")
        } finally {
            StalledFileProvider.release.countDown()
            media.join(10_000)
            note?.join(10_000)
        }
    }

    @Test
    fun `a queried note row can be copied by leaving out its guid`() {
        val id = addBasicNote("front", "back").id
        val row = ContentValues()
        // a client duplicating a note reads it with the default columns, which include the guid
        assertNotNull(
            provider.query("content://$authority/notes/$id".toUri(), FlashCardsContract.Note.DEFAULT_COLUMNS, null, null, null),
        ).use { cursor ->
            assertTrue(cursor.moveToFirst(), "the queried note was returned")
            DatabaseUtils.cursorRowToContentValues(cursor, row)
        }

        val error = assertFailsWith<IllegalArgumentException> { provider.insert(notesUri(), row) }
        assertEquals("GUID is already in use: leave it out to insert a copy", error.message)

        row.remove(FlashCardsContract.Note.GUID)
        assertNotNull(provider.insert(notesUri(), row), "the copied note was inserted")
        assertEquals(2L, col.db.queryLongScalar("select count(distinct guid) from notes"))
    }

    private fun notesUri(withDeck: Boolean = false) =
        "content://$authority/notes".toUri().let { uri ->
            if (!withDeck) return@let uri
            uri
                .buildUpon()
                .appendQueryParameter(FlashCardsContract.Note.DECK_ID_QUERY_PARAM, col.decks.selected().toString())
                .build()
        }

    private fun noteValues(
        front: String,
        guid: String?,
    ) = ContentValues().apply {
        put(FlashCardsContract.Note.MID, col.notetypes.basic.id)
        put(FlashCardsContract.Note.FLDS, Utils.joinFields(arrayOf(front, "back")))
        guid?.let { put(FlashCardsContract.Note.GUID, it) }
    }

    private fun guidOf(noteId: Long) = col.getNote(noteId).guId!!

    private fun notesWithGuid(guid: String) = col.db.queryLongScalar("select count() from notes where guid = ?", guid)

    @Test
    fun `inserted model can be queried through the returned URI`() {
        val values =
            ContentValues().apply {
                put(FlashCardsContract.Model.NAME, "Parallel model")
                put(FlashCardsContract.Model.FIELD_NAMES, Utils.joinFields(arrayOf("Front", "Back")))
                put(FlashCardsContract.Model.NUM_CARDS, 1)
            }
        assertInsertReturnsProviderUri("models", values)
    }

    @Test
    fun `inserted deck can be queried through the returned URI`() {
        val values = ContentValues().apply { put(FlashCardsContract.Deck.DECK_NAME, "Parallel deck") }
        assertInsertReturnsProviderUri("decks", values)
    }

    private fun assertInsertReturnsProviderUri(
        path: String,
        values: ContentValues,
    ) {
        val requestUri = "content://$authority/$path".toUri()
        val insertedUri = assertNotNull(provider.insert(requestUri, values))
        assertEquals(requestUri.authority, insertedUri.authority)
        assertNotNull(provider.query(insertedUri, null, null, null, null)).use { cursor ->
            assertEquals(1, cursor.count)
        }
    }

    @Test
    fun `each deck returns its own description`() {
        val deckA = addDeck("Deck A")
        val deckB = addDeck("Deck B")
        setDescription(deckA, "description A")
        setDescription(deckB, "description B")
        setDescription(col.decks.selected(), "selected deck description")

        val descriptions = mutableMapOf<Long, String?>()
        val uri = "content://$authority/decks".toUri()
        val columns = arrayOf(FlashCardsContract.Deck.DECK_ID, FlashCardsContract.Deck.DECK_DESC)
        assertNotNull(provider.query(uri, columns, null, null, null)).use { cursor ->
            while (cursor.moveToNext()) descriptions[cursor.getLong(0)] = cursor.getString(1)
        }

        assertEquals("description A", descriptions[deckA])
        assertEquals("description B", descriptions[deckB])
    }

    private fun setDescription(
        deckId: Long,
        description: String,
    ) {
        val deck = assertNotNull(col.decks.getLegacy(deckId))
        deck.description = description
        col.decks.save(deck)
    }
}

/** A file provider which doesn't answer [getType] until the test releases it */
class StalledFileProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String {
        entered.countDown()
        release.await(10, TimeUnit.SECONDS)
        return "audio/mpeg"
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0

    companion object {
        const val AUTHORITY = "stalled.files"
        lateinit var entered: CountDownLatch
        lateinit var release: CountDownLatch
    }
}
