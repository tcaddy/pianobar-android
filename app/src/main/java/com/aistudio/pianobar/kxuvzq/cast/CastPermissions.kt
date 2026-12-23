package com.aistudio.pianobar.kxuvzq.cast

import android.Manifest
import android.os.Build

/** Runtime permissions needed for Cast device discovery on this Android version. */
object CastPermissions {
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
