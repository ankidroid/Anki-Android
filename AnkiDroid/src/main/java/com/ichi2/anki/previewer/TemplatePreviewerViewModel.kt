// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.previewer

import android.os.Parcelable
import androidx.annotation.CheckResult
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.NotetypeFile
import com.ichi2.anki.asyncIO
import com.ichi2.anki.launchCatchingIO
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.CardOrdinal
import com.ichi2.anki.libanki.Consts.DEFAULT_DECK_ID
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.Note
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.anki.libanki.clozeNumbersInNote
import com.ichi2.anki.reviewer.CardSide
import com.ichi2.anki.utils.ext.require
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import org.intellij.lang.annotations.Language
import org.jetbrains.annotations.VisibleForTesting
import org.json.JSONException
import timber.log.Timber

class TemplatePreviewerViewModel(
    savedStateHandle: SavedStateHandle,
) : CardViewerViewModel(savedStateHandle) {
    private lateinit var notetype: NotetypeJson
    private val fillEmpty: Boolean
    private var isCloze = false

    private val _state = MutableStateFlow<TemplatePreviewerState>(TemplatePreviewerState.Loading)
    val state: StateFlow<TemplatePreviewerState> = _state

    /**
     * Identifies which of the card templates or cloze deletions it corresponds to
     *
     * @see CardOrdinal
     */
    @VisibleForTesting
    val ordFlow: MutableStateFlow<CardOrdinal>

    private lateinit var note: Deferred<Note>
    private lateinit var templateNames: Deferred<List<String>>
    private var clozeOrds: Deferred<List<CardOrdinal>>? = null
    override lateinit var currentCard: Deferred<Card>

    /**
     * Ordered list of cards with empty fronts
     */
    internal lateinit var cardsWithEmptyFronts: Deferred<List<Boolean>>

    init {
        val arguments = savedStateHandle.require<TemplatePreviewerArguments>(TemplatePreviewerFragment.ARG_KEY)
        fillEmpty = arguments.fillEmpty
        ordFlow = MutableStateFlow(arguments.ord)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val loadedNotetype = arguments.notetypeFile.getNotetypeOrNull()
                if (loadedNotetype == null) {
                    _state.value = TemplatePreviewerState.Unavailable
                    return@launch
                }
                notetype = loadedNotetype
                isCloze = notetype.isCloze
                initializePreviewer(arguments)
                _state.value = TemplatePreviewerState.Ready
            } catch (e: JSONException) {
                Timber.w(e, "Unable to initialize previewer from note type")
                _state.value = TemplatePreviewerState.Unavailable
            }
        }
    }

    private fun initializePreviewer(arguments: TemplatePreviewerArguments) {
        note =
            asyncIO {
                withCol {
                    if (arguments.id != 0L) {
                        Note(this, arguments.id)
                    } else {
                        Note.fromNotetypeId(this@withCol, notetype.id)
                    }
                }.apply {
                    fields = arguments.fields.toMutableList()
                    tags = arguments.tags.toMutableList()
                }
            }
        if (isCloze) {
            val clozeNumbers =
                asyncIO {
                    val note = note.await()
                    withCol { clozeNumbersInNote(note) }
                }
            val ords =
                asyncIO {
                    val note = note.await()
                    // cards of removed clozes are kept until 'Empty Cards' is used
                    val existingCardOrds = withCol { note.cards(this) }.map { it.ord }
                    val cardOrds = (clozeNumbers.await().map { it - 1 } + existingCardOrds).distinct().sorted()
                    // the requested card may not exist, e.g. the template editor requests the first card
                    if (cardOrds.isNotEmpty() && ordFlow.value !in cardOrds) {
                        ordFlow.value = cardOrds.first()
                    }
                    cardOrds
                }
            clozeOrds = ords
            templateNames =
                asyncIO {
                    val tr = CollectionManager.TR
                    ords.await().map { tr.cardTemplatesCard(it + 1) }
                }
            cardsWithEmptyFronts =
                asyncIO {
                    val ordsInFields = clozeNumbers.await().map { it - 1 }
                    ords.await().map { it !in ordsInFields }
                }
        } else {
            clozeOrds = null
            templateNames = CompletableDeferred(notetype.templatesNames)
            cardsWithEmptyFronts =
                asyncIO {
                    val note = note.await()
                    List(templateNames.await().size) { ord ->
                        val questionText =
                            withCol {
                                note
                                    .ephemeralCard(
                                        col = this,
                                        ord = ord,
                                        customNoteType = notetype,
                                        fillEmpty = fillEmpty,
                                        deckId = arguments.deckId,
                                    ).renderOutput(this)
                            }.questionText
                        EMPTY_FRONT_LINK in questionText
                    }
                }
        }
        currentCard =
            asyncIO {
                // a cloze card is only selected after its ords are loaded
                clozeOrds?.await()
                val note = note.await()
                withCol {
                    note.ephemeralCard(
                        col = this,
                        ord = ordFlow.value,
                        customNoteType = notetype,
                        fillEmpty = fillEmpty,
                        deckId = arguments.deckId,
                    )
                }
            }
    }

    /* *********************************************************************************************
     ************************ Public methods: meant to be used by the View **************************
     ********************************************************************************************* */

    override fun onPageFinished(isAfterRecreation: Boolean) {
        if (isAfterRecreation) {
            launchCatchingIO {
                awaitReady()
                // TODO: We should persist showingAnswer to SavedStateHandle
                if (showingAnswer.value) showAnswer() else showQuestion()
            }
            return
        }
        launchCatchingIO {
            awaitReady()
            // a cloze card is only selected after its ords are loaded
            clozeOrds?.await()
            ordFlow.collectLatest { ord ->
                currentCard =
                    asyncIO {
                        val note = note.await()
                        withCol {
                            note.ephemeralCard(
                                col = this,
                                ord = ord,
                                customNoteType = notetype,
                                fillEmpty = fillEmpty,
                            )
                        }
                    }
                showQuestion()
                loadAndPlaySounds(CardSide.QUESTION)
            }
        }
    }

    fun toggleShowAnswer() {
        launchCatchingIO {
            awaitReady()
            if (showingAnswer.value) {
                showQuestion()
                loadAndPlaySounds(CardSide.QUESTION)
            } else {
                showAnswer()
                loadAndPlaySounds(CardSide.ANSWER)
            }
        }
    }

    @CheckResult
    suspend fun getTemplateNames(): List<String> {
        awaitReady()
        return templateNames.await()
    }

    fun onTabSelected(position: Int) {
        launchCatchingIO {
            awaitReady()
            val ord =
                if (isCloze) {
                    clozeOrds!!.await()[position]
                } else {
                    position
                }
            ordFlow.emit(ord)
        }
    }

    @CheckResult
    suspend fun getCurrentTabIndex(): Int {
        awaitReady()
        return if (isCloze) {
            clozeOrds!!.await().indexOf(ordFlow.value)
        } else {
            ordFlow.value
        }
    }

    suspend fun getSafeClozeOrd(): CardOrdinal {
        awaitReady()
        val clozeOrds = clozeOrds ?: return 0
        clozeOrds.await()
        // the previewer is recreated on the same card, e.g. after an edit
        return ordFlow.value
    }

    fun updateContent(
        fields: List<String>,
        tags: List<String>,
    ) {
        launchCatchingIO {
            awaitReady()
            // Update note fields and tags
            val note = note.await()
            note.fields = fields.toMutableList()
            note.tags = tags.toMutableList()

            currentCard =
                asyncIO {
                    withCol {
                        note.ephemeralCard(
                            col = this,
                            ord = ordFlow.value,
                            customNoteType = notetype,
                            fillEmpty = fillEmpty,
                        )
                    }
                }
            if (showingAnswer.value) {
                showAnswer()
                loadAndPlaySounds(CardSide.ANSWER)
            } else {
                showQuestion()
                loadAndPlaySounds(CardSide.QUESTION)
            }
        }
    }

    /* *********************************************************************************************
     *************************************** Internal methods ***************************************
     ********************************************************************************************* */

    private suspend fun loadAndPlaySounds(side: CardSide) {
        cardMediaPlayer.loadCardAvTags(currentCard.await())
        cardMediaPlayer.autoplayAllForSide(side)
    }

    private suspend fun awaitReady() {
        check(state.first { it != TemplatePreviewerState.Loading } == TemplatePreviewerState.Ready) {
            "Template previewer note type is unavailable"
        }
    }

    // https://github.com/ankitects/anki/blob/df70564079f53e587dc44f015c503fdf6a70924f/qt/aqt/clayout.py#L579
    override suspend fun typeAnsFilter(text: String): String =
        if (showingAnswer.value) {
            val typeAnswer = TypeAnswer.getInstance(currentCard.await(), text)
            if (typeAnswer?.expectedAnswer?.isEmpty() == true) {
                typeAnswer.expectedAnswer = "sample"
            }
            typeAnswer?.answerFilter(typedAnswer = "example") ?: text
        } else {
            val repl = "<center><input id='typeans' type=text value='example' readonly='readonly'></center>"
            val warning = "<center><b>${CollectionManager.TR.cardTemplatesTypeBoxesWarning()}</b></center>"
            StringBuilder(text).replaceFirst(typeAnsRe, repl).replace(typeAnsRe, warning)
        }

    companion object {
        @Language("HTML")
        private const val EMPTY_FRONT_LINK = """<a href='https://docs.ankiweb.net/templates/errors.html#front-of-card-is-blank'>"""
    }
}

sealed interface TemplatePreviewerState {
    data object Loading : TemplatePreviewerState

    data object Ready : TemplatePreviewerState

    data object Unavailable : TemplatePreviewerState
}

/**
 * @param id id of the note. Use 0 for non-created notes.
 * @param ord See [CardOrdinal]
 * @param fillEmpty if blank fields should be replaced with placeholder content
 */
@Parcelize
data class TemplatePreviewerArguments(
    internal val notetypeFile: NotetypeFile,
    val fields: List<String>,
    val tags: List<String>,
    val id: NoteId = 0,
    val ord: CardOrdinal = 0,
    val fillEmpty: Boolean = false,
    val deckId: DeckId = DEFAULT_DECK_ID,
) : Parcelable
