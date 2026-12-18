// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.utils

import android.app.Application
import android.os.Looper
import android.util.AndroidRuntimeException
import android.webkit.WebSettings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests [startUpWebView] under Robolectric.
 */
@RunWith(AndroidJUnit4::class)
class StartUpWebViewRobolectricTest {
    private sealed interface Outcome {
        data class Success(
            val looper: Looper?,
        ) : Outcome

        data class Failure(
            val error: Throwable,
            val looper: Looper?,
        ) : Outcome
    }

    @Before
    fun setUp() {
        // In Robolectric, WebViewCompat.startUpWebView falls back to WebSettings.getDefaultUserAgent
        // on the background executor.
        mockkStatic(WebSettings::class)
    }

    @After
    fun tearDown() {
        unmockkStatic(WebSettings::class)
    }

    @Test
    fun `startup success is reported to onSuccess on main thread`() {
        every { WebSettings.getDefaultUserAgent(any()) } returns "test-user-agent"

        val outcomes = runStartUpWebView()

        assertEquals(listOf(Outcome.Success(Looper.getMainLooper())), outcomes)
    }

    @Test
    fun `startup failure on the background thread is reported to onFailure on main thread`() {
        val expected = AndroidRuntimeException("WebView failed to load")
        every { WebSettings.getDefaultUserAgent(any()) } throws expected

        val outcomes = runStartUpWebView()

        assertEquals(listOf(Outcome.Failure(expected, Looper.getMainLooper())), outcomes)
    }

    private fun runStartUpWebView(): List<Outcome> {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        val uncaught = AtomicReference<Throwable?>(null)
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.set(e) }
        try {
            // List so we can verify there is only 1 outcome.
            // CopyOnWriteArrayList so it has concurrency safe writing.
            val outcomes = CopyOnWriteArrayList<Outcome>()

            with(ApplicationProvider.getApplicationContext<Application>()) {
                startUpWebView(
                    onSuccess = { outcomes.add(Outcome.Success(Looper.myLooper())) },
                    onFailure = { outcomes.add(Outcome.Failure(it, Looper.myLooper())) },
                )
            }

            val deadline = System.currentTimeMillis() + 5_000
            while (outcomes.isEmpty() && uncaught.get() == null && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(uncaught.get(), "startup exception escaped on the background thread")
            assertTrue(outcomes.isNotEmpty(), "startUpWebView did not complete within 5s")
            return outcomes
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }
}
