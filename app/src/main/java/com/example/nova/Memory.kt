package com.example.nova

import android.content.Context
import org.json.JSONArray

// Notes and settings stored privately on this phone only
class Memory(ctx: Context) {

    private val prefs = ctx.getSharedPreferences("nova_memory", Context.MODE_PRIVATE)

    fun notes(): List<String> {
        val arr = JSONArray(prefs.getString("notes", "[]"))
        return (0 until arr.length()).map { arr.getString(it) }
    }

    fun add(note: String) {
        val list = notes().toMutableList()
        list.add(note)
        while (list.size > 30) list.removeAt(0)   // keeps the newest 30 notes
        save(list)
    }

    fun clear() = save(emptyList())

    private fun save(list: List<String>) {
        prefs.edit().putString("notes", JSONArray(list).toString()).apply()
    }

    var aiEnabled: Boolean
        get() = prefs.getBoolean("ai_enabled", true)
        set(value) { prefs.edit().putBoolean("ai_enabled", value).apply() }

    // "en" or "ta"
    var language: String
        get() = prefs.getString("language", "en") ?: "en"
        set(value) { prefs.edit().putString("language", value).apply() }

    var speechRate: Float
        get() = prefs.getFloat("speech_rate", 1.0f)
        set(value) { prefs.edit().putFloat("speech_rate", value).apply() }

    // Which of the phone's voices Nova speaks with
    var voiceIndex: Int
        get() = prefs.getInt("voice_index", 0)
        set(value) { prefs.edit().putInt("voice_index", value).apply() }

    // Used when you ask for the weather without naming a place
    var city: String
        get() = prefs.getString("city", "Avadi") ?: "Avadi"
        set(value) { prefs.edit().putString("city", value).apply() }

    // The user's own Gemini key, saved only on this phone (empty = Nova works without AI)
    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(value) { prefs.edit().putString("api_key", value.trim()).apply() }
}