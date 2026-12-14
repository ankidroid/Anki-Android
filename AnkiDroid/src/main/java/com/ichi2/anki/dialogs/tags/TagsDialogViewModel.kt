// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.dialogs.tags

import androidx.lifecycle.ViewModel
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.asyncIO
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.tagsOfNotes
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * @param noteIds IDs of notes whose tags should bfe retrieved and marked as "checked"
 * @param checkedTags additional list of checked tags.
 * These tags coming from EXTRAS are treated as absolute checked and cannot be indeterminate.
 * @param isCustomStudying true if all inputs are to be handled as unchecked tags, false otherwise(
 * this is a temporary parameter until custom study by tags is modified)
 *  They are joined with the tags retrieved from noteIds
 * @param scopeSearch if non-null, only offer tags used by the notes matching this search
 * (plus [checkedTags]), rather than every tag in the collection.
 * @param filterQuery an optional search query to pre-filter the tags shown in the dialog.
 *
 *  @see <a href="https://github.com/ankidroid/Anki-Android/pull/19499#discussion_r2532184695">Extra checked tags</>
 */
class TagsDialogViewModel(
    noteIds: Collection<NoteId> = emptyList(),
    checkedTags: Collection<String> = emptyList(),
    isCustomStudying: Boolean = false,
    private val scopeSearch: String? = null,
    private val filterQuery: String? = null,
) : ViewModel() {
    val tags: Deferred<TagsList>

    val initProgress: StateFlow<InitProgress>
        field = MutableStateFlow<InitProgress>(InitProgress.Processing)

    init {
        tags =
            asyncIO {
                val loadingContext = coroutineContext
                if (isCustomStudying) {
                    // Pre-filter the list of tags based on the selected card state so that
                    // the user only sees tags that will actually return cards.
                    // Use the card-state filter when available, otherwise fall back to the supplied notes.
                    val filteredTags =
                        withCol {
                            val nids =
                                if (filterQuery != null) {
                                    val query =
                                        if (filterQuery.isBlank()) {
                                            "-tag:none"
                                        } else {
                                            "($filterQuery) -tag:none"
                                        }
                                    findNotes(query)
                                } else if (scopeSearch != null) {
                                    findNotes(scopeSearch)
                                } else {
                                    noteIds
                                }
                            nids
                                .asSequence()
                                .map {
                                    loadingContext.ensureActive()
                                    getNote(it).tags
                                }.flatten()
                                .distinct()
                                .sorted()
                                .toList()
                        }
                    val currentChecked =
                        checkedTags.filter { checked ->
                            filteredTags.any { tag ->
                                tag.equals(checked, ignoreCase = true) ||
                                    tag.startsWith("$checked::", ignoreCase = true)
                            }
                        }

                    TagsList(
                        allTags = filteredTags,
                        checkedTags = currentChecked,
                        uncheckedTags =
                            filteredTags.filter { tag ->
                                currentChecked.none {
                                    it.equals(tag, ignoreCase = true)
                                }
                            },
                    )
                } else {
                    val allTags =
                        withCol {
                            if (scopeSearch == null) {
                                tags.all()
                            } else {
                                tagsOfNotes(findNotes(scopeSearch))
                            }
                        }
                    val allCheckedTags = mutableSetOf<String>()
                    val uncheckedTags = mutableSetOf<String>()
                    // For each note, put the checked tag in checked list and unchecked tags in unchecked list.
                    // This will result in few tags being present in both lists, checked and
                    // unchecked as they might be present in one note but absent in any other.
                    // Such tags are referred as `indeterminateTags` in [TagsList]
                    noteIds.forEachIndexed { index, nid ->
                        // TODO: Lift up withCol{ } call out of loop. Performs `N` expensive db queries.
                        val noteTags = withCol { getNote(nid) }.tags
                        initProgress.emit(InitProgress.FetchingNoteTags(index + 1, noteIds.size))
                        val (checked, unchecked) = allTags.partition { noteTags.contains(it) }
                        allCheckedTags.addAll(checked)
                        uncheckedTags.addAll(unchecked)
                    }
                    // add the extra checked tags, these are to be shown as `checked` and cannot be indeterminate
                    val extraCheckedTags = checkedTags.toSet()
                    allCheckedTags.addAll(extraCheckedTags)
                    uncheckedTags.removeAll(extraCheckedTags)
                    initProgress.emit(InitProgress.Processing)

                    TagsList(
                        allTags = allTags,
                        checkedTags = allCheckedTags,
                        uncheckedTags = uncheckedTags,
                    )
                }.also {
                    initProgress.emit(InitProgress.Finished)
                }
            }
    }

    sealed interface InitProgress {
        data object Processing : InitProgress

        class FetchingNoteTags(
            val noteNumber: Int,
            val noteCount: Int,
        ) : InitProgress

        data object Finished : InitProgress
    }
}
