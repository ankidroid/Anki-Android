// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.widget.CheckBox
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.analytics.AnkiDroidCrashReportDialog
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
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.acra.ACRA
import org.acra.ErrorReporter
import org.acra.config.CoreConfigurationBuilder
import org.acra.config.DialogConfiguration
import org.acra.dialog.CrashReportDialogHelper
import org.acra.file.ReportLocator
import org.acra.interaction.DialogInteraction
import org.acra.scheduler.SchedulerStarter
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.test.assertEquals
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
    private var hasOriginalAutoReport = false
    private var originalAutoReport = false
    private val tempReportFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        val prefs = targetContext.sharedPrefs()
        hasOriginalReportMode = prefs.contains(FEEDBACK_REPORT_KEY)
        originalReportMode = prefs.getString(FEEDBACK_REPORT_KEY, null)
        hasOriginalAcraDisabled = prefs.contains(ACRA.PREF_DISABLE_ACRA)
        originalAcraDisabled = prefs.getBoolean(ACRA.PREF_DISABLE_ACRA, true)
        hasOriginalAutoReport = prefs.contains(PREF_AUTOREPORT_CHECKBOX)
        originalAutoReport = prefs.getBoolean(PREF_AUTOREPORT_CHECKBOX, false)

        CrashReportService.deleteLimiterData(targetContext)
        errorReporter = mockk(relaxed = true)
        mockkStatic(ACRA::class)
        every { ACRA.errorReporter } returns errorReporter
        every { ACRA.init(any<Application>(), any<CoreConfigurationBuilder>()) } just runs
        every { ACRA.isACRASenderServiceProcess() } returns false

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
            if (hasOriginalAutoReport) {
                putBoolean(PREF_AUTOREPORT_CHECKBOX, originalAutoReport)
            } else {
                remove(PREF_AUTOREPORT_CHECKBOX)
            }
        }
        unmockkConstructor(CrashReportDialogHelper::class)
        unmockkConstructor(SchedulerStarter::class)
        unmockkStatic(ACRA::class)
        unmockkObject(Analytics)
        Shadows.shadowOf(targetContext as Application).clearNextStartedActivities()
        tempReportFiles.forEach { it.delete() }
        tempReportFiles.clear()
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

    @Test
    fun `second manual report in same session still displays feedback dialog`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        val reportFile = File.createTempFile("test-report", ".stacktrace", targetContext.cacheDir)
        tempReportFiles.add(reportFile)
        val dialogEnabledDuringReports = mutableListOf<Boolean>()
        val launchedDialogComponents = mutableListOf<String?>()
        val shadowApp = Shadows.shadowOf(targetContext as Application)
        shadowApp.clearNextStartedActivities()
        every { errorReporter.handleException(any()) } answers {
            val config = CrashReportService.acraCoreConfigBuilder.build()
            dialogEnabledDuringReports.add(
                config.pluginConfigurations
                    .filterIsInstance<DialogConfiguration>()
                    .single()
                    .enabled(),
            )
            DialogInteraction().performInteraction(targetContext, config, reportFile)
            launchedDialogComponents.add(shadowApp.nextStartedActivity?.component?.className)
        }

        assertTrue(CrashReportService.sendReport(activity))
        assertTrue(CrashReportService.sendReport(activity))

        assertEquals(listOf(true, true), dialogEnabledDuringReports)
        assertEquals(
            listOf<String?>(
                AnkiDroidCrashReportDialog::class.java.name,
                AnkiDroidCrashReportDialog::class.java.name,
            ),
            launchedDialogComponents,
        )
    }

    @Test
    fun `first manual report displays dialog after switching from Always to Never`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ALWAYS)
        }
        CrashReportService.onPreferenceChanged(targetContext, FEEDBACK_REPORT_ALWAYS)

        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
        }
        CrashReportService.onPreferenceChanged(targetContext, FEEDBACK_REPORT_NEVER)

        var dialogEnabledDuringReport = false
        every { errorReporter.handleException(any()) } answers {
            dialogEnabledDuringReport = isDialogEnabledInConfig()
        }

        assertTrue(CrashReportService.sendReport(activity))
        assertTrue(dialogEnabledDuringReport, "Dialog should be enabled for manual report after Always -> Never switch")
        assertFalse(isDialogEnabledInConfig(), "Previous dialogEnabled state should be restored in finally")
    }

    @Test
    fun `confirming manual report in Never keeps preference as Never when checkbox is unchecked`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(PREF_AUTOREPORT_CHECKBOX, true)
        }
        mockCrashReportDialogHelper()

        launchCrashReportDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val checkbox = dialog.findViewById<CheckBox>(R.id.always_report)

        assertFalse(checkbox.isChecked, "Checkbox must start unchecked in Never mode regardless of stored value")

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        ShadowLooper.idleMainLooper()

        assertEquals(FEEDBACK_REPORT_NEVER, targetContext.sharedPrefs().getString(FEEDBACK_REPORT_KEY, null))
        assertFalse(targetContext.sharedPrefs().getBoolean(PREF_AUTOREPORT_CHECKBOX, true))
    }

    @Test
    fun `explicitly checking automatic reporting checkbox in Never opts into Always`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            remove(PREF_AUTOREPORT_CHECKBOX)
        }
        mockCrashReportDialogHelper()

        launchCrashReportDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val checkbox = dialog.findViewById<CheckBox>(R.id.always_report)

        assertFalse(checkbox.isChecked, "Checkbox must start unchecked when no value exists")
        checkbox.isChecked = true

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        ShadowLooper.idleMainLooper()

        assertEquals(FEEDBACK_REPORT_ALWAYS, targetContext.sharedPrefs().getString(FEEDBACK_REPORT_KEY, null))
        assertTrue(targetContext.sharedPrefs().getBoolean(PREF_AUTOREPORT_CHECKBOX, false))
    }

    @Test
    fun `confirming report in Ask defaults checkbox to unchecked and preserves Ask`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ASK)
            remove(PREF_AUTOREPORT_CHECKBOX)
        }
        mockCrashReportDialogHelper()

        launchCrashReportDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val checkbox = dialog.findViewById<CheckBox>(R.id.always_report)

        assertFalse(checkbox.isChecked)

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        ShadowLooper.idleMainLooper()

        assertEquals(FEEDBACK_REPORT_ASK, targetContext.sharedPrefs().getString(FEEDBACK_REPORT_KEY, null))
    }

    @Test
    fun `approved reports are retried on startup in Never mode without changing preference`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        createApprovedReport("approved-report.stacktrace")
        mockSchedulerStarter()

        initializeAcraCrashReporterForTesting(targetContext.applicationContext as Application)

        verify(exactly = 1) { anyConstructed<SchedulerStarter>().scheduleReports(null, false) }
        assertEquals(FEEDBACK_REPORT_NEVER, targetContext.sharedPrefs().getString(FEEDBACK_REPORT_KEY, null))
        assertTrue(targetContext.sharedPrefs().getBoolean(ACRA.PREF_DISABLE_ACRA, false))
    }

    @Test
    fun `unapproved reports are not scheduled or approved on startup in Never mode`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        val unapprovedReport = createUnapprovedReport("unapproved-report.stacktrace")
        mockSchedulerStarter()

        initializeAcraCrashReporterForTesting(targetContext.applicationContext as Application)

        verify(exactly = 0) { anyConstructed<SchedulerStarter>().scheduleReports(any(), any()) }
        assertTrue(unapprovedReport.exists(), "Unapproved report must remain unapproved")
        assertFalse(File(ReportLocator(targetContext).approvedFolder, unapprovedReport.name).exists())
    }

    @Test
    fun `no scheduling occurs on startup in Never mode when there are no approved reports`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        mockSchedulerStarter()

        initializeAcraCrashReporterForTesting(targetContext.applicationContext as Application)

        verify(exactly = 0) { anyConstructed<SchedulerStarter>().scheduleReports(any(), any()) }
    }

    @Test
    fun `sender service process does not schedule approved reports on startup`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        createApprovedReport("approved-report.stacktrace")
        every { ACRA.isACRASenderServiceProcess() } returns true
        mockSchedulerStarter()

        initializeAcraCrashReporterForTesting(targetContext.applicationContext as Application)

        verify(exactly = 0) { anyConstructed<SchedulerStarter>().scheduleReports(any(), any()) }
    }

    @Test
    fun `release-mode startup with Never initializes configuration builder when retrying approved reports`() {
        targetContext.sharedPrefs().edit {
            putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_NEVER)
            putBoolean(ACRA.PREF_DISABLE_ACRA, true)
        }
        resetAcraCoreConfigBuilderForTesting()
        try {
            assertFailsWith<UninitializedPropertyAccessException> {
                CrashReportService.acraCoreConfigBuilder
            }
            createApprovedReport("approved-report.stacktrace")
            mockSchedulerStarter()

            initializeAcraCrashReporterForTesting(
                targetContext.applicationContext as Application,
                isDebug = false,
            )

            verify(exactly = 1) { anyConstructed<SchedulerStarter>().scheduleReports(null, false) }
            assertFalse(
                CrashReportService.acraCoreConfigBuilder
                    .build()
                    .pluginConfigurations
                    .isEmpty(),
            )
        } finally {
            if (runCatching { CrashReportService.acraCoreConfigBuilder }.isFailure) {
                initializeAcraCrashReporterForTesting(
                    targetContext.applicationContext as Application,
                    isDebug = true,
                )
            }
        }
    }

    private fun createApprovedReport(name: String): File =
        File(ReportLocator(targetContext).approvedFolder, name)
            .apply {
                writeText("{}")
            }.also { tempReportFiles.add(it) }

    private fun createUnapprovedReport(name: String): File =
        File(ReportLocator(targetContext).unapprovedFolder, name)
            .apply {
                writeText("{}")
            }.also { tempReportFiles.add(it) }

    private fun mockSchedulerStarter() {
        mockkConstructor(SchedulerStarter::class)
        every { anyConstructed<SchedulerStarter>().scheduleReports(any(), any()) } just runs
    }

    private fun isDialogEnabledInConfig(): Boolean =
        CrashReportService.acraCoreConfigBuilder
            .build()
            .pluginConfigurations
            .filterIsInstance<DialogConfiguration>()
            .single()
            .enabled()

    private fun launchCrashReportDialog(): AnkiDroidCrashReportDialog {
        val reportFile = File.createTempFile("test-report", ".stacktrace", targetContext.cacheDir)
        tempReportFiles.add(reportFile)
        val intent =
            Intent(targetContext, AnkiDroidCrashReportDialog::class.java).apply {
                putExtra(DialogInteraction.EXTRA_REPORT_FILE, reportFile)
                putExtra(DialogInteraction.EXTRA_REPORT_CONFIG, CrashReportService.acraCoreConfigBuilder.build())
            }
        return Robolectric.buildActivity(AnkiDroidCrashReportDialog::class.java, intent).setup().get()
    }

    private fun mockCrashReportDialogHelper() {
        mockkConstructor(CrashReportDialogHelper::class)
        every { anyConstructed<CrashReportDialogHelper>().sendCrash(any(), any()) } just runs
        every { anyConstructed<CrashReportDialogHelper>().cancelReports() } just runs
    }

    companion object {
        private const val PREF_AUTOREPORT_CHECKBOX = "autoreportCheckboxValue"
    }
}
