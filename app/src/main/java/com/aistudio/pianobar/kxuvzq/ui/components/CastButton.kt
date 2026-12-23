package com.aistudio.pianobar.kxuvzq.ui.components

import android.view.ContextThemeWrapper
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.mediarouter.app.MediaRouteButton
import androidx.mediarouter.media.MediaRouteSelector
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.cast.PianobarCastOptionsProvider
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastButtonFactory

@Composable
fun CastButton(modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.testTag("cast_button"),
        factory = { context ->
            val themedContext = ContextThemeWrapper(context, R.style.Theme_Pianobar_CastButton)
            MediaRouteButton(themedContext).apply {
                contentDescription = "Cast to device"
                val selector = MediaRouteSelector.Builder()
                    .addControlCategory(
                        CastMediaControlIntent.categoryForCast(
                            PianobarCastOptionsProvider.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
                        )
                    )
                    .build()
                routeSelector = selector
                try {
                    CastButtonFactory.setUpMediaRouteButton(themedContext, this)
                } catch (_: Exception) {
                    // Cast is unavailable when Google Play services is missing or old.
                }
            }
        }
    )
}
