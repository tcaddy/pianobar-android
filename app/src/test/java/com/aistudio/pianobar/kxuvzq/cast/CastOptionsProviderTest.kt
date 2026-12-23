package com.aistudio.pianobar.kxuvzq.cast

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CastOptionsProviderTest {

    @Test
    fun manifest_declaresCastOptionsProvider() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val metaData = app.packageManager.getApplicationInfo(
            app.packageName,
            PackageManager.GET_META_DATA
        ).metaData
        val providerClass = metaData?.getString(
            "com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME"
        )
        assertNotNull("Manifest must declare the Cast options provider meta-data", providerClass)
        assertEquals(PianobarCastOptionsProvider::class.java.name, providerClass)
    }

    @Test
    fun optionsProvider_usesDefaultMediaReceiver() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val options = PianobarCastOptionsProvider().getCastOptions(app)
        assertEquals("CC1AD845", options.receiverApplicationId)
        assertEquals(
            "CC1AD845",
            PianobarCastOptionsProvider.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
        )
    }
}
