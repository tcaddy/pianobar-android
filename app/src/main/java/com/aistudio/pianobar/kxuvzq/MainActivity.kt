package com.aistudio.pianobar.kxuvzq

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import com.aistudio.pianobar.kxuvzq.cast.CastPermissions
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.LocalIsTv
import com.aistudio.pianobar.kxuvzq.ui.PianobarScreen
import com.aistudio.pianobar.kxuvzq.ui.isTelevisionDevice
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes

class MainActivity : AppCompatActivity() {

    private val castPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        requestCastPermissionsIfNeeded()
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(this)
        val isTv = isTelevisionDevice(this)

        // Match the pre-compose window to the saved palette (notably for light themes).
        val savedPalette = PianobarThemes.fromId(playerManager.state.value.themeId)
        window.setBackgroundDrawable(savedPalette.background.toArgb().toDrawable())

        setContent {
            val state by playerManager.state.collectAsState()
            CompositionLocalProvider(LocalIsTv provides isTv) {
                MyApplicationTheme(themeId = state.themeId) {
                    PianobarScreen()
                }
            }
        }
    }

    private fun requestCastPermissionsIfNeeded() {
        val missing = CastPermissions.required().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            castPermissionLauncher.launch(missing.toTypedArray())
        }
    }
}
