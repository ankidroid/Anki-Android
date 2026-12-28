// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.previewer

import android.os.Bundle
import android.view.View
import androidx.fragment.app.viewModels
import com.ichi2.anki.CommonString
import com.ichi2.anki.R
import com.ichi2.anki.databinding.FragmentTemplatePreviewerBinding
import com.ichi2.anki.libanki.CardOrdinal
import com.ichi2.anki.snackbar.BaseSnackbarBuilderProvider
import com.ichi2.anki.snackbar.SnackbarBuilder
import com.ichi2.anki.utils.ext.collectInViewLifecycle
import com.ichi2.anki.workarounds.SafeWebViewLayout
import timber.log.Timber

class TemplatePreviewerFragment :
    CardViewerFragment(R.layout.fragment_template_previewer),
    BaseSnackbarBuilderProvider {
    override val viewModel: TemplatePreviewerViewModel by viewModels()

    lateinit var binding: FragmentTemplatePreviewerBinding

    override val webViewLayout: SafeWebViewLayout get() = binding.webViewLayout

    private var viewerInitialized = false

    override val baseSnackbarBuilder: SnackbarBuilder
        get() = { anchorView = binding.showAnswer }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        // binding must be set before super.onViewCreated
        // as super.onViewCreated depends on webViewLayout, which depends on the binding
        binding = FragmentTemplatePreviewerBinding.bind(view)

        viewModel.state.collectInViewLifecycle { state ->
            when (state) {
                TemplatePreviewerState.Loading -> Unit
                TemplatePreviewerState.Ready -> {
                    if (!viewerInitialized) {
                        viewerInitialized = true
                        initializeViewer(view, savedInstanceState)
                    }
                }
                TemplatePreviewerState.Unavailable -> {
                    Timber.w("Notetype file missing on previewer open; finishing")
                    requireActivity().finish()
                }
            }
        }
    }

    private fun initializeViewer(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)

        binding.showAnswer.setOnClickListener { viewModel.toggleShowAnswer() }
        viewModel.showingAnswer.collectInViewLifecycle { showingAnswer ->
            binding.showAnswer.text =
                if (showingAnswer) getString(CommonString.hide_answer) else getString(CommonString.show_answer)
        }
        binding.webViewContainer.setFrameStyle()
    }

    override fun onDestroyView() {
        viewerInitialized = false
        super.onDestroyView()
    }

    /**
     * Updates the content displayed in the previewer with the provided fields and tags
     *
     * Should not be called for cloze deletions, since they they have dynamic ord
     *
     * @param fields The list of field values to display
     * @param tags The list of tags associated with the note
     */
    fun updateContent(
        fields: List<String>,
        tags: List<String>,
    ) {
        viewModel.updateContent(fields, tags)
    }

    /**
     * Retrieves a safe cloze ordinal number for cloze deletions.
     *
     * @return The safe cloze ordinal number
     */
    suspend fun getSafeClozeOrd(): CardOrdinal = viewModel.getSafeClozeOrd()

    companion object {
        const val ARG_KEY = "arg_key"

        fun newInstance(arguments: TemplatePreviewerArguments): TemplatePreviewerFragment =
            TemplatePreviewerFragment().apply {
                val args = Bundle().apply { putParcelable(ARG_KEY, arguments) }
                this.arguments = args
            }
    }
}
