package com.echoflow.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.echoflow.app.EchoApplication

class PolaroidSpeakReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = intent.getStringExtra(EXTRA_TEXT) ?: return
        val app = context.applicationContext as? EchoApplication ?: return
        app.tts.speak(text)
    }

    companion object {
        const val EXTRA_TEXT = "extra_speak_text"
    }
}
