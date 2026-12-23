package com.aistudio.pianobar.kxuvzq

import android.media.AudioManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.drawable.toDrawable
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.PianobarScreen
import com.aistudio.pianobar.kxuvzq.ui.theme.MyApplicationTheme
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(this)

        // Match the pre-compose window to the saved palette (notably for light themes).
        val savedPalette = PianobarThemes.fromId(playerManager.state.value.themeId)
        window.setBackgroundDrawable(savedPalette.background.toArgb().toDrawable())

        setContent {
            val state by playerManager.state.collectAsState()
            MyApplicationTheme(themeId = state.themeId) {
                PianobarScreen()
            }
        }
    }
}
