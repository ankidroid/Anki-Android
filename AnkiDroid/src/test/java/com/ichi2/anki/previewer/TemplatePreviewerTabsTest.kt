// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.previewer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.tabs.TabLayout
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.NotetypeFile
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.destinations.NoteEditorDestination
import com.ichi2.anki.common.destinations.toIntent
import com.ichi2.anki.databinding.FragmentTemplatePreviewerContainerBinding
import com.ichi2.anki.libanki.CardId
import com.ichi2.anki.libanki.Note
import com.ichi2.testutils.createTransientDirectory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class TemplatePreviewerTabsTest : RobolectricTest() {
    @Test
    @Config(qualifiers = TABLET)
    fun `side preview shows the tab of the edited card`() {
        val note = addNoteWithTenCards()
        val tabs = openSidePreview(note.cards(col).single { it.ord == 6 }.id, tabCount = 10)
        tabs.assertSelectedTabIsVisible(6)
    }

    @Test
    fun `full screen preview shows the tab of the edited card`() {
        val note = addNoteWithTenCards()
        val arguments =
            TemplatePreviewerArguments(
                notetypeFile = NotetypeFile(createTransientDirectory(), note.notetype),
                fields = note.fields,
                tags = emptyList(),
                id = note.id,
                ord = 6,
            )
        val activity =
            startActivityNormallyOpenCollectionWithIntent(
                CardViewerActivity::class.java,
                TemplatePreviewerPage.getIntent(targetContext, arguments),
            )
        val tabs = FragmentTemplatePreviewerContainerBinding.bind(activity.fragment!!.requireView()).tabLayout
        tabs.waitForTabs(10)
        tabs.assertSelectedTabIsVisible(6)
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `side preview opens on the edited cloze`() {
        val note = addClozeNote("{{c1::a}} {{c2::b}} {{c3::c}}")
        val tabs = openSidePreview(note.cards(col).single { it.ord == 2 }.id, tabCount = 3)
        tabs.assertSelectedTabIsVisible(2)
    }

    private fun openSidePreview(
        cardId: CardId,
        tabCount: Int,
    ): TabLayout {
        val activity =
            startActivityNormallyOpenCollectionWithIntent(
                NoteEditorActivity::class.java,
                NoteEditorDestination.EditNoteFromPreviewer(cardId).toIntent(),
            )
        return activity.binding.previewerTabLayout!!.also { it.waitForTabs(tabCount) }
    }

    private fun TabLayout.waitForTabs(count: Int) {
        advanceRobolectricLooperUntil(lazyMessage = { "Expected $count tabs, found $tabCount" }) {
            tabCount == count && !isLayoutRequested
        }
        advanceRobolectricLooper()
    }

    private fun TabLayout.assertSelectedTabIsVisible(position: Int) {
        assertEquals(position, selectedTabPosition)
        val tab = getTabAt(position)!!.view
        assertTrue(
            tab.width > 0 && tab.left >= scrollX && tab.right <= scrollX + width,
            "tab at ${tab.left}..${tab.right} is outside $scrollX..${scrollX + width}",
        )
    }

    private fun addNoteWithTenCards(): Note {
        val name = addStandardNoteType("Ten cards", arrayOf("Front", "Back"), "{{Front}}", "{{Back}}")
        val notetype = col.notetypes.byName(name)!!
        for (i in 2..10) {
            val template = col.notetypes.newTemplate("Card type $i")
            template.qfmt = "$i {{Front}}"
            template.afmt = "{{Back}}"
            col.notetypes.addTemplate(notetype, template)
        }
        col.notetypes.save(notetype)
        return addNoteUsingNoteTypeName(name, "Front", "Back")
    }

    companion object {
        private const val TABLET = "sw600dp-w1000dp-h800dp-land"
    }
}
