package com.aistudio.pianobar.kxuvzq.ui.components

import android.view.ContextThemeWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.mediarouter.app.MediaRouteButton
import androidx.mediarouter.media.MediaRouteSelector
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.cast.CastPermissions
import com.aistudio.pianobar.kxuvzq.cast.PianobarCastOptionsProvider
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastButtonFactory

@Composable
fun CastButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val castDescription = stringResource(R.string.cd_cast_to_device)
    var hasPermission by remember { mutableStateOf(CastPermissions.missing(context).isEmpty()) }
    var openDialogOnGrant by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermission = CastPermissions.missing(context).isEmpty()
        openDialogOnGrant = hasPermission
    }

    // Recreate the button once permission changes so Cast discovery starts with the permission granted.
    key(hasPermission) {
        AndroidView(
            modifier = modifier.testTag("cast_button"),
            factory = { ctx ->
                val themedContext = ContextThemeWrapper(ctx, R.style.Theme_Pianobar_CastButton)
                object : MediaRouteButton(themedContext) {
                    override fun performClick(): Boolean {
                        val missing = CastPermissions.missing(ctx)
                        if (missing.isNotEmpty()) {
                            permissionLauncher.launch(missing)
                            return true
                        }
                        return super.performClick()
                    }
                }.apply {
                    contentDescription = castDescription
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
                    if (openDialogOnGrant) {
                        openDialogOnGrant = false
                        post { showDialog() }
                    }
                }
            }
        )
    }
}
