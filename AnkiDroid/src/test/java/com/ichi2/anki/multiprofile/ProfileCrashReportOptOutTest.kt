// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.multiprofile

import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.core.app.ApplicationProvider
import com.ichi2.anki.acraCoreConfigBuilder
import com.ichi2.anki.analytics.AnalyticsExceptionHandler
import com.ichi2.anki.analytics.AnkiDroidUsageAnalytics
import com.ichi2.anki.common.crashreporting.CrashReportService
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_ALWAYS
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_ASK
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_KEY
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_NEVER
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.initializeAcraCrashReporter
import com.ichi2.anki.servicelayer.ThrowableFilterService
import com.ichi2.anki.setProductionACRAConfig
import com.ichi2.testutils.EmptyApplication
import com.ichi2.testutils.common.OS
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.acra.ACRAConstants
import org.acra.ErrorReporter
import org.acra.ReportField
import org.acra.builder.ReportExecutor
import org.acra.data.CrashReportData
import org.acra.data.CrashReportDataFactory
import org.acra.interaction.ToastInteraction
import org.acra.scheduler.DefaultSenderScheduler
import org.acra.sender.HttpSender
import org.acra.sender.SendingConductor
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = EmptyApplication::class)
class ProfileCrashReportOptOutTest {
    private val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
    private val originalFilterParent = ThrowableFilterService.originalUncaughtExceptionHandler
    private val crashHandled = CountDownLatch(1)
    private lateinit var application: Application
    private lateinit var profile: Context

    @Before
    fun setUp() {
        assumeFalse("ACRA's report file names contain ':', which Windows doesn't allow", OS.WINDOWS.isRunning())
        application = ApplicationProvider.getApplicationContext()
        profile = ProfileContextWrapper.create(application, ProfileId("p_work"), File(application.dataDir, "p_work"))
        val profileApplication = Application()
        ReflectionHelpers.callInstanceMethod<Void>(profileApplication, "attach", ClassParameter.from(Context::class.java, profile))
        mockkConstructor(ReportExecutor::class)
        every { anyConstructed<ReportExecutor>().execute(any()) } answers {
            try {
                callOriginal()
            } finally {
                crashHandled.countDown()
            }
        }
        val data =
            CrashReportData().apply {
                put(ReportField.STACK_TRACE, "java.lang.IllegalStateException: crash after opting out")
                put(ReportField.USER_CRASH_DATE, SimpleDateFormat(ACRAConstants.DATE_TIME_FORMAT_STRING, Locale.ENGLISH).format(Date()))
                put(ReportField.FILE_PATH, profile.filesDir.absolutePath)
                put(
                    ReportField.APP_VERSION_CODE,
                    PackageInfoCompat.getLongVersionCode(application.packageManager.getPackageInfo(application.packageName, 0)),
                )
            }
        mockkConstructor(CrashReportDataFactory::class)
        every { anyConstructed<CrashReportDataFactory>().createCrashData(any()) } returns data
        every { anyConstructed<CrashReportDataFactory>().collectStartUp() } returns Unit
        mockkConstructor(ToastInteraction::class)
        every { anyConstructed<ToastInteraction>().performInteraction(any(), any(), any()) } returns true
        mockkConstructor(DefaultSenderScheduler::class)
        every { anyConstructed<DefaultSenderScheduler>().scheduleReportSending(any()) } returns Unit
        mockkObject(AnkiDroidUsageAnalytics)
        every { AnkiDroidUsageAnalytics.reinitialize(any()) } returns Unit
        mockkConstructor(HttpSender::class)
        every { anyConstructed<HttpSender>().send(any(), any(), any()) } returns Unit
        with(profileApplication) { initializeAcraCrashReporter() }
        profile.sharedPrefs().edit(commit = true) { putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ALWAYS) }
        setProductionACRAConfig(profile.sharedPrefs())
        AnalyticsExceptionHandler.install { _, _ -> }
        ThrowableFilterService.initialize()
    }

    @After
    fun tearDown() {
        unmockkAll()
        Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        ThrowableFilterService.originalUncaughtExceptionHandler = originalFilterParent
    }

    @Test
    fun `Never after Always stops a fatal crash report`() {
        chooseReportingMode(FEEDBACK_REPORT_NEVER)

        crashAndSendReports()

        verify(exactly = 0) { anyConstructed<HttpSender>().send(any(), any(), any()) }
    }

    @Test
    fun `Never after Always then Ask stops a fatal crash report`() {
        chooseReportingMode(FEEDBACK_REPORT_ASK)
        chooseReportingMode(FEEDBACK_REPORT_NEVER)

        crashAndSendReports()

        verify(exactly = 0) { anyConstructed<HttpSender>().send(any(), any(), any()) }
    }

    private fun chooseReportingMode(mode: String) {
        profile.sharedPrefs().edit(commit = true) { putString(FEEDBACK_REPORT_KEY, mode) }
        CrashReportService.onPreferenceChanged(profile, mode)
    }

    private fun crashAndSendReports() {
        val analytics = ThrowableFilterService.originalUncaughtExceptionHandler as AnalyticsExceptionHandler
        (analytics.originalHandler as ErrorReporter).handleException(IllegalStateException("crash after opting out"))
        assertTrue(crashHandled.await(10, TimeUnit.SECONDS), "Crash worker did not finish")
        val senderConfig = CrashReportService.acraCoreConfigBuilder.withSendReportsInDevMode(true).build()
        SendingConductor(application, senderConfig).sendReports(false, Bundle())
    }
}
