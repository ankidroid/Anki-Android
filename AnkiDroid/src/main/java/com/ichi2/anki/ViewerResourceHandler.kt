// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.core.graphics.createBitmap
import com.ichi2.anki.common.annotations.NeedsTest
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.utils.AssetHelper.guessMimeType
import com.ichi2.utils.withFileNameSafe
import org.aomedia.avif.android.AvifDecoder
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

private const val RANGE_HEADER = "Range"
private const val MATHJAX_PATH_PREFIX = "/_anki/js/vendor/mathjax/"

/** 64MB as a bitmap. Converting a larger AVIF risks an [OutOfMemoryError] */
private const val MAX_AVIF_PIXELS = 16_000_000L

class ViewerResourceHandler(
    context: Context,
) {
    private val assetManager = context.assets
    private val mediaDir = CollectionHelper.getMediaDirectory(context)

    fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val path = url.path

        if (request.method != "GET" || path == null) {
            return null
        }
        if (path == "/favicon.ico") {
            return WebResourceResponse(null, null, ByteArrayInputStream(ByteArray(0)))
        }

        try {
            if (path == "/_anki/js/mathjax.js") {
                return WebResourceResponse(guessMimeType(path), null, assetManager.open("backend/js/mathjax.js"))
            }
            if (path.startsWith(MATHJAX_PATH_PREFIX)) {
                // Asset names use forward slashes, including when tests run on Windows.
                val mathjaxAssetPath = "backend/js/vendor/mathjax/${path.removePrefix(MATHJAX_PATH_PREFIX)}"
                val inputStream = assetManager.open(mathjaxAssetPath)
                return WebResourceResponse(guessMimeType(path), null, inputStream)
            }

            val file = mediaDir.withFileNameSafe(path)
            if (!file.exists()) {
                return null
            }
            request.requestHeaders[RANGE_HEADER]?.let { range ->
                return handlePartialContent(file, range)
            }
            // Some WebViews (e.g. Onyx Boox) are built without AVIF support, and do not 'Accept' it
            val acceptsAvif = request.requestHeaders["Accept"]?.contains("image/avif") ?: true
            if (!acceptsAvif && path.endsWith(".avif", ignoreCase = true)) {
                try {
                    avifToPng(file)?.let { return it }
                } catch (e: Error) {
                    // e.g. OutOfMemoryError, or the native library could not be loaded
                    Timber.w(e, "AVIF conversion failed")
                }
            }
            val inputStream = FileInputStream(file)
            val mimeType = guessMimeType(path)
            return WebResourceResponse(mimeType, null, inputStream)
        } catch (e: SecurityException) {
            Timber.w("Path traversal attempt blocked")
            return null
        } catch (e: Exception) {
            Timber.d("File not found")
            return null
        }
    }

    /** @return [file] as a PNG, or `null` if it is too large or could not be decoded */
    private fun avifToPng(file: File): WebResourceResponse? {
        val bytes = file.readBytes()
        // the decoder requires a direct buffer
        val data = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        val info = AvifDecoder.Info()
        if (!AvifDecoder.getInfo(data, bytes.size, info)) return null
        if (info.width.toLong() * info.height > MAX_AVIF_PIXELS) return null
        val bitmap = createBitmap(info.width, info.height)
        if (!AvifDecoder.decode(data, bytes.size, bitmap)) return null
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return WebResourceResponse("image/png", null, ByteArrayInputStream(png.toByteArray()))
    }

    @NeedsTest("seeking audio - 16513")
    private fun handlePartialContent(
        file: File,
        range: String,
    ): WebResourceResponse {
        val rangeHeader = RangeHeader.from(range, defaultEnd = file.length() - 1)

        val mimeType = guessMimeType(file.path)
        val (start, end) = rangeHeader
        val responseHeaders =
            mapOf(
                "Content-Range" to "bytes $start-$end/${file.length()}",
                "Accept-Ranges" to "bytes",
            )
        // WARN: WebResourceResponse appears to handle truncating the stream internally

        // sending a truncated stream caused:
        // -> `net::ERR_FAILED`

        // returning a 'full' input stream with the provided header
        // returns a 'correct' Content-Length (example below)
        //
        // Content-Range: bytes 2916352-2931180/2931181
        // Content-Length: 14829
        // The above needs more investigation
        val fileStream = FileInputStream(file)
        return WebResourceResponse(
            mimeType,
            null,
            206,
            "Partial Content",
            responseHeaders,
            fileStream,
        )
    }
}

/**
 * Handles the "range" header in a HTTP Request
 */
data class RangeHeader(
    val start: Long,
    val end: Long,
) {
    companion object {
        fun from(
            range: String,
            defaultEnd: Long,
        ): RangeHeader {
            val numbers = range.substring("bytes=".length).split('-')
            val unspecifiedEnd = numbers.getOrNull(1).isNullOrEmpty()
            return RangeHeader(
                start = numbers[0].toLong(),
                end = if (unspecifiedEnd) defaultEnd else numbers[1].toLong(),
            )
        }
    }
}
