// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class HelpLinksLanguageTest {
    private val app: AnkiDroidApp
        get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "ja-rJP")
    fun `feedback follows a Japanese system language`() {
        assertEquals(app.getString(R.string.link_help_ja), AnkiDroidApp.feedbackUrl)
    }

    @Test
    @Config(sdk = [32])
    fun `feedback is Chinese when Simplified Chinese is selected`() =
        withAppLanguage("zh-CN") {
            assertEquals(app.getString(R.string.link_help_zh), AnkiDroidApp.feedbackUrl)
        }

    @Test
    @Config(qualifiers = "ja-rJP")
    fun `manual follows a Japanese system language`() {
        assertEquals(app.getString(R.string.link_manual_ja), AnkiDroidApp.manualUrl)
    }

    @Test
    @Config(sdk = [32])
    fun `manual is Chinese when Simplified Chinese is selected`() =
        withAppLanguage("zh-CN") {
            assertEquals(app.getString(R.string.link_manual_zh), AnkiDroidApp.manualUrl)
        }

    private fun withAppLanguage(
        tag: String,
        block: () -> Unit,
    ) {
        val previous = AppCompatDelegate.getApplicationLocales()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        try {
            block()
        } finally {
            AppCompatDelegate.setApplicationLocales(previous)
        }
    }
}
