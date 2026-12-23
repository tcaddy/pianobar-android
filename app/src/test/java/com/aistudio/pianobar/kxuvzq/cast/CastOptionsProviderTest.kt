package com.aistudio.pianobar.kxuvzq.cast

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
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

    @Test
    fun manifest_declaresCastDiscoveryPermissions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val requested = app.packageManager.getPackageInfo(
            app.packageName,
            PackageManager.GET_PERMISSIONS
        ).requestedPermissions?.toSet().orEmpty()
        // Robolectric SDK 34 filters out permissions capped below its SDK level (location).
        val missing = setOf(
            "android.permission.ACCESS_LOCAL_NETWORK",
            "android.permission.NEARBY_WIFI_DEVICES"
        ) - requested
        assertEquals("missing: $missing, declared: $requested", emptySet<String>(), missing)
    }

    @Test
    fun missingPermissions_tracksGrantedState() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).denyPermissions("android.permission.NEARBY_WIFI_DEVICES")
        assertEquals(
            listOf("android.permission.NEARBY_WIFI_DEVICES"),
            CastPermissions.missing(app, 34).toList()
        )
        Shadows.shadowOf(app).grantPermissions("android.permission.NEARBY_WIFI_DEVICES")
        assertEquals(emptyList<String>(), CastPermissions.missing(app, 34).toList())
    }

    @Test
    fun castPermissions_matchAndroidVersion() {
        assertEquals(
            listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
            CastPermissions.required(32).toList()
        )
        assertEquals(
            listOf("android.permission.NEARBY_WIFI_DEVICES"),
            CastPermissions.required(33).toList()
        )
        assertEquals(
            listOf("android.permission.NEARBY_WIFI_DEVICES"),
            CastPermissions.required(36).toList()
        )
        assertEquals(
            listOf("android.permission.ACCESS_LOCAL_NETWORK"),
            CastPermissions.required(Build.VERSION_CODES.CINNAMON_BUN).toList()
        )
    }
}
