// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.util.AttributeSet
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.ichi2.utils.AndroidUiUtils
import com.ichi2.utils.AndroidUiUtils.hideKeyboard

/**
 * The search bar of the [CardTemplateEditor], shown in the app bar while its search item is expanded.
 *
 * The editor calls [onOpened] and [onClosed] as the item expands and collapses.
 *
 * @see TemplateSearch
 */
class TemplateSearchBar(
    context: Context,
    attrs: AttributeSet?,
) : LinearLayout(context, attrs) {
    val queryField: EditText
        get() = findViewById(R.id.template_search_query)

    /** Called with the query each time the user changes it */
    var onQueryChanged: ((String) -> Unit)? = null

    /** Whether [onQueryChanged] is called. False while the bar clears itself */
    private var notifyQueryChanges = true

    override fun onFinishInflate() {
        super.onFinishInflate()
        queryField.doAfterTextChanged { text ->
            if (notifyQueryChanges) onQueryChanged?.invoke(text?.toString().orEmpty())
        }
    }

    /** Sets the query without calling [onQueryChanged] */
    fun setQuery(query: String) {
        notifyQueryChanges = false
        queryField.setText(query)
        queryField.setSelection(query.length)
        notifyQueryChanges = true
    }

    /** Focuses the query and opens the keyboard */
    fun onOpened() {
        AndroidUiUtils.setFocusAndOpenKeyboard(queryField)
    }

    /** Clears the query and closes the keyboard */
    fun onClosed() {
        queryField.hideKeyboard()
        setQuery("")
    }
}
