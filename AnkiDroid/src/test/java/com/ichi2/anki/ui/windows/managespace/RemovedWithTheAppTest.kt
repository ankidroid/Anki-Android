// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.ui.windows.managespace

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class RemovedWithTheAppTest : RobolectricTest() {
    private val missingCard by lazy { File(tempFolder.root, "missing-card") }

    private fun onMissingCard(path: String) = File(missingCard, path)

    @Test
    fun `app folders on a missing card go with the app`() {
        val packageName = targetContext.packageName
        for (type in listOf("data", "media", "obb")) {
            val folder = onMissingCard("Android/$type/$packageName/AnkiDroid")
            assertTrue(folder.isInsideDirectoriesRemovedWithTheApp(targetContext), folder.path)
        }
    }

    @Test
    fun `other folders on a missing card stay`() {
        val packageName = targetContext.packageName
        for (path in listOf("AnkiDroid", "Android/data/com.example/AnkiDroid", "Download/$packageName")) {
            val folder = onMissingCard(path)
            assertFalse(folder.isInsideDirectoriesRemovedWithTheApp(targetContext), folder.path)
        }
    }
}
