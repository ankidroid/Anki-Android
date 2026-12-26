// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.tests.InstrumentedTest
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Requires a device: the AVIF decoder is a native library */
@RunWith(AndroidJUnit4::class)
class ViewerResourceHandlerAvifTest : InstrumentedTest() {
    @Test
    fun avifIsConvertedToPngIfTheWebViewDoesNotSupportIt() =
        withResponseTo("image.avif") { response ->
            assertEquals("image/png", response.mimeType)
            val bitmap = assertNotNull(BitmapFactory.decodeStream(response.data))
            assertEquals(64 to 64, bitmap.width to bitmap.height)
        }

    @Test
    fun avifIsNotConvertedIfTheWebViewSupportsIt() =
        withResponseTo("image.avif", accept = "image/avif,image/webp,*/*;q=0.8") { response ->
            assertEquals("image/avif", response.mimeType)
        }

    @Test
    fun largeAvifIsNotConverted() =
        withResponseTo("image-5000x5000.avif") { response ->
            assertEquals("image/avif", response.mimeType)
        }

    private fun withResponseTo(
        asset: String,
        accept: String = "image/webp,*/*;q=0.8",
        block: (WebResourceResponse) -> Unit,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File(CollectionHelper.getMediaDirectory(context).apply { mkdirs() }, "avif-conversion-test.avif")
        try {
            instrumentation.context.assets.open(asset).use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            block(assertNotNull(ViewerResourceHandler(context).shouldInterceptRequest(AvifRequest(file.name, accept))))
        } finally {
            file.delete()
        }
    }

    private class AvifRequest(
        private val fileName: String,
        private val accept: String,
    ) : WebResourceRequest {
        override fun getUrl(): Uri = "https://localhost/$fileName".toUri()

        override fun getMethod() = "GET"

        override fun getRequestHeaders() = mapOf("Accept" to accept)

        override fun isForMainFrame() = false

        override fun isRedirect() = false

        override fun hasGesture() = false
    }
}
