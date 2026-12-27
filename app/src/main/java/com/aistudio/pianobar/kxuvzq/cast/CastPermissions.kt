package com.aistudio.pianobar.kxuvzq.cast

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Runtime permissions needed for Cast device discovery on this Android version. */
object CastPermissions {
    fun missing(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Array<String> =
        required(sdkInt).filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()

    // The newer permission constants are version-guarded here and are inlined strings.
    @SuppressLint("InlinedApi")
    fun required(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.CINNAMON_BUN ->
            arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK)
        sdkInt >= Build.VERSION_CODES.TIRAMISU ->
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else -> arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }
}
