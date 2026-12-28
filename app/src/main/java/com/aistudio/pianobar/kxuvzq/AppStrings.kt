package com.aistudio.pianobar.kxuvzq

import android.content.Context
import androidx.annotation.StringRes

/** App-wide string lookup for non-Compose code (manager, API client, audio focus). */
object AppStrings {
    @Volatile
    var context: Context? = null

    fun get(@StringRes id: Int, vararg args: Any): String =
        checkNotNull(context) { "AppStrings.context is not set; PianobarApp.onCreate must run first" }
            .getString(id, *args)
}
