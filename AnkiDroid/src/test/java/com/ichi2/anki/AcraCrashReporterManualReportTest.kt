// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.common.analytics.Analytics
import com.ichi2.anki.common.crashreporting.CrashReportService
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_ALWAYS
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_ASK
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_KEY
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_NEVER
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.exception.UserSubmittedException
import com.ichi2.testutils.AndroidTest
import com.ichi2.testutils.targetContext
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.acra.ACRA
import org.acra.ErrorReporter
import org.acra.config.CoreConfigurationBuilder
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class AcraCrashReporterManualReportTest : AndroidTest {
    private lateinit var errorReporter: ErrorReporter
    private lateinit var activity: AnkiActivity
    private var hasOriginalReportMode = false
    private var originalReportMode: String? = null
    private var hasOriginalAcraDisabled = false
    private var originalAcraDisabled = true

    @Before
    fun setUp() {
        val prefs = targetContext.sharedPrefs()
        hasOriginalReportMode = prefs.contains(FEEDBACK_REPORT_KEY)
        originalReportMode = prefs.getString(FEEDBACK_REPORT_KEY, null)
        hasOriginalAcraDisabled = prefs.contains(ACRA.PREF_DISABLE_ACRA)
        originalAcraDisabled = prefs.getBoolean(ACRA.PREF_DISABLE_ACRA, true)

        CrashReportService.deleteLimiterData(targetContext)
        errorReporter = mockk(relaxed = true)
        mockkStatic(ACRA::class)
        every { ACRA.errorReporter } returns errorReporter
        every { ACRA.init(any<Application>(), any<CoreConfigurationBuilder>()) } just runs

        mockkObject(Analytics)
        every { Analytics.sendAnalyticsException(any(), any()) } just runs

        activity =
            mockk(relaxed = true) {
                every { applicationContext } returns targetContext
                every { packageName } returns targetContext.packageName
                every { getSharedPreferences(any(), Context.MODE_PRIVATE) } answers {
                    targetContext.getSharedPreferences(firstArg(), Context.MODE_PRIVATE)
                }
                every { filesDir } returns targetContext.filesDir
            }
    }

    @After
    fun tearDown() {
        targetContext.sharedPrefs().edit {
            if (hasOriginalReportMode) {
                putString(FEEDBACK_REPORT_KEY, originalReportMode)
            } else {
                remove(FEEDBACK_REPORT_KEY)
            }
            if (hasOriginalAcraDisabled) {
                putBoolean(ACRA.PREF_DISABLE_ACRA, originalAcraDisabled)
            } else {
                remove(ACRA.PREF_DISABLE_ACRA)
            }
        }
        unmockkStatic(ACRA::class)
        unmockkObject(Analytics)
        CrashReportService.deleteLimiterData(targetContext)
    }

    @Test
    fun `manual report is sent via ACRA when reporting preference is Never`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }

        val wasReportSent = CrashReportService.sendReport(activity)

        assertTrue(wasReportSent, "sendReport should return true when report is sent")
        verify(exactly = 1) { errorReporter.handleException(ofType<UserSubmittedException>()) }
        assertTrue(
            targetContext.sharedPrefs().getBoolean(ACRA.PREF_DISABLE_ACRA, false),
            "ACRA should remain disabled for automatic reporting after manual report",
        )
    }

    @Test
    fun `manual report is sent via ACRA when reporting preference is Ask`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ASK)
            putBoolean(ACRA.PREF_DISABLE_ACRA, false)
        }

        val wasReportSent = CrashReportService.sendReport(activity)

        assertTrue(wasReportSent)
        verify(exactly = 1) { errorReporter.handleException(ofType<UserSubmittedException>()) }
    }

    @Test
    fun `manual report is sent via ACRA when reporting preference is Always`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ALWAYS)
            putBoolean(ACRA.PREF_DISABLE_ACRA, false)
        }

        val wasReportSent = CrashReportService.sendReport(activity)

        assertTrue(wasReportSent)
        verify(exactly = 1) { errorReporter.handleException(ofType<UserSubmittedException>()) }
    }

    @Test
    fun `automatic exception report is not sent via ACRA when reporting preference is Never`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }

        CrashReportService.sendExceptionReport(
            IllegalStateException("automatic error"),
            "AcraCrashReporterManualReportTest",
        )

        verify(exactly = 0) { errorReporter.handleException(any()) }
    }

    @Test
    fun `manual report restores ACRA disabled preference when handleException throws`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        every { errorReporter.handleException(any()) } throws RuntimeException("ACRA failure")

        assertFailsWith<RuntimeException> {
            CrashReportService.sendReport(activity)
        }

        assertTrue(
            targetContext.sharedPrefs().getBoolean(ACRA.PREF_DISABLE_ACRA, false),
            "ACRA disabled preference should be restored even if handleException throws",
        )
    }

    @Test
    fun `manual report keeps ACRA disabled preference absent when it was originally absent`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            remove(ACRA.PREF_DISABLE_ACRA)
        }

        val wasReportSent = CrashReportService.sendReport(activity)

        assertTrue(wasReportSent, "sendReport should return true when report is sent")
        assertFalse(
            targetContext.sharedPrefs().contains(ACRA.PREF_DISABLE_ACRA),
            "ACRA disabled preference should remain absent if it was not originally set",
        )
    }
}
