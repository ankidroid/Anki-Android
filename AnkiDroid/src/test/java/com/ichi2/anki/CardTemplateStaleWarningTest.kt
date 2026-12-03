// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.annotation.SuppressLint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.libanki.Consts
import com.ichi2.anki.libanki.Note
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.utils.positiveButton
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CardTemplateStaleWarningTest : RobolectricTest() {
    @Test
    @SuppressLint("CheckResult")
    fun `zero card add warning creates no card after a note edit`() {
        val noteType = col.notetypes.basic
        val note = addNote(noteType, "Front")
        val originalCards = note.cids()
        val editor = openWarning(noteType, R.id.action_add)
        assertEquals(
            editor.resources.getQuantityString(CommonPlurals.card_template_editor_confirm_add, 0, 0),
            getAlertDialogText(true),
        )

        col.getNote(note.id).apply {
            setField(1, "Back")
            col.updateNote(this)
        }

        clickAlertDialogButton(checkDismissed = false) { positiveButton }
        advanceRobolectricLooper()
        if (editor.templateNames.size == 2) editor.save()
        assertEquals(originalCards, note.cids(), "The warning counted no cards, so none may be created")
    }

    @Test
    fun `zero card delete warning keeps the card of a new note`() {
        val noteType = col.notetypes.basicAndReversed
        val editor = openWarning(noteType, R.id.action_delete)
        assertEquals(
            String.format(editor.resources.getQuantityString(CommonPlurals.card_template_editor_confirm_delete, 0), 0, "Card 1"),
            getAlertDialogText(true),
        )

        val note = addNote(noteType, "Front", "Back")
        val uncountedCard = note.cards().single { it.ord == 0 }.id

        clickAlertDialogButton(checkDismissed = false) { positiveButton }
        advanceRobolectricLooper()
        if (editor.templateNames == listOf("Card 2")) editor.save()
        assertTrue(uncountedCard in note.cids(), "The warning counted no cards, so none may be deleted")
    }

    @Test
    fun `delete warning stops once a new note would be orphaned`() {
        val noteType = col.notetypes.byName("Basic (optional reversed card)")!!
        val editor = openWarning(noteType, R.id.action_delete)

        val note = addNote(noteType, "Front", "Back")
        assertEquals(listOf(0), note.cards().map { it.ord })

        val originalNames = editor.templateNames
        clickAlertDialogButton(checkDismissed = false) { positiveButton }
        advanceRobolectricLooper()
        assertEquals(originalNames, editor.templateNames, "Card 1 is now the only card of a note")
    }

    private fun addNote(
        noteType: NotetypeJson,
        vararg fields: String,
    ): Note {
        val note = col.newNote(noteType)
        fields.forEachIndexed { index, value -> note.setField(index, value) }
        col.addNote(note, Consts.DEFAULT_DECK_ID)
        return note
    }

    private fun openWarning(
        noteType: NotetypeJson,
        menuItem: Int,
    ): CardTemplateEditor {
        col.setSchemaModified()
        val intent = CardTemplateEditor.getIntent(targetContext, noteType.id)
        val editor = startActivityControllerNormallyOpenCollectionWithIntent(CardTemplateEditor::class.java, intent).get()
        advanceRobolectricLooper()
        assertTrue(shadowOf(editor).clickMenuItem(menuItem))
        advanceRobolectricLooper()
        return editor
    }

    private val CardTemplateEditor.templateNames get() = tempNoteType!!.notetype.templatesNames

    private fun CardTemplateEditor.save() {
        assertTrue(shadowOf(this).clickMenuItem(R.id.action_confirm))
        advanceRobolectricLooperUntil { isFinishing }
    }
}
