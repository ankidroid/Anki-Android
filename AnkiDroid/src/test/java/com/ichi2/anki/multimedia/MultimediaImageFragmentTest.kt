// SPDX-License-Identifier: GPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Ashish Yadav <mailtoashish693@gmail.com>

package com.ichi2.anki.multimedia

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.fragment.app.commitNow
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.multimedia.MultimediaActivity.Companion.EXTRA_FRAGMENT_ARGS
import com.ichi2.anki.multimedia.MultimediaActivity.Companion.EXTRA_MEDIA_OPTIONS
import com.ichi2.anki.multimediacard.fields.ImageField
import com.ichi2.anki.multimediacard.impl.MultimediaEditableNote
import com.ichi2.anki.workarounds.SafeWebViewLayout
import com.ichi2.testutils.ShadowFileProviderPathStrategy
import com.ichi2.testutils.launchFragmentInContainer
import com.ichi2.testutils.withFragment
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * URI resolution for picked/shared images, and [SafeWebViewLayout] lifecycle regression (issue 21952).
 * [SafeWebViewLayout.onRenderProcessGone] requires API 26+; Robolectric's default SDK (targetSdk) satisfies that.
 */
@RunWith(AndroidJUnit4::class)
class MultimediaImageFragmentTest : RobolectricTest() {
    @Test
    fun `file uri into app-private storage is rejected`() =
        withImageFragment {
            @SuppressLint("SdCardPath")
            val collection = File("/data/data/com.ichi2.anki/files/AnkiDroid/collection.anki2")
            assertThat(resolveUriToFile(Uri.fromFile(collection)), nullValue())
        }

    @Test
    fun `file uri escaping the cache via traversal is rejected`() =
        withImageFragment {
            val escape = File(targetContext.cacheDir, "temp-photos/../../files/AnkiDroid/collection.anki2")
            assertThat(resolveUriToFile(Uri.fromFile(escape)), nullValue())
        }

    @Test
    fun `file uri for internalized media is resolved`() =
        withImageFragment {
            val cached = File(targetContext.cacheDir, "temp-photos/internalized.jpg")
            assertThat(resolveUriToFile(Uri.fromFile(cached)), notNullValue())
        }

    @Test
    fun `file uri for a shared image staged in the cache is resolved`() =
        withImageFragment {
            val shared = File(targetContext.cacheDir, "PXL_20260527_043648181.jpg")
            assertThat(resolveUriToFile(Uri.fromFile(shared)), notNullValue())
        }

    @Test
    fun `a picked file uri is not trusted`() {
        val intent = Intent().setData(Uri.fromFile(File("/storage/emulated/0/secret.txt")))
        assertThat(PickedImage(intent).trustedUri, nullValue())
    }

    @Test
    fun `a picked content uri is trusted`() {
        val content = "content://media/external/images/media/1".toUri()
        assertThat(PickedImage(Intent().setData(content)).trustedUri, equalTo(content))
    }

    @Test
    fun `onRenderProcessGone after view is destroyed cleans up the dead WebView - issue 21952`() =
        withImageFragment {
            val layout = binding.multimediaWebView
            val webView = layout.getChildAt(0) as WebView
            parentFragmentManager.commitNow { detach(this@withImageFragment) }
            assertThat(view, nullValue())

            layout.onRenderProcessGone(webView)

            assertThat("the dead WebView is destroyed", shadowOf(webView).wasDestroyCalled(), equalTo(true))
            assertThat("the dead WebView is removed from its parent", webView.parent, nullValue())
            assertThat("no replacement WebView is created", layout.childCount, equalTo(0))

            layout.destroy()
        }

    @Test
    @Config(shadows = [ShadowFileProviderPathStrategy::class])
    fun `previewing an SVG image loads HTML img via FileProvider instead of raw SVG`() {
        clearFileProviderRoots()
        try {
            val svgSource =
                File(targetContext.cacheDir, "source.svg").apply {
                    writeText(
                        """
                        <svg
                        xmlns="http://www.w3.org/2000/svg"
                        width="100"
                        height="100">
                          <rect width="100" height="100" fill="#17A1E5"/>
                        </svg>
                        """.trimIndent(),
                    )
                }
            val svgUri =
                EditorResultProvider.register().result(
                    svgSource,
                    displayName = "diagram.svg",
                    mimeType = "image/svg+xml",
                )
            assertThat(targetContext.contentResolver.getType(svgUri), equalTo("image/svg+xml"))

            val field = ImageField()
            val note =
                MultimediaEditableNote().apply {
                    setNumFields(1)
                    setField(0, field)
                    freezeInitialFieldValues()
                }
            val argsFile =
                MultimediaArgsStorage.create(targetContext).save(
                    MultimediaActivityExtra(0, field, note, svgUri.toString()),
                )

            launchFragmentInContainer<MultimediaImageFragment>(
                Bundle().apply {
                    putSerializable(EXTRA_FRAGMENT_ARGS, argsFile)
                    putSerializable(EXTRA_MEDIA_OPTIONS, MultimediaImageFragment.ImageOptions.GALLERY)
                },
            ).use { scenario ->
                scenario.withFragment {
                    advanceRobolectricLooper()
                    val webView = binding.multimediaWebView.getChildAt(0) as WebView
                    val lastLoad = shadowOf(webView).lastLoadDataWithBaseURL
                    assertThat("SVG preview should load as HTML, not raw image/svg+xml", lastLoad.mimeType, equalTo("text/html"))

                    val internalized = requireNotNull(viewModel.currentMultimediaPath.value)
                    assertThat(internalized.extension, equalTo("svg"))
                    val expectedContentUri =
                        FileProvider.getUriForFile(
                            targetContext,
                            "${targetContext.packageName}.apkgfileprovider",
                            internalized,
                        )
                    assertThat(lastLoad.data, containsString("""<img src="$expectedContentUri""""))
                }
            }
        } finally {
            clearFileProviderRoots()
        }
    }

    private fun withImageFragment(block: MultimediaImageFragment.() -> Unit) =
        launchFragmentInContainer<MultimediaImageFragment>(
            Bundle().apply { putSerializable(EXTRA_MEDIA_OPTIONS, MultimediaImageFragment.ImageOptions.GALLERY) },
        ).use { it.withFragment(block) }
}
