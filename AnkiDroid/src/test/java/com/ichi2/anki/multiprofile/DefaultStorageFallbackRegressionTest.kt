// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.multiprofile

import android.content.Context
import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.AnkiDroidApp
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.StoragePermissionSet
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.common.storage.CollectionHelper.PREF_COLLECTION_PATH
import com.ichi2.anki.exception.StorageAccessException
import com.ichi2.anki.selectStoragePermissions
import com.ichi2.anki.startup.getDefaultAnkiDroidDirectory
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(AndroidJUnit4::class)
class DefaultStorageFallbackRegressionTest : RobolectricTest() {
    @Test
    fun `Default's automatic folder is checked`() =
        runTest {
            val app = AnkiDroidApp.instance
            val running = requireNotNull(app.profileManager)
            val work = running.createNewProfile((ProfileName.validate("Work") as ProfileName.ValidationResult.Valid).name)
            assertEquals(ProfileSwitchGuard.Result.Success, ProfileSwitchGuard(running, emptyList())(work))

            val externalFiles = tempFolder.newFolder()
            val base =
                object : ContextWrapper(app.baseContext) {
                    override fun getApplicationContext(): Context? = null

                    override fun getExternalFilesDir(type: String?): File = externalFiles
                }
            val manager = ProfileManager.create(base)
            assertEquals(work, manager.activeProfileContext.profileId)
            base.sharedPrefs().edit(commit = true) { remove(PREF_COLLECTION_PATH) }
            assertEquals(StoragePermissionSet.APP_PRIVATE, selectStoragePermissions(base))
            val defaultFolder = getDefaultAnkiDroidDirectory(base)
            defaultFolder.writeText("a file where startup automatically puts the collection directory")
            assertFailsWith<StorageAccessException> { CollectionHelper.initializeAnkiDroidDirectory(defaultFolder) }

            assertEquals(ProfileSwitchGuard.Result.Failed, ProfileSwitchGuard(manager, emptyList())(ProfileId.DEFAULT))
            val registry = base.getSharedPreferences(ProfileManager.PROFILE_REGISTRY_FILENAME, Context.MODE_PRIVATE)
            assertEquals(work.value, registry.getString(ProfileManager.PREF_LAST_ACTIVE_PROFILE_ID, null))
        }
}
