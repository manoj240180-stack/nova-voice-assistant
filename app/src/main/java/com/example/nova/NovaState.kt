package com.example.nova

import android.os.Handler
import android.os.Looper

enum class NovaMode { ASLEEP, STANDBY, LISTENING, THINKING, SPEAKING }

// What Nova is doing right now. The service writes it, the screen reads it.
object NovaState {
    @Volatile var mode = NovaMode.ASLEEP
    @Volatile var level = 0f        // microphone loudness, 0 to 1
    @Volatile var heard = ""        // what you said
    @Volatile var reply = ""        // what Nova answered

    var onChange: (() -> Unit)? = null
    private val ui = Handler(Looper.getMainLooper())

    fun update(mode: NovaMode? = null, heard: String? = null, reply: String? = null) {
        if (mode != null) this.mode = mode
        if (heard != null) this.heard = heard
        if (reply != null) this.reply = reply
        ui.post { onChange?.invoke() }
    }
}