// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.ui.windows.reviewer.autoadvance

import com.ichi2.anki.asyncIO
import com.ichi2.anki.libanki.Card
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Implementation of the `Auto Advance` deck options
 *
 * A timer (in seconds) can be set to automatically trigger an action after it runs out,
 * either in the question side ([QuestionAction]) or in the answer side ([AnswerAction]).
 *
 * If a timer is set to 0, the corresponding action is not triggered.
 *
 * @see AutoAdvanceSettings
 */
class AutoAdvance(
    private val scope: CoroutineScope,
    private val listener: ActionListener,
    initialCard: Deferred<Card>,
) {
    /**
     * Listens to the `Auto Advance` actions set in Deck options,
     * which can be either a [QuestionAction] or a [AnswerAction].
     */
    fun interface ActionListener {
        suspend fun onAutoAdvanceAction(action: AutoAdvanceAction)
    }

    var isEnabled = false
        set(value) {
            field = value
            if (!value) {
                cancelQuestionAndAnswerActionJobs()
            }
        }

    /** While paused, no actions are scheduled: a modal dialog is hiding the reviewer */
    private var isPaused = false

    private var questionActionJob: Job? = null
    private var answerActionJob: Job? = null

    private var settings =
        scope.asyncIO {
            AutoAdvanceSettings.createInstance(initialCard.await().currentDeckId())
        }

    private suspend fun durationToShowQuestionFor() = settings.await().durationToShowQuestionFor

    private suspend fun durationToShowAnswerFor() = settings.await().durationToShowAnswerFor

    private suspend fun questionAction() = settings.await().questionAction

    private suspend fun answerAction() = settings.await().answerAction

    suspend fun shouldWaitForAudio() = settings.await().waitForAudio

    fun cancelQuestionAction() {
        questionActionJob?.cancel()
    }

    fun cancelQuestionAndAnswerActionJobs() {
        cancelQuestionAction()
        answerActionJob?.cancel()
    }

    fun pause() {
        isPaused = true
        cancelQuestionAndAnswerActionJobs()
    }

    fun resume() {
        isPaused = false
    }

    fun onCardChange(card: Card) {
        cancelQuestionAndAnswerActionJobs()
        settings =
            scope.asyncIO {
                AutoAdvanceSettings.createInstance(card.currentDeckId())
            }
    }

    suspend fun onShowQuestion() {
        answerActionJob?.cancel()
        questionActionJob?.cancel()
        if (isPaused) return
        if (!durationToShowQuestionFor().isPositive() || !isEnabled) return

        questionActionJob =
            scope.launch {
                delay(durationToShowQuestionFor())
                listener.onAutoAdvanceAction(questionAction())
            }
    }

    suspend fun onShowAnswer() {
        cancelQuestionAction()
        answerActionJob?.cancel()
        if (isPaused) return
        if (!durationToShowAnswerFor().isPositive() || !isEnabled) return

        answerActionJob =
            scope.launch {
                delay(durationToShowAnswerFor())
                listener.onAutoAdvanceAction(answerAction())
            }
    }
}
