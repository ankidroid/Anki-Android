// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.servicelayer

import android.content.Context
import android.content.ContextWrapper
import android.os.Environment
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.AnkiDroidApp
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper.PREF_COLLECTION_PATH
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(AndroidJUnit4::class)
class UnmountedCardReinstallHeuristicTest : RobolectricTest() {
    @Test
    fun `an unmounted SD card is not a lost collection`() {
        val app = AnkiDroidApp.instance
        val card = tempFolder.newFolder("secondary-card")
        val cardFiles = File(card, "Android/data/${app.packageName}/files")
        var cardIsMounted = true
        val context =
            object : ContextWrapper(app.baseContext) {
                override fun getApplicationContext(): Context? = null

                override fun getExternalFilesDirs(type: String?): Array<File> {
                    val primaryFiles = super.getExternalFilesDirs(type)
                    return if (cardIsMounted) primaryFiles + cardFiles else primaryFiles
                }
            }
        val directory = File(cardFiles, "AnkiDroid").apply { mkdirs() }
        context.sharedPrefs().edit(commit = true) { putString(PREF_COLLECTION_PATH, directory.absolutePath) }
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        ShadowEnvironment.setExternalStorageState(card, Environment.MEDIA_MOUNTED)
        ShadowEnvironment.setIsExternalStorageLegacy(false)
        assertFalse(ScopedStorageService.collectionWasMadeInaccessibleAfterUninstall(context))

        cardIsMounted = false
        ShadowEnvironment.setExternalStorageState(card, Environment.MEDIA_UNMOUNTED)

        assertEquals(Environment.MEDIA_MOUNTED, Environment.getExternalStorageState())
        assertFalse(ScopedStorageService.collectionWasMadeInaccessibleAfterUninstall(context))
    }
}
