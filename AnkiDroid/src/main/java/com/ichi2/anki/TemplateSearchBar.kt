// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.util.AttributeSet
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.ichi2.utils.AndroidUiUtils
import com.ichi2.utils.AndroidUiUtils.hideKeyboard
import com.ichi2.anki.common.android.R as CommonR

/**
 * The search bar of the [CardTemplateEditor], shown in the app bar while its search item is expanded.
 *
 * Shows the position of the selected match, such as "2 of 10", and buttons to select the
 * previous and next matches.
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

    val countView: TextView
        get() = findViewById(R.id.template_search_count)

    val previousButton: ImageButton
        get() = findViewById(R.id.template_search_previous)

    val nextButton: ImageButton
        get() = findViewById(R.id.template_search_next)

    /** Called with the query each time the user changes it */
    var onQueryChanged: ((String) -> Unit)? = null

    /** Called when the user asks for the previous match */
    var onPrevious: (() -> Unit)? = null

    /** Called when the user asks for the next match, with the button or the keyboard's search key */
    var onNext: (() -> Unit)? = null

    /** Whether [onQueryChanged] is called. False while the bar clears itself */
    private var notifyQueryChanges = true

    override fun onFinishInflate() {
        super.onFinishInflate()
        queryField.doAfterTextChanged { text ->
            if (notifyQueryChanges) onQueryChanged?.invoke(text?.toString().orEmpty())
        }
        queryField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            onNext?.invoke()
            true
        }
        previousButton.setOnClickListener { onPrevious?.invoke() }
        nextButton.setOnClickListener { onNext?.invoke() }
        showResult(null)
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        // The toolbar lays out an expanded action view with wrap_content: fill the width it
        // offers, as SearchView does
        val widthSpec =
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST) {
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY)
            } else {
                widthMeasureSpec
            }
        super.onMeasure(widthSpec, heightMeasureSpec)
    }

    /** Sets the query without calling [onQueryChanged] */
    fun setQuery(query: String) {
        notifyQueryChanges = false
        queryField.setText(query)
        queryField.setSelection(query.length)
        notifyQueryChanges = true
    }

    /** Shows the position of the selected match of [search], and which matches can be selected */
    fun showResult(search: TemplateSearch?) {
        countView.isVisible = !search?.query.isNullOrEmpty()
        countView.text =
            if (search?.currentIndex == null) {
                context.getString(CommonR.string.card_template_editor_search_no_results)
            } else {
                context.getString(CommonR.string.card_template_editor_search_match_count, search.currentIndex + 1, search.matches.size)
            }
        previousButton.setAvailable(search?.hasPrevious == true)
        nextButton.setAvailable(search?.hasNext == true)
    }

    private fun ImageButton.setAvailable(available: Boolean) {
        isEnabled = available
        // the icon's tint is not a state list, so dim it as Material does for disabled icons
        alpha = if (available) 1f else DISABLED_ALPHA
    }

    /** Focuses the query and opens the keyboard */
    fun onOpened() {
        AndroidUiUtils.setFocusAndOpenKeyboard(queryField)
    }

    /** Clears the query and closes the keyboard */
    fun onClosed() {
        queryField.hideKeyboard()
        setQuery("")
        showResult(null)
    }

    companion object {
        private const val DISABLED_ALPHA = 0.38f
    }
}
