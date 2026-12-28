// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.multiprofile

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.core.app.ApplicationProvider
import com.ichi2.anki.acraCoreConfigBuilder
import com.ichi2.anki.analytics.AnkiDroidUsageAnalytics
import com.ichi2.anki.common.crashreporting.CrashReportService
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_ALWAYS
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_ASK
import com.ichi2.anki.common.crashreporting.CrashReporter.Companion.FEEDBACK_REPORT_KEY
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.initializeAcraCrashReporter
import com.ichi2.anki.servicelayer.ThrowableFilterService
import com.ichi2.anki.setProductionACRAConfig
import com.ichi2.testutils.EmptyApplication
import com.ichi2.testutils.common.OS
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.acra.ACRA
import org.acra.ACRAConstants
import org.acra.ReportField
import org.acra.config.CoreConfiguration
import org.acra.config.CoreConfigurationBuilder
import org.acra.data.CrashReportData
import org.acra.data.CrashReportDataFactory
import org.acra.file.CrashReportPersister
import org.acra.file.ReportLocator
import org.acra.interaction.DialogInteraction
import org.acra.interaction.ToastInteraction
import org.acra.plugins.Plugin
import org.acra.plugins.PluginLoader
import org.acra.prefs.SharedPreferencesFactory
import org.acra.scheduler.DefaultSenderScheduler
import org.acra.sender.HttpSender
import org.acra.sender.SendingConductor
import org.acra.startup.StartupProcessor
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = EmptyApplication::class)
class DefaultProfileCrashReportAskModeTest {
    private val originalHandler = Thread.getDefaultUncaughtExceptionHandler()

    @After
    fun tearDown() {
        unmockkAll()
        Thread.setDefaultUncaughtExceptionHandler(originalHandler)
    }

    @Test
    fun `Always to Ask does not send a deferred report`() {
        assumeFalse("ACRA's report file names contain ':', which Windows doesn't allow", OS.WINDOWS.isRunning())
        val application = ApplicationProvider.getApplicationContext<Application>()
        val profile = ProfileContextWrapper.create(application, ProfileId.DEFAULT, application.dataDir)
        val profileApplication = Application()
        ReflectionHelpers.callInstanceMethod<Void>(profileApplication, "attach", ClassParameter.from(Context::class.java, profile))
        mockkConstructor(CrashReportDataFactory::class)
        every { anyConstructed<CrashReportDataFactory>().collectStartUp() } returns Unit
        mockkStatic(ACRA::class)
        every { ACRA.init(any<Application>(), any<CoreConfigurationBuilder>(), any()) } returns Unit
        mockkConstructor(ToastInteraction::class)
        every { anyConstructed<ToastInteraction>().performInteraction(any(), any(), any()) } returns true
        mockkConstructor(DialogInteraction::class)
        every { anyConstructed<DialogInteraction>().performInteraction(any(), any(), any()) } returns false
        mockkConstructor(DefaultSenderScheduler::class)
        every { anyConstructed<DefaultSenderScheduler>().scheduleReportSending(any()) } returns Unit
        mockkConstructor(HttpSender::class)
        every { anyConstructed<HttpSender>().send(any(), any(), any()) } returns Unit
        mockkObject(AnkiDroidUsageAnalytics)
        every { AnkiDroidUsageAnalytics.reinitialize(any()) } returns Unit
        mockkObject(ThrowableFilterService)
        every { ThrowableFilterService.reInitialize() } returns Unit
        with(profileApplication) { initializeAcraCrashReporter() }
        profile.sharedPrefs().edit(commit = true) { putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ALWAYS) }
        setProductionACRAConfig(profile.sharedPrefs())
        val config = CrashReportService.acraCoreConfigBuilder.build()
        val version = PackageInfoCompat.getLongVersionCode(application.packageManager.getPackageInfo(application.packageName, 0))
        for (context in listOf(application, profile)) {
            SharedPreferencesFactory(context, config).create().edit(commit = true) { putLong(ACRA.PREF_LAST_VERSION_NR, version) }
        }
        // A report deferred in Ask can outlive Always's first scan, which skips files younger than a minute.
        val timestamp = SimpleDateFormat(ACRAConstants.DATE_TIME_FORMAT_STRING, Locale.ENGLISH).format(Date(0))
        val report = File(ReportLocator(profile).unapprovedFolder, timestamp + ACRAConstants.REPORTFILE_EXTENSION)
        CrashReportPersister().store(
            CrashReportData().apply {
                put(ReportField.APP_VERSION_CODE, version)
                put(ReportField.USER_CRASH_DATE, timestamp)
            },
            report,
        )
        val workers = mutableListOf<StartupThreadTracker>()
        every { ACRA.init(any<Application>(), any<CoreConfigurationBuilder>(), any()) } answers {
            val builder = secondArg<CoreConfigurationBuilder>()
            val tracker = StartupThreadTracker(builder.build().pluginLoader)
            builder.withPluginLoader(tracker)
            workers.add(tracker)
            callOriginal()
        }

        profile.sharedPrefs().edit(commit = true) { putString(FEEDBACK_REPORT_KEY, FEEDBACK_REPORT_ASK) }
        CrashReportService.onPreferenceChanged(profile, FEEDBACK_REPORT_ASK)
        shadowOf(Looper.getMainLooper()).idle()
        for (tracker in workers) {
            assertTrue(tracker.started.await(10, TimeUnit.SECONDS), "Startup worker did not start")
            tracker.worker.join(10_000)
            assertFalse(tracker.worker.isAlive, "Startup worker did not finish")
        }
        val senderConfig = CrashReportService.acraCoreConfigBuilder.withSendReportsInDevMode(true).build()
        SendingConductor(application, senderConfig).sendReports(false, Bundle())

        verify(exactly = 0) { anyConstructed<HttpSender>().send(any(), any(), any()) }
    }

    private class StartupThreadTracker(
        private val delegate: PluginLoader,
    ) : PluginLoader by delegate {
        val started = CountDownLatch(1)
        lateinit var worker: Thread

        override fun <T : Plugin> loadEnabled(
            config: CoreConfiguration,
            clazz: Class<T>,
        ): List<T> {
            if (clazz == StartupProcessor::class.java) {
                worker = Thread.currentThread()
                started.countDown()
            }
            return delegate.loadEnabled(config, clazz)
        }
    }
}
