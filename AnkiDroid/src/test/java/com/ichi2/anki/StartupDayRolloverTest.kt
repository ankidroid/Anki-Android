// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = StartupDayRolloverTest.AppWithPendingRollover::class)
class StartupDayRolloverTest : RobolectricTest() {
    @Test
    fun `setUp waits for the rollover job`() {
        val job = assertNotNull(ApplicationProvider.getApplicationContext<AnkiDroidApp>().startupDayRolloverJob)

        assertTrue(job.isCompleted, "the startup rollover job can still reach the collection queue")
    }

    class AppWithPendingRollover : AnkiDroidApp() {
        override fun onCreate() {
            super.onCreate()
            val scheduling = checkNotNull(startupDayRolloverJob)
            startupDayRolloverJob =
                CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.LAZY) { scheduling.join() }
        }
    }
}
