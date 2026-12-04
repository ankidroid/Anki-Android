// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.multiprofile

import android.content.Context
import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.AnkiDroidApp
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.common.storage.CollectionHelper.PREF_COLLECTION_PATH
import com.ichi2.anki.exception.StorageAccessException
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(AndroidJUnit4::class)
class ProfileSwitchStorageOverrideRegressionTest : RobolectricTest() {
    @Test
    fun `a pending restore doesn't hide a broken folder`() =
        runTest {
            val app = AnkiDroidApp.instance
            val running = requireNotNull(app.profileManager)
            val work = running.createNewProfile((ProfileName.validate("Work") as ProfileName.ValidationResult.Valid).name)
            assertEquals(ProfileSwitchGuard.Result.Success, ProfileSwitchGuard(running, emptyList())(work))
            val base =
                object : ContextWrapper(app.baseContext) {
                    override fun getApplicationContext(): Context? = null
                }
            val manager = ProfileManager.create(base)
            assertEquals(work, manager.activeProfileContext.profileId)
            val externalFiles = requireNotNull(base.getExternalFilesDir(null))
            val unusableFolder = File(externalFiles, "default-collection-blocked").apply { writeText("not a directory") }
            assertFailsWith<StorageAccessException> { CollectionHelper.initializeAnkiDroidDirectory(unusableFolder) }
            base.sharedPrefs().edit(commit = true) { putString(PREF_COLLECTION_PATH, unusableFolder.absolutePath) }

            // A backup restoration only overrides the collection folder in this process.
            val previousOverride = CollectionHelper.ankiDroidDirectoryOverride
            CollectionHelper.ankiDroidDirectoryOverride = File(externalFiles, "restore-target").apply { mkdir() }
            try {
                assertEquals(ProfileSwitchGuard.Result.Failed, ProfileSwitchGuard(manager, emptyList())(ProfileId.DEFAULT))
                val registry = base.getSharedPreferences(ProfileManager.PROFILE_REGISTRY_FILENAME, Context.MODE_PRIVATE)
                assertEquals(work.value, registry.getString(ProfileManager.PREF_LAST_ACTIVE_PROFILE_ID, null))
            } finally {
                CollectionHelper.ankiDroidDirectoryOverride = previousOverride
            }
        }
}
