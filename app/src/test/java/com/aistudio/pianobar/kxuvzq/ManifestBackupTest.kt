package com.aistudio.pianobar.kxuvzq

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ManifestBackupTest {

    @Test
    fun backupIsDisabledToProtectKeystoreCredentials() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val allowBackup = (app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse(
            "Backup must be off: the Keystore key stays on the old phone, so a restored login cannot decrypt",
            allowBackup
        )
    }
}
