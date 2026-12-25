// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Intent
import android.view.View
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.common.android.AdaptionUtil
import com.ichi2.anki.settings.Prefs
import com.ichi2.testutils.assertNoActivityStarted
import com.ichi2.testutils.withPref
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Regression test for #23618: Send feedback crashed when no browser was enabled */
@RunWith(AndroidJUnit4::class)
class MoreMissingBrowserTest : RobolectricTest() {
    @Test
    fun `feedback without an enabled browser does not crash`() =
        withPref(Prefs::devBottomNavEnabled, true) {
            setIntroductionSlidesShown(true)
            val deckPicker = startActivityNormallyOpenCollectionWithIntent(DeckPicker::class.java, Intent())
            checkNotNull(deckPicker.binding.bottomNavigation).selectedItemId = R.id.nav_more
            advanceRobolectricLooper()

            AdaptionUtil.resetWebBrowserAvailabilityCacheForTests()
            assertFalse(AdaptionUtil.hasWebBrowser(deckPicker), "No browser should be available")
            val webIntent = Intent(Intent.ACTION_VIEW, AnkiDroidApp.feedbackUrl.toUri())
            assertNull(webIntent.resolveActivity(deckPicker.packageManager))

            val app = shadowOf(deckPicker.application)
            app.checkActivities(true)
            try {
                deckPicker.findViewById<View>(R.id.more_support_feedback).performClick()
                advanceRobolectricLooper()
                deckPicker.assertNoActivityStarted()
            } finally {
                app.checkActivities(false)
            }
        }
}
