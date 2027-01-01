// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.preferences

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.settings.Prefs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertTrue
import com.ichi2.anki.common.android.R as CommonR

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w640dp-h220dp-land")
class AnswerButtonsCompactWindowTest : RobolectricTest() {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun `answer button switch remains usable in a short window with large text`() {
        RuntimeEnvironment.setFontScale(2f)
        Prefs.isNewStudyScreenEnabled = true
        Prefs.showAnswerButtons = false
        val intent = PreferencesActivity.getIntent(targetContext, AnswerButtonsSettingsFragment::class)
        val controller =
            Robolectric
                .buildActivity(PreferencesActivity::class.java, intent)
                .create()
                .start()
                .resume()
                .visible()
        saveControllerForCleanup(controller)
        advanceRobolectricLooper()

        composeRule
            .onNodeWithText(targetContext.getString(CommonR.string.show_answer_buttons))
            .performScrollTo()
            .assertIsDisplayed()
            .performTouchInput { click() }
        assertTrue(Prefs.showAnswerButtons)
    }
}
