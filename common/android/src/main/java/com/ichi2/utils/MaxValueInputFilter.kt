// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.utils

import android.text.InputFilter
import android.text.Spanned

/**
 * Rejects an edit if the resulting number would fall outside [range], like the desktop spin box.
 *
 * Only the extremes are enforced: an empty box, a lone `-`, and a value below a positive minimum
 * (e.g. `0` for `1..30`) are accepted.
 */
class MaxValueInputFilter(
    private val range: IntRange,
) : InputFilter {
    override fun filter(
        source: CharSequence,
        start: Int,
        end: Int,
        dest: Spanned,
        dstart: Int,
        dend: Int,
    ): CharSequence? {
        val result =
            buildString {
                append(dest.substring(0, dstart))
                append(source.subSequence(start, end))
                append(dest.substring(dend))
            }

        if (result.isEmpty() || result == "-") return null

        val value = result.toIntOrNull() ?: return ""

        return if (value !in minOf(range.first, 0)..range.last) "" else null
    }
}
