// SPDX-License-Identifier: GPL-3.0-or-later
// SPDX-FileCopyrightText: 2025 Snowiee <xenonnn4w@gmail.com>

package com.ichi2.anki

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import anki.notetypes.StockNotetype
import anki.notetypes.notetypeId
import com.ichi2.anki.CollectionManager.TR
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.common.utils.annotation.KotlinCleanup
import com.ichi2.anki.common.utils.ext.contentEquals
import com.ichi2.anki.exception.ReportableException
import com.ichi2.anki.libanki.CardOrdinal
import com.ichi2.anki.libanki.CardTemplate
import com.ichi2.anki.libanki.CardTemplates
import com.ichi2.anki.libanki.Note
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.anki.libanki.Notetypes
import com.ichi2.anki.libanki.exception.ConfirmModSchemaException
import com.ichi2.anki.libanki.getStockNotetype
import com.ichi2.anki.libanki.getStockNotetypeKinds
import com.ichi2.anki.libanki.utils.append
import com.ichi2.anki.model.SelectableDeck
import com.ichi2.anki.notetype.CardTypeName
import com.ichi2.anki.observability.undoableOp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import timber.log.Timber
import java.util.regex.Pattern

class CardTemplateEditorViewModel : ViewModel() {
    private val _state = MutableStateFlow<CardTemplateEditorState>(CardTemplateEditorState.Initializing())
    val state: StateFlow<CardTemplateEditorState> = _state.asStateFlow()

    /**
     * The note type being edited, including unsaved changes.
     *
     * Null before it is loaded and after the changes are discarded. It is retained across
     * configuration changes; after process death the activity restores it from its saved state.
     */
    var tempNoteType: CardTemplateNotetype? = null

    /** The note type being edited. Only valid once it is loaded and until the editor finishes */
    val editedNotetype: CardTemplateNotetype
        get() = requireNotetype()

    /** The note type as saved in the collection, which [hasChanges] compares against. Not modified */
    private var savedNotetype: NotetypeJson? = null

    /**
     * Starts editing the note type, keeping any edits already in progress.
     *
     * @param loadNotetype loads the note type from the collection. Called unless it was already loaded
     * @return the note type being edited
     */
    fun loadNotetype(loadNotetype: () -> NotetypeJson): CardTemplateNotetype {
        val saved = savedNotetype ?: loadNotetype().also { savedNotetype = it }
        val notetype = tempNoteType ?: CardTemplateNotetype(saved.deepClone()).also { tempNoteType = it }
        if (_state.value !is CardTemplateEditorState.Loaded) {
            onLoadComplete()
        }
        return notetype
    }

    /** Whether the note type has unsaved changes. */
    fun hasChanges(): Boolean {
        val edited = tempNoteType ?: return false
        // edits restored after process death, before the collection is loaded
        val saved = savedNotetype ?: return true
        return !edited.notetype.jsonObject.contentEquals(saved.jsonObject)
    }

    /** Saves the changes to the collection in a single undoable operation, then finishes. */
    suspend fun saveChanges() {
        requireNotetype().saveToDatabase()
        tempNoteType = null
        onFinish()
    }

    /**
     * Replaces the saved note type with its stock version, discarding the unsaved changes, then finishes.
     *
     * @param kind the stock note type to restore to, or null to use the one the note type was created from
     */
    suspend fun restoreNotetypeToStock(kind: StockNotetype.Kind? = null) {
        val nid = notetypeId { ntid = requireNotetype().noteTypeId }
        undoableOp { notetypes.restoreNotetypeToStock(nid, kind) }
        tempNoteType = null
        onFinish()
    }

    /** Discards the unsaved changes, then finishes. */
    fun discardChanges() {
        CardTemplateNotetype.clearTempNoteTypeFiles()
        tempNoteType = null
        onFinish()
    }

    /**
     * Updates the front or back template of the card type at [ord], or the note type's styling,
     * which all card types share.
     */
    fun updateTemplateContent(
        ord: CardOrdinal,
        view: EditorViewType,
        content: String,
    ) {
        val notetype = checkNotNull(tempNoteType) { "updateTemplateContent: the note type is not loaded" }
        when (view) {
            EditorViewType.FRONT -> notetype.getTemplate(ord).qfmt = content
            EditorViewType.BACK -> notetype.getTemplate(ord).afmt = content
            EditorViewType.STYLING -> notetype.css = content
        }
    }

    /**
     * Builds a card type to add, based on the card type at [basedOn], and counts the cards it
     * would create. The card type is added by [addTemplate] once the user confirms.
     */
    suspend fun prepareNewTemplate(basedOn: CardOrdinal): PendingAddition {
        val notetype = requireNotetype().notetype
        val newTemplate = buildNewTemplate(notetype.templates, basedOn)
        val affectedCards = withCol { countCardsCreatedBy(notetype, newTemplate) }
        return PendingAddition(newTemplate, affectedCards)
    }

    /**
     * Adds [template] as the last card type. Its cards are created on save.
     * @return the position of the new card type
     */
    fun addTemplate(template: CardTemplate): CardOrdinal {
        val notetype = requireNotetype()
        notetype.notetype.templates.append(template)
        notetype.addNewTemplate()
        return notetype.templateCount - 1
    }

    /**
     * Whether the card type at [ord] can be deleted, and how many cards deleting it would remove.
     * The card type is deleted by [deleteTemplate] once the user confirms.
     */
    suspend fun checkDeletion(ord: CardOrdinal): DeletionCheck {
        val notetype = requireNotetype()
        if (notetype.templateCount < 2) return DeletionCheck.LastCardType
        val originalOrd = notetype.getOriginalOrdinal(ord)
        val template = notetype.getTemplate(ord)
        // an unsaved card type has no cards
        if (originalOrd == null) return DeletionCheck.Allowed(template, affectedCards = 0)

        // The database is unaware of the unsaved deletions: check whether deleting this card
        // type along with them would leave notes without cards.
        // It is possible but unlikely that an unsaved card type would generate cards making the
        // deletion safe, but this isn't handled
        val deletedOrds = notetype.getDeleteDbOrds(ord)
        if (withCol { notetypes.getCardIdsForNoteType(notetype.noteTypeId, deletedOrds) } == null) {
            return DeletionCheck.WouldOrphanNotes
        }
        val affectedCards = withCol { notetypes.tmplUseCount(notetype.notetype, originalOrd) }
        return DeletionCheck.Allowed(template, affectedCards)
    }

    /** Deletes the card type at [ord]. Its cards are deleted on save. */
    fun deleteTemplate(ord: CardOrdinal) {
        Timber.d("deleteTemplate() at ord %d", ord)
        val notetype = requireNotetype()
        notetype.notetype.templates.jsonArray
            .remove(ord)
        notetype.removeTemplate(ord)
        Notetypes._updateTemplOrds(notetype.notetype)
    }

    /** Moves the card type at [from] to [to], keeping its cards. */
    fun repositionTemplate(
        from: CardOrdinal,
        to: CardOrdinal,
    ) = requireNotetype().repositionTemplate(from, to)

    /** Renames the card type at [ord]. */
    fun renameTemplate(
        ord: CardOrdinal,
        name: CardTypeName,
    ) {
        Timber.d("updated name of template %d to '%s'", ord, name)
        requireNotetype().getTemplate(ord).name = name.value
    }

    /** Sets how the card type at [ord] is displayed in the browser. */
    fun updateBrowserAppearance(
        ord: CardOrdinal,
        appearance: CardTemplateBrowserAppearanceEditor.Result,
    ) = appearance.applyTo(requireNotetype().getTemplate(ord))

    /**
     * Sets the deck which new cards of the card type at [ord] are added to, or removes it if [deck] is null.
     *
     * @return false if the deck can't be set: cloze note types have one card type, and filtered
     * decks can't hold new cards
     */
    suspend fun setDeckOverride(
        ord: CardOrdinal,
        deck: SelectableDeck.Deck?,
    ): Boolean {
        val notetype = requireNotetype()
        if (notetype.notetype.isCloze) {
            Timber.w("Attempted to set deck for cloze note type")
            return false
        }
        val template = notetype.getTemplate(ord)
        if (deck != null && withCol { decks.isFiltered(deck.deckId) }) {
            Timber.w("Attempted to set default deck of %s to dynamic deck %s", template.name, deck.name)
            return false
        }
        Timber.i("Setting the deck override of template '%s' to '%s'", template.name, deck?.name)
        template.jsonObject.put("did", deck?.deckId ?: JSONObject.NULL)
        return true
    }

    /**
     * Marks the schema as modified, which adding, deleting or moving a card type requires.
     *
     * @return false if this would require a full sync, which the user should confirm first: call
     * [confirmFullSync] if they do
     */
    suspend fun tryModifySchema(): Boolean =
        withCol {
            try {
                modSchema(check = true)
                true
            } catch (e: ConfirmModSchemaException) {
                e.log()
                false
            }
        }

    /** Marks the schema as modified once the user has accepted a full sync. @see tryModifySchema */
    suspend fun confirmFullSync() = withCol { modSchema(check = false) }

    /**
     * The note to preview the card types with: [noteId] if provided, otherwise an empty note of
     * the note type, as it is before any changes.
     */
    suspend fun previewNote(noteId: NoteId?): Note {
        val noteTypeId = requireNotetype().noteTypeId
        return withCol { noteId?.let { getNote(it) } ?: Note.fromNotetypeId(this, noteTypeId) }
    }

    /** The stock note types which the note type can be restored to, with their names. */
    suspend fun stockNotetypes(): List<Pair<StockNotetype.Kind, String>> {
        val kinds = getStockNotetypeKinds()
        return withCol { kinds.map { it to getStockNotetype(it).name } }
    }

    private fun requireNotetype() = checkNotNull(tempNoteType) { "the note type is not loaded" }

    private fun buildNewTemplate(
        templates: CardTemplates,
        basedOn: CardOrdinal,
    ): CardTemplate {
        val oldTemplate = templates[basedOn]
        val newTemplate = Notetypes.newTemplate(newCardName(templates))
        // Set up question & answer formats
        newTemplate.qfmt = oldTemplate.qfmt
        newTemplate.afmt = oldTemplate.afmt
        // Reverse the front and back if only one template
        if (templates.length() == 1) {
            flipQA(newTemplate)
        }
        val lastExistingOrd = templates.last().ord
        Timber.d("buildNewTemplate() lastExistingOrd was %s", lastExistingOrd)
        newTemplate.setOrd(lastExistingOrd + 1)
        return newTemplate
    }

    /**
     * Flip the question and answer side of the template
     * @param template template to flip
     */
    @KotlinCleanup("Use Kotlin's Regex methods")
    private fun flipQA(template: CardTemplate) {
        val qfmt = template.qfmt
        val afmt = template.afmt
        val m = Pattern.compile("(?s)(.+)<hr id=answer>(.+)").matcher(afmt)
        template.qfmt =
            if (!m.find()) {
                afmt.replace("{{FrontSide}}", "")
            } else {
                m.group(2)!!.trim()
            }
        template.afmt = "{{FrontSide}}\n\n<hr id=answer>\n\n$qfmt"
    }

    /**
     * Get name for new template
     * @param templates array of templates which is being added to
     * @return name for new template
     */
    private fun newCardName(templates: CardTemplates): String {
        // Start by trying to set the name to "Card n" where n is the new num of templates
        var n = templates.length() + 1
        // If the starting point for name already exists, iteratively increase n until we find a unique name
        while (true) {
            // Get new name
            val name = TR.cardTemplatesCard(n)
            // Cycle through all templates checking if new name exists
            if (templates.all { name != it.name }) {
                return name
            }
            n += 1
        }
    }

    /** A card type which is ready to be added, and the number of cards it would create. */
    data class PendingAddition(
        val template: CardTemplate,
        val affectedCards: Int,
    )

    sealed interface DeletionCheck {
        /** A note type needs at least one card type */
        data object LastCardType : DeletionCheck

        /** Deleting the card type would leave notes without any cards */
        data object WouldOrphanNotes : DeletionCheck

        data class Allowed(
            val template: CardTemplate,
            val affectedCards: Int,
        ) : DeletionCheck
    }

    /**
     * Transitions to the Loaded state.
     * Called internally after data is successfully loaded.
     */
    @VisibleForTesting
    internal fun onLoadComplete() {
        _state.value = CardTemplateEditorState.Loaded()
    }

    /**
     * Transitions to the [CardTemplateEditorState.Initializing] state carrying the failure.
     * Called internally when initialization fails.
     */
    internal fun onError(exception: ReportableException) {
        _state.value = CardTemplateEditorState.Initializing(exception)
    }

    /**
     * Transitions to the Finished state.
     * Called internally when the activity should close.
     */
    internal fun onFinish() {
        _state.value = CardTemplateEditorState.Finished
    }

    /**
     * Updates the current template ordinal.
     * Only valid when in Loaded state.
     */
    fun setCurrentTemplateOrd(ord: CardOrdinal) {
        updateLoadedState { it.copy(currentTemplateOrd = ord) }
    }

    /**
     * Updates the current editor view.
     * Only valid when in Loaded state.
     */
    fun setCurrentEditorView(viewType: EditorViewType) {
        updateLoadedState { it.copy(currentEditorView = viewType) }
    }

    /**
     * Clears the current message.
     * Only valid when in Loaded state.
     */
    fun clearMessage() {
        updateLoadedState { it.copy(message = null) }
    }

    /**
     * Clears the current transient error.
     * Only valid when in Loaded state.
     */
    fun clearError() {
        updateLoadedState { it.copy(error = null) }
    }

    /**
     * Helper to update only when in Loaded state.
     * Ignores updates when in Initializing or Finished states.
     */
    private inline fun updateLoadedState(transform: (CardTemplateEditorState.Loaded) -> CardTemplateEditorState.Loaded) {
        _state.update { currentState ->
            when (currentState) {
                is CardTemplateEditorState.Loaded -> transform(currentState)
                else -> {
                    Timber.w("Ignoring Loaded-state update; current state is %s", currentState)
                    currentState
                }
            }
        }
    }
}
