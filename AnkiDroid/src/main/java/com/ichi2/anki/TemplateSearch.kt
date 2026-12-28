// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

/**
 * The matches of a search in the text of a card template or the styling, and which match is selected.
 *
 * Matching ignores case, as Anki Desktop's card layout search does.
 *
 * @see search
 */
data class TemplateSearch(
    val query: String,
    /** The positions of the matches in the text, in order and not overlapping */
    val matches: List<IntRange>,
    /** The index in [matches] of the selected match, or null if nothing matches */
    val currentIndex: Int?,
) {
    /** The position of the selected match in the text, or null if nothing matches */
    val currentMatch: IntRange?
        get() = currentIndex?.let { matches[it] }

    /** Whether a match comes before the selected match */
    val hasPrevious: Boolean
        get() = currentIndex != null && currentIndex > 0

    /** Whether a match comes after the selected match */
    val hasNext: Boolean
        get() = currentIndex != null && currentIndex < matches.lastIndex

    /** Selects the previous match. Does nothing on the first match */
    fun previous(): TemplateSearch = if (hasPrevious) copy(currentIndex = currentIndex!! - 1) else this

    /** Selects the next match. Does nothing on the last match */
    fun next(): TemplateSearch = if (hasNext) copy(currentIndex = currentIndex!! + 1) else this

    companion object {
        /**
         * Finds [query] in [text], ignoring case.
         *
         * Selects the first match which starts at or after [from], so the selection stays on the
         * same match while the query is typed. If none does, selects the last match.
         */
        fun search(
            text: CharSequence,
            query: String,
            from: Int = 0,
        ): TemplateSearch {
            if (query.isEmpty()) return TemplateSearch(query, matches = emptyList(), currentIndex = null)
            val matches = mutableListOf<IntRange>()
            var start = text.indexOf(query, startIndex = 0, ignoreCase = true)
            while (start >= 0) {
                matches.add(start until start + query.length)
                start = text.indexOf(query, startIndex = start + query.length, ignoreCase = true)
            }
            val currentIndex =
                when {
                    matches.isEmpty() -> null
                    else -> matches.indexOfFirst { it.first >= from }.takeIf { it >= 0 } ?: matches.lastIndex
                }
            return TemplateSearch(query, matches, currentIndex)
        }
    }
}
