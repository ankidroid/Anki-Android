// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.utils.ext

import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.utils.showDialogFragmentImpl
import kotlinx.coroutines.launch

/*
 ************************************************************************************************
 ****************************************** Dialogs *********************************************
 ************************************************************************************************
 */

const val DIALOG_FRAGMENT_TAG = "dialog"

/**
 * Global method to show dialog fragment including adding it to back stack
 * If you need to show a dialog from an async task, use [AnkiActivity.showAsyncDialogFragment]
 *
 * @param newFragment the [DialogFragment] you want to show
 */
fun FragmentActivity.showDialogFragment(newFragment: DialogFragment) {
    runOnUiThread {
        showDialogFragmentImpl(this.supportFragmentManager, newFragment)
    }
}

/** Dismiss whatever dialog is showing */
fun FragmentActivity.dismissAllDialogFragments() {
    // trying to pop fragment manager back state crashes if state already saved
    if (!supportFragmentManager.isStateSaved) {
        supportFragmentManager.popBackStack(
            DIALOG_FRAGMENT_TAG,
            FragmentManager.POP_BACK_STACK_INCLUSIVE,
        )
    }
}

/**
 * Dismisses whatever dialog is showing, waiting for the activity to be resumed if the
 * [FragmentManager] state has already been saved.
 *
 * [dismissAllDialogFragments] silently does nothing once the state is saved, so an operation
 * which outlives its dialog and completes while the app is in the background would otherwise
 * leave that dialog open when the user returns.
 */
fun FragmentActivity.dismissAllDialogFragmentsWhenResumed() {
    if (!supportFragmentManager.isStateSaved) {
        dismissAllDialogFragments()
        return
    }
    lifecycleScope.launch {
        lifecycle.withResumed { dismissAllDialogFragments() }
    }
}

/**
 * Executes [block] after all fragments have executed `onViewCreated`
 */
fun FragmentActivity.onAllFragmentsLoaded(block: () -> Unit) {
    supportFragmentManager.registerFragmentLifecycleCallbacks(
        object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(
                fm: FragmentManager,
                f: Fragment,
                v: View,
                savedInstanceState: Bundle?,
            ) {
                super.onFragmentViewCreated(fm, f, v, savedInstanceState)
                if (supportFragmentManager.fragments.all { it.view != null }) {
                    try {
                        block()
                    } finally {
                        supportFragmentManager.unregisterFragmentLifecycleCallbacks(this)
                    }
                }
            }
        },
        true,
    )
}
