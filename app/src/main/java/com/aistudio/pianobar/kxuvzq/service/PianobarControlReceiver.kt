package com.aistudio.pianobar.kxuvzq.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aistudio.pianobar.kxuvzq.MainActivity
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager

// Private receiver: only our own PendingIntents (notification, widget) can reach it.
class PianobarControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val playerManager = PianobarPlayerManager.getInstance()
        playerManager.initialize(appContext)
        when (intent.action) {
            PianobarPlaybackService.ACTION_TOGGLE,
            PianobarPlaybackService.ACTION_PLAY,
            PianobarPlaybackService.ACTION_NEXT -> {
                if (!playerManager.state.value.isUserLoggedIn) {
                    openMainActivity(appContext)
                    return
                }
                when (intent.action) {
                    PianobarPlaybackService.ACTION_TOGGLE -> playerManager.togglePlayPause()
                    PianobarPlaybackService.ACTION_PLAY -> playerManager.play()
                    else -> playerManager.skipNext()
                }
                val updated = playerManager.state.value
                if (updated.isPlaying || updated.isBuffering) {
                    PianobarPlaybackService.start(appContext)
                }
            }
            PianobarPlaybackService.ACTION_PAUSE -> playerManager.pause()
            PianobarPlaybackService.ACTION_STOP -> {
                playerManager.pause()
                try {
                    appContext.stopService(Intent(appContext, PianobarPlaybackService::class.java))
                } catch (e: Exception) {
                    Log.w("PianobarService", "Unable to stop playback service: ${e.message}")
                }
            }
        }
    }

    private fun openMainActivity(context: Context) {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        try {
            context.startActivity(launchIntent)
        } catch (e: Exception) {
            Log.w("PianobarService", "Unable to open MainActivity: ${e.message}")
        }
    }
}
