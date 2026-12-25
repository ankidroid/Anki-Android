// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CardTemplateEditorViewModel.DeletionCheck
import com.ichi2.anki.CollectionManager.TR
import com.ichi2.anki.model.SelectableDeck
import com.ichi2.anki.notetype.CardTypeName
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CardTemplateEditorViewModelTest : RobolectricTest() {
    @Test
    fun `a new card type reverses a single card type and counts its cards`() =
        runTest {
            addBasicNote("front", "back")
            val viewModel = CardTemplateEditorViewModel()
            val edited = viewModel.loadNotetype { col.notetypes.basic }

            val addition = viewModel.prepareNewTemplate(basedOn = 0)

            assertEquals(TR.cardTemplatesCard(2), addition.template.name)
            assertEquals("{{Back}}", addition.template.qfmt, "the front and back are reversed")
            assertEquals(1, addition.affectedCards, "the note has a back, so gets a card")
            assertEquals(1, edited.templateCount, "the card type is added once confirmed")

            assertEquals(1, viewModel.addTemplate(addition.template), "the position of the new card type")
            assertEquals(2, edited.templateCount)
            assertNull(edited.getOriginalOrdinal(1), "the new card type is unsaved")
        }

    @Test
    fun `the last card type cannot be deleted`() =
        runTest {
            val viewModel = CardTemplateEditorViewModel()
            viewModel.loadNotetype { col.notetypes.basic }

            assertEquals(DeletionCheck.LastCardType, viewModel.checkDeletion(0))
        }

    @Test
    fun `deleting a card type counts its cards`() =
        runTest {
            addBasicAndReversedNote("front", "back")
            val viewModel = CardTemplateEditorViewModel()
            viewModel.loadNotetype { col.notetypes.basicAndReversed }

            val check = assertIs<DeletionCheck.Allowed>(viewModel.checkDeletion(1))

            assertEquals(
                col.notetypes.basicAndReversed.templates[1]
                    .name,
                check.template.name,
            )
            assertEquals(1, check.affectedCards)
        }

    @Test
    fun `an unsaved card type has no cards to delete`() =
        runTest {
            addBasicAndReversedNote("front", "back")
            val viewModel = CardTemplateEditorViewModel()
            viewModel.loadNotetype { col.notetypes.basicAndReversed }
            val position = viewModel.addTemplate(viewModel.prepareNewTemplate(basedOn = 0).template)

            val check = assertIs<DeletionCheck.Allowed>(viewModel.checkDeletion(position))

            assertEquals(0, check.affectedCards)
        }

    @Test
    fun `deleting every saved card type would orphan notes`() =
        runTest {
            addBasicAndReversedNote("front", "back")
            val viewModel = CardTemplateEditorViewModel()
            val edited = viewModel.loadNotetype { col.notetypes.basicAndReversed }
            viewModel.addTemplate(viewModel.prepareNewTemplate(basedOn = 0).template)
            viewModel.deleteTemplate(0)

            assertEquals(1, edited.getOriginalOrdinal(0), "'Card 2' moved to the first position")
            assertEquals(0, edited.getTemplate(0).ord, "the positions are renumbered")
            assertEquals(DeletionCheck.WouldOrphanNotes, viewModel.checkDeletion(0))
        }

    @Test
    fun `loading the note type edits a copy`() {
        val viewModel = CardTemplateEditorViewModel()
        val original = col.notetypes.basic

        val loaded = viewModel.loadNotetype { original }

        assertSame(loaded, viewModel.tempNoteType)
        assertNotSame(original, loaded.notetype, "the collection's note type should not be edited")
        assertEquals(original.jsonObject.toString(), loaded.notetype.jsonObject.toString())
        assertIs<CardTemplateEditorState.Loaded>(viewModel.state.value)
    }

    @Test
    fun `loading keeps the edits in progress`() {
        val viewModel = CardTemplateEditorViewModel()
        val edited = viewModel.loadNotetype { col.notetypes.basic }
        edited.notetype.templates[0].qfmt += "edited"
        viewModel.setCurrentTemplateOrd(1)

        val reloaded = viewModel.loadNotetype { error("edits in progress should not be reloaded") }

        assertSame(edited, reloaded)
        val state = assertIs<CardTemplateEditorState.Loaded>(viewModel.state.value)
        assertEquals(1, state.currentTemplateOrd, "reloading should keep the editor state")
    }

    @Test
    fun `template edits change only the edited card type`() {
        val viewModel = CardTemplateEditorViewModel()
        val original = col.notetypes.basicAndReversed
        val edited = viewModel.loadNotetype { original }.notetype

        viewModel.updateTemplateContent(ord = 1, view = EditorViewType.FRONT, content = "new front")
        viewModel.updateTemplateContent(ord = 1, view = EditorViewType.BACK, content = "new back")

        assertEquals("new front", edited.templates[1].qfmt)
        assertEquals("new back", edited.templates[1].afmt)
        assertEquals(original.templates[0].qfmt, edited.templates[0].qfmt, "other card types are unchanged")
        assertEquals(original.templates[0].afmt, edited.templates[0].afmt, "other card types are unchanged")
        assertEquals(
            original.templates[1].qfmt,
            col.notetypes.basicAndReversed.templates[1]
                .qfmt,
            "the edit is unsaved",
        )
    }

    @Test
    fun `styling edits change the note type`() {
        val viewModel = CardTemplateEditorViewModel()
        val edited = viewModel.loadNotetype { col.notetypes.basicAndReversed }

        viewModel.updateTemplateContent(ord = 1, view = EditorViewType.STYLING, content = ".card { color: red; }")

        assertEquals(".card { color: red; }", edited.css)
    }

    @Test
    fun `changes are detected against the loaded note type`() {
        val viewModel = CardTemplateEditorViewModel()
        assertFalse(viewModel.hasChanges(), "nothing is loaded")
        val original = col.notetypes.basic
        viewModel.loadNotetype { original }
        assertFalse(viewModel.hasChanges(), "the note type was just loaded")

        viewModel.updateTemplateContent(ord = 0, view = EditorViewType.FRONT, content = "edited")
        assertTrue(viewModel.hasChanges(), "the front was edited")

        viewModel.updateTemplateContent(ord = 0, view = EditorViewType.FRONT, content = original.templates[0].qfmt)
        assertFalse(viewModel.hasChanges(), "the edit was reverted")
    }

    @Test
    fun `restored edits count as changes until the note type is loaded`() {
        val viewModel = CardTemplateEditorViewModel()
        viewModel.tempNoteType = CardTemplateNotetype(col.notetypes.basic.deepClone())
        assertTrue(viewModel.hasChanges(), "the restored edits can't be compared yet")

        viewModel.loadNotetype { col.notetypes.basic }
        assertFalse(viewModel.hasChanges(), "the restored note type is unchanged")
    }

    @Test
    fun `saving stores the changes and finishes`() =
        runTest {
            val viewModel = CardTemplateEditorViewModel()
            val noteTypeId = col.notetypes.basic.id
            viewModel.loadNotetype { col.notetypes.get(noteTypeId)!! }
            viewModel.updateTemplateContent(ord = 0, view = EditorViewType.FRONT, content = "{{Front}} saved")

            viewModel.saveChanges()

            assertEquals(
                "{{Front}} saved",
                col.notetypes
                    .get(noteTypeId)!!
                    .templates[0]
                    .qfmt,
            )
            assertNull(viewModel.tempNoteType)
            assertEquals(CardTemplateEditorState.Finished, viewModel.state.value)
        }

    @Test
    fun `restoring to the stock note type replaces the saved note type and finishes`() =
        runTest {
            val noteTypeId = col.notetypes.basic.id
            val stockFront =
                col.notetypes.basic.templates[0]
                    .qfmt
            col.notetypes.basic
                .apply { templates[0].qfmt = "{{Front}} customized" }
                .also { col.notetypes.updateDict(it) }
            val viewModel = CardTemplateEditorViewModel()
            viewModel.loadNotetype { col.notetypes.get(noteTypeId)!! }
            viewModel.updateTemplateContent(ord = 0, view = EditorViewType.FRONT, content = "{{Front}} unsaved")

            viewModel.restoreNotetypeToStock()

            assertEquals(
                stockFront,
                col.notetypes
                    .get(noteTypeId)!!
                    .templates[0]
                    .qfmt,
            )
            assertNull(viewModel.tempNoteType, "the unsaved changes are discarded")
            assertEquals(CardTemplateEditorState.Finished, viewModel.state.value)
        }

    @Test
    fun `discarding keeps the collection unchanged and finishes`() {
        val viewModel = CardTemplateEditorViewModel()
        val noteTypeId = col.notetypes.basic.id
        val originalFront =
            col.notetypes.basic.templates[0]
                .qfmt
        viewModel.loadNotetype { col.notetypes.get(noteTypeId)!! }
        viewModel.updateTemplateContent(ord = 0, view = EditorViewType.FRONT, content = "discarded")

        viewModel.discardChanges()

        assertEquals(
            originalFront,
            col.notetypes
                .get(noteTypeId)!!
                .templates[0]
                .qfmt,
        )
        assertNull(viewModel.tempNoteType)
        assertFalse(viewModel.hasChanges())
        assertEquals(CardTemplateEditorState.Finished, viewModel.state.value)
    }

    @Test
    fun `renaming and the browser appearance change the card type`() {
        val viewModel = CardTemplateEditorViewModel()
        val edited = viewModel.loadNotetype { col.notetypes.basicAndReversed }
        val appearance =
            Intent()
                .putExtra(CardTemplateBrowserAppearanceEditor.EXTRA_QUESTION_FORMAT, "{{Back}}")
                .putExtra(CardTemplateBrowserAppearanceEditor.EXTRA_ANSWER_FORMAT, "{{Front}}")

        viewModel.renameTemplate(1, CardTypeName.fromString("Reverse"))
        viewModel.updateBrowserAppearance(1, CardTemplateBrowserAppearanceEditor.Result.fromIntent(appearance)!!)

        val template = edited.getTemplate(1)
        assertEquals("Reverse", template.name)
        assertEquals("{{Back}}", template.bqfmt)
        assertEquals("{{Front}}", template.bafmt)
        assertTrue(viewModel.hasChanges())
    }

    @Test
    fun `the deck override can be set and removed`() =
        runTest {
            val deckId = addDeck("Override")
            val viewModel = CardTemplateEditorViewModel()
            val edited = viewModel.loadNotetype { col.notetypes.basicAndReversed }

            assertTrue(viewModel.setDeckOverride(1, SelectableDeck.Deck(deckId, "Override")))
            assertEquals(deckId, edited.getTemplate(1).jsonObject.getLong("did"))

            assertTrue(viewModel.setDeckOverride(1, null))
            assertTrue(edited.getTemplate(1).jsonObject.isNull("did"))
        }

    @Test
    fun `the deck override can't be a filtered deck or set on a cloze note type`() =
        runTest {
            val filteredDeckId = addDynamicDeck("Filtered")
            val viewModel = CardTemplateEditorViewModel()
            val edited = viewModel.loadNotetype { col.notetypes.basic }

            assertFalse(viewModel.setDeckOverride(0, SelectableDeck.Deck(filteredDeckId, "Filtered")))
            assertTrue(edited.getTemplate(0).jsonObject.isNull("did"), "a filtered deck is not set")

            val cloze = CardTemplateEditorViewModel()
            cloze.loadNotetype { col.notetypes.cloze }
            assertFalse(cloze.setDeckOverride(0, null), "cloze note types have no deck override")
        }

    @Test
    fun `a synced collection needs the full sync to be confirmed`() =
        runTest {
            // Align the schema timestamp with the mock clock before simulating a completed sync.
            col.setSchemaModified()
            col.db.execute("update col set ls = scm")
            val viewModel = CardTemplateEditorViewModel()

            assertFalse(viewModel.tryModifySchema(), "the user must confirm the full sync")
            assertFalse(col.schemaChanged(), "the schema is unchanged until confirmed")

            viewModel.confirmFullSync()
            assertTrue(col.schemaChanged())
            assertTrue(viewModel.tryModifySchema(), "a full sync is already required")
        }

    @Test
    fun `previews use the provided note or an empty note`() =
        runTest {
            val note = addBasicNote("front", "back")
            val viewModel = CardTemplateEditorViewModel()
            viewModel.loadNotetype { col.notetypes.basic }

            assertEquals(note.id, viewModel.previewNote(note.id).id)
            val empty = viewModel.previewNote(null)
            assertEquals(col.notetypes.basic.id, empty.noteTypeId)
            assertTrue(empty.fields.all { it.isEmpty() }, "the note is empty")
        }
}
