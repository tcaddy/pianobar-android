package com.aistudio.pianobar.kxuvzq

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvManifestAndBannerTest {

    @Test
    fun mainActivity_declaresLeanbackLauncherCategory() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pm = app.packageManager
        val leanbackIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            setPackage(app.packageName)
        }

        val resolved = pm.queryIntentActivities(leanbackIntent, 0)
        assertTrue(
            "MainActivity must declare LEANBACK_LAUNCHER so it appears on the Google TV home screen",
            resolved.any { it.activityInfo.name == MainActivity::class.java.name }
        )
    }

    @Test
    fun mainActivity_keepsStandardPhoneLauncherCategory() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pm = app.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(app.packageName)
        }

        val resolved = pm.queryIntentActivities(launcherIntent, 0)
        assertTrue(
            "MainActivity must keep CATEGORY_LAUNCHER for phones and tablets",
            resolved.any { it.activityInfo.name == MainActivity::class.java.name }
        )
    }

    @Test
    fun manifest_declaresTouchscreenAndLeanbackFeaturesNotRequired() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pkgInfo = app.packageManager.getPackageInfo(
            app.packageName,
            PackageManager.GET_CONFIGURATIONS
        )
        val features = pkgInfo.reqFeatures?.toList().orEmpty()

        val touchscreen = features.firstOrNull { it.name == PackageManager.FEATURE_TOUCHSCREEN }
        assertNotNull(
            "Manifest must declare android.hardware.touchscreen with required=false for TV installs",
            touchscreen
        )
        assertEquals(
            "android.hardware.touchscreen must not be required on TV devices",
            0,
            touchscreen!!.flags and android.content.pm.FeatureInfo.FLAG_REQUIRED
        )

        val leanback = features.firstOrNull { it.name == PackageManager.FEATURE_LEANBACK }
        assertNotNull(
            "Manifest must declare android.software.leanback with required=false so phones stay compatible",
            leanback
        )
        assertEquals(
            "android.software.leanback must not be required on phones/tablets",
            0,
            leanback!!.flags and android.content.pm.FeatureInfo.FLAG_REQUIRED
        )
    }

    @Test
    fun applicationAndMainActivity_exposeLandscapeTvBanner() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val bannerResId = app.applicationInfo.banner
        assertNotEquals(
            "Application must declare android:banner for the Google TV home screen tile",
            0,
            bannerResId
        )

        val banner = ContextCompat.getDrawable(app, bannerResId)
        assertNotNull("TV banner drawable must load cleanly", banner)
        assertTrue(
            "TV banner intrinsic width must be positive",
            banner!!.intrinsicWidth > 0
        )
        assertTrue(
            "TV banner intrinsic height must be positive",
            banner.intrinsicHeight > 0
        )
        val ratio = banner.intrinsicWidth.toFloat() / banner.intrinsicHeight.toFloat()
        assertEquals(
            "TV banner must use 16:9 landscape aspect ratio (320x180dp)",
            16f / 9f,
            ratio,
            0.05f
        )

        val activityInfo = app.packageManager.getActivityInfo(
            android.content.ComponentName(app, MainActivity::class.java),
            0
        )
        assertEquals(
            "MainActivity banner should resolve to the app TV banner",
            bannerResId,
            activityInfo.bannerResource
        )
        assertFalse(
            "Backup must stay disabled to protect Keystore-encrypted credentials",
            (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        )
    }
}
