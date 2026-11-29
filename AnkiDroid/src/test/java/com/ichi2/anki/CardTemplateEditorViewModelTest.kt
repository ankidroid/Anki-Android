// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame

@RunWith(AndroidJUnit4::class)
class CardTemplateEditorViewModelTest : RobolectricTest() {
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
}
