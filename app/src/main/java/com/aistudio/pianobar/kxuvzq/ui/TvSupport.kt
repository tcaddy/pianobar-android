package com.aistudio.pianobar.kxuvzq.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aistudio.pianobar.kxuvzq.ui.theme.LocalPianobarPalette

/** Seek increment used for TV remote rewind, fast-forward, and D-pad slider scrubbing. */
const val TV_SEEK_STEP_MS = 10_000L

/** True when running on an Android TV / Google TV device (or overridden in tests). */
val LocalIsTv = compositionLocalOf { false }

/** Detects whether the current Android environment is a television (Google TV / Android TV). */
fun isTelevisionDevice(context: Context): Boolean {
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
    }
    return (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
        Configuration.UI_MODE_TYPE_TELEVISION
}

/**
 * Handles media transport keys from a TV remote (or Bluetooth keyboard).
 * Returns true if the event was consumed.
 */
fun handleRemoteKeyEvent(
    keyEvent: KeyEvent,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSeek: (Long) -> Unit
): Boolean {
    val native = keyEvent.nativeKeyEvent
    if (native.action != AndroidKeyEvent.ACTION_DOWN) return false

    val safeDuration = durationMs.coerceAtLeast(0L)
    return when (native.keyCode) {
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
            onTogglePlayPause()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> {
            if (!isPlaying) onTogglePlayPause()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
            if (isPlaying) onTogglePlayPause()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_NEXT,
        AndroidKeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> {
            onSkipNext()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
            onSeek((currentPositionMs + TV_SEEK_STEP_MS).coerceIn(0L, safeDuration))
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> {
            onSeek((currentPositionMs - TV_SEEK_STEP_MS).coerceIn(0L, safeDuration))
            true
        }
        else -> false
    }
}

/**
 * Handles D-pad Left/Right scrubbing when a playback Slider has focus on a TV remote.
 * Returns true if the event was consumed.
 */
fun handleSliderDpadKeyEvent(
    keyEvent: KeyEvent,
    currentPositionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit
): Boolean {
    val native = keyEvent.nativeKeyEvent
    if (native.action != AndroidKeyEvent.ACTION_DOWN) return false

    val safeDuration = durationMs.coerceAtLeast(0L)
    return when (native.keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
            onSeek((currentPositionMs + TV_SEEK_STEP_MS).coerceIn(0L, safeDuration))
            true
        }
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
            onSeek((currentPositionMs - TV_SEEK_STEP_MS).coerceIn(0L, safeDuration))
            true
        }
        else -> false
    }
}

/**
 * Adds a high-contrast focus border and subtle scale lift when focused via D-pad or keyboard.
 * No visual change during normal touch interaction.
 */
fun Modifier.tvFocusHighlight(
    shape: Shape = RoundedCornerShape(12.dp),
    borderWidth: Dp = 2.5.dp,
    scaleOnFocus: Float = 1.04f,
    accentOverride: Color? = null
): Modifier = composed {
    var hasFocus by remember { mutableStateOf(false) }
    val accent = accentOverride ?: LocalPianobarPalette.current.accent
    val scale by animateFloatAsState(
        targetValue = if (hasFocus) scaleOnFocus else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "tv_focus_scale"
    )
    this
        .onFocusChanged { hasFocus = it.hasFocus }
        .scale(scale)
        .then(
            if (hasFocus) {
                Modifier.border(width = borderWidth, color = accent, shape = shape)
            } else {
                Modifier
            }
        )
}
