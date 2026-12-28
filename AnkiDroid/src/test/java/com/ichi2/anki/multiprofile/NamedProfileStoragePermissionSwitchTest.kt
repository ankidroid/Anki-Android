// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.multiprofile

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.content.Context
import android.os.Build
import android.os.Environment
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
import com.ichi2.anki.servicelayer.ScopedStorageService
import com.ichi2.testutils.denyPermissions
import com.ichi2.testutils.grantPermissions
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.P])
class NamedProfileStoragePermissionSwitchTest : RobolectricTest() {
    @Test
    fun `a profile can ask for storage access again`() =
        runTest {
            val app = AnkiDroidApp.instance
            val base = app.baseContext
            val manager = requireNotNull(app.profileManager)
            val defaultDirectory = File(requireNotNull(base.getExternalFilesDir(null)), "default-private").apply { mkdirs() }
            base.sharedPrefs().edit(commit = true) { putString(PREF_COLLECTION_PATH, defaultDirectory.absolutePath) }
            val work = manager.createNewProfile((ProfileName.validate("Work") as ProfileName.ValidationResult.Valid).name)
            val workContext = ProfileContextWrapper.create(base, work, File(base.filesDir.parentFile, work.value))

            @Suppress("DEPRECATION")
            val workDirectory = File(Environment.getExternalStorageDirectory(), "work-public-collection").apply { mkdirs() }
            workContext.sharedPrefs().edit(commit = true) { putString(PREF_COLLECTION_PATH, workDirectory.absolutePath) }
            ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
            grantPermissions(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE)
            val guard = ProfileSwitchGuard(manager, emptyList())
            assertEquals(ProfileSwitchGuard.Result.Success, guard(work))
            manager.restoreRunningProfile()
            assertEquals(ProfileId.DEFAULT, manager.activeProfileContext.profileId)

            denyPermissions(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE)
            // Robolectric's permission shadow does not change host filesystem access.
            assumeTrue("The filesystem must support making directories unwritable", workDirectory.setWritable(false))
            try {
                assumeFalse("The collection directory must actually be unwritable", workDirectory.canWrite())
                assertEquals(StoragePermissionSet.APP_PRIVATE, selectStoragePermissions(base))
                val permissions = selectStoragePermissions(workContext)
                assertEquals(StoragePermissionSet.LEGACY_ACCESS, permissions)
                assertFalse(permissions.hasRequiredPermissions(workContext))
                assertFalse(ScopedStorageService.collectionWasMadeInaccessibleAfterUninstall(workContext))
                assertTrue(workDirectory.isDirectory)
                assertFailsWith<StorageAccessException> { CollectionHelper.initializeAnkiDroidDirectory(workDirectory) }

                assertEquals(ProfileSwitchGuard.Result.Success, guard(work))
                val registry = base.getSharedPreferences(ProfileManager.PROFILE_REGISTRY_FILENAME, Context.MODE_PRIVATE)
                assertEquals(work.value, registry.getString(ProfileManager.PREF_LAST_ACTIVE_PROFILE_ID, null))
            } finally {
                workDirectory.setWritable(true)
                grantPermissions(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE)
            }
        }
}
