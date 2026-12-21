package com.aistudio.pianobar.kxuvzq.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.core.content.IntentCompat

class PianobarMediaButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        // Key events arrive twice (down and up); act once, on the down event.
        val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        if (event != null && event.action != KeyEvent.ACTION_DOWN) return
        PianobarPlaybackService.start(context.applicationContext)
    }
}
